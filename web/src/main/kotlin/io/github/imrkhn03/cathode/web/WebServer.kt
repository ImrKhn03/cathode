package io.github.imrkhn03.cathode.web

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.protocol.DEFAULT_PORT
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.protocol.Event
import io.github.imrkhn03.cathode.protocol.MalformedFrameException
import io.github.imrkhn03.cathode.protocol.Packet
import io.github.imrkhn03.cathode.protocol.Reply
import io.github.imrkhn03.cathode.protocol.Wire
import io.github.imrkhn03.cathode.stick.core.CommandHandler
import io.github.imrkhn03.cathode.stick.core.StickDevice
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.withCharset
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.queryString
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

const val DEFAULT_WEB_PORT = DEFAULT_PORT + 1

@Serializable
data class ConnectedGuest(val deviceId: String, val name: String, val passId: String)

data class WebLimits(
    val maxFrameBytes: Long = 64 * 1024,
    val helloTimeoutMs: Long = 10_000,
    val idleTimeoutMs: Long = 30 * 60_000,
    val commandBurst: Int = 40,
    val commandsPerSecond: Int = 20,
    val passCheckMs: Long = 1_000,
    val maxSockets: Int = 48,
    val maxSocketsPerPass: Int = 8,
    val maxUploadBytes: Int = 8 * 1024 * 1024,
    val maxAppUploadBytes: Long = 400L * 1024 * 1024,
)

/**
 * The TV's plain-HTTP side: a remote for guests' browsers and an admin page for the owner. Guests hold a
 * pass and are always [DeviceRole.GUEST]. The owner proves they can see the TV by typing its code.
 */
class WebServer(
    private val handler: CommandHandler,
    private val device: StickDevice,
    private val features: List<Feature>,
    private val passes: GuestPasses,
    private val admin: AdminAccess,
    private val hooks: WebHooks,
    private val port: Int = DEFAULT_WEB_PORT,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val limits: WebLimits = WebLimits(),
) {
    private val guestState = MutableStateFlow<List<ConnectedGuest>>(emptyList())
    private val sockets = AtomicInteger()
    private val random = SecureRandom()
    private val api = AdminApi(handler, device, features, passes, admin, hooks, { guestState.value.distinct() }, limits)
    private var server: EmbeddedServer<*, *>? = null

    /** One entry per open socket, so a guest with two tabs is listed twice. */
    val guests: StateFlow<List<ConnectedGuest>> get() = guestState

    /** Starts listening and returns the port in use, which differs from the request when that was 0. */
    @Synchronized
    fun start(): Int {
        server?.let { return runBlocking { it.engine.resolvedConnectors().first().port } }
        val started = embeddedServer(CIO, port = port, host = "0.0.0.0") {
            install(WebSockets) {
                pingPeriodMillis = PING_MS
                timeoutMillis = PING_TIMEOUT_MS
                maxFrameSize = limits.maxFrameBytes
            }
            intercept(ApplicationCallPipeline.Plugins) {
                val host = context.authority()
                SecurityHeaders.forHost(host).forEach { (name, value) -> context.response.header(name, value) }
                val refusal = refusal(context, host)
                if (refusal != null) {
                    context.respondText("", status = refusal)
                    finish()
                }
            }
            routing {
                get("/") { call.asset("index.html") }
                get("/admin") { call.asset("admin.html") }
                get("/{file}") { call.asset(call.parameters["file"].orEmpty()) }
                webSocket(GUEST_PATH) { guest() }
                api.install(this)
            }
        }.start(wait = false)
        server = started
        return runBlocking { started.engine.resolvedConnectors().first().port }
    }

    @Synchronized
    fun stop() {
        server?.stop(gracePeriodMillis = 200, timeoutMillis = 1000)
        server = null
        guestState.value = emptyList()
    }

    private fun refusal(call: ApplicationCall, host: Authority?): HttpStatusCode? {
        if (host == null) return MISDIRECTED
        val socket = call.request.path() == GUEST_PATH
        val reads = call.request.httpMethod == HttpMethod.Get || call.request.httpMethod == HttpMethod.Head
        if ((socket || !reads) && !Authority.sameOrigin(call.request.headers[HttpHeaders.Origin], host)) {
            return HttpStatusCode.Forbidden
        }
        if (socket && call.request.queryString().isNotEmpty()) return HttpStatusCode.BadRequest
        return null
    }

    private suspend fun ApplicationCall.asset(name: String) {
        val type = ASSETS[name]
        val bytes = type?.let { WebServer::class.java.getResourceAsStream(name)?.use { it.readBytes() } }
        if (bytes == null) respondText("", status = HttpStatusCode.NotFound) else respondBytes(bytes, type)
    }

    private suspend fun DefaultWebSocketServerSession.guest() {
        if (sockets.incrementAndGet() > limits.maxSockets) {
            sockets.decrementAndGet()
            return close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "busy"))
        }
        try {
            val first = withTimeoutOrNull(limits.helloTimeoutMs) { incoming.receiveCatching().getOrNull() }
            val hello = (first as? Frame.Text)?.let { parseHello(it.readText()) }
                ?: return close(CloseReason(CLOSE_BAD_MESSAGE, "hello"))
            when (val check = passes.verify(hello.token, call.address())) {
                PassCheck.Invalid -> close(CloseReason(CLOSE_NO_PASS, "pass"))
                is PassCheck.LockedOut -> close(CloseReason(CLOSE_LOCKED_OUT, ((check.retryAfterMs + 999) / 1000).toString()))
                is PassCheck.Valid -> serve(check.pass, hello)
            }
        } catch (_: ClosedReceiveChannelException) {
        } catch (_: ClosedSendChannelException) {
        } catch (_: IOException) {
        } finally {
            sockets.decrementAndGet()
        }
    }

    private suspend fun DefaultWebSocketServerSession.serve(pass: GuestPass, hello: Hello) {
        val id = "web-" + when (hello.client) {
            null -> Secrets.random(random, GUEST_ID_BYTES)
            else -> Secrets.encode(Secrets.hash(pass.id + ":" + hello.client)).take(GUEST_ID_CHARS)
        }
        val guest = ConnectedGuest(id, hello.name, pass.id)
        if (guestState.value.count { it.passId == pass.id } >= limits.maxSocketsPerPass) {
            return close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "busy"))
        }
        guestState.update { it + guest }
        try {
            send(Frame.Text(welcome(guest, pass)))
            coroutineScope {
                val pushes = features.map { feature ->
                    launch {
                        feature.events.collect {
                            if (it.to == null || it.to == id) push(Event.Feature(feature.name, it.data))
                        }
                    }
                } + listOf(
                    launch { device.textFields.collect { push(it) } },
                    launch { device.statusChanges.collect { push(Event.Status(device.status(DeviceRole.GUEST))) } },
                    launch { device.nowPlaying.collect { push(Event.Playing(it)) } },
                    launch {
                        while (passes.isActive(pass.id)) delay(limits.passCheckMs)
                        close(CloseReason(CLOSE_NO_PASS, "pass"))
                    },
                )
                try {
                    answer(Caller(id, hello.name, DeviceRole.GUEST), pass)
                } finally {
                    pushes.forEach { it.cancel() }
                }
            }
        } finally {
            guestState.update { it - guest }
            if (guestState.value.none { it.deviceId == id }) withContext(NonCancellable) { hooks.guestLeft(id) }
        }
    }

    private suspend fun DefaultWebSocketServerSession.answer(caller: Caller, pass: GuestPass) {
        val bucket = TokenBucket(limits.commandBurst, limits.commandsPerSecond, nowMs)
        while (true) {
            val frame = withTimeoutOrNull(limits.idleTimeoutMs) { incoming.receive() }
                ?: return close(CloseReason(CLOSE_IDLE, "idle"))
            val request = try {
                Wire.decodePacket((frame as? Frame.Text ?: return close(CloseReason(CLOSE_BAD_MESSAGE, "text"))).data)
            } catch (_: MalformedFrameException) {
                return close(CloseReason(CLOSE_BAD_MESSAGE, "packet"))
            } as? Packet.Request ?: continue
            if (!passes.isActive(pass.id)) return close(CloseReason(CLOSE_NO_PASS, "pass"))
            val reply = when {
                bucket.take() -> handler.handle(caller, request.command)
                else -> Reply.Error(ErrorCode.UNAVAILABLE, "Too many commands at once")
            }
            push(Packet.Response(request.id, reply))
        }
    }

    private suspend fun DefaultWebSocketServerSession.push(event: Event) = push(Packet.Push(event))

    private suspend fun DefaultWebSocketServerSession.push(packet: Packet) =
        send(Frame.Text(Wire.encodePacket(packet).decodeToString()))

    private fun welcome(guest: ConnectedGuest, pass: GuestPass): String = buildJsonObject {
        putJsonObject("welcome") {
            put("id", guest.deviceId)
            put("name", guest.name)
            put("expiresAtMs", pass.expiresAtMs)
        }
    }.toString()

    private class Hello(val token: String, val name: String, val client: String?)

    private fun parseHello(text: String): Hello? {
        val fields = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (_: SerializationException) {
            null
        } ?: return null
        val token = fields.text("hello")?.takeIf { it.length <= MAX_HELLO_FIELD } ?: return null
        val name = fields.text("name").orEmpty().filterNot { it.isISOControl() }.trim().take(MAX_NAME).ifEmpty { "Guest" }
        return Hello(token, name, fields.text("client")?.takeIf { CLIENT_ID.matches(it) })
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private companion object {
        const val GUEST_PATH = "/ws"
        const val PING_MS = 15_000L
        const val PING_TIMEOUT_MS = 30_000L
        const val MAX_HELLO_FIELD = 64
        const val MAX_NAME = 24
        const val GUEST_ID_BYTES = 12
        const val GUEST_ID_CHARS = 16
        val CLIENT_ID = Regex("[A-Za-z0-9_-]{8,32}")
        val CLOSE_BAD_MESSAGE: Short = 4400
        val CLOSE_NO_PASS: Short = 4401
        val CLOSE_IDLE: Short = 4408
        val CLOSE_LOCKED_OUT: Short = 4429
        val MISDIRECTED = HttpStatusCode(421, "Misdirected Request")
        val HTML = ContentType.Text.Html.withCharset(Charsets.UTF_8)
        val CSS = ContentType.Text.CSS.withCharset(Charsets.UTF_8)
        val SCRIPT = ContentType.Text.JavaScript.withCharset(Charsets.UTF_8)
        val ASSETS = mapOf(
            "index.html" to HTML,
            "admin.html" to HTML,
            "remote.css" to CSS,
            "remote.js" to SCRIPT,
            "admin.css" to CSS,
            "admin.js" to SCRIPT,
        )
    }
}

internal fun ApplicationCall.authority(): Authority? =
    request.headers.getAll(HttpHeaders.Host)?.singleOrNull()?.let { Authority.parse(it) }

internal fun ApplicationCall.address(): String = request.local.remoteAddress
