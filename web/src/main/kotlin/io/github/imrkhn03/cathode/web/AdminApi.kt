package io.github.imrkhn03.cathode.web

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.protocol.PowerAction
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.protocol.Reply
import io.github.imrkhn03.cathode.protocol.StickStatus
import io.github.imrkhn03.cathode.stick.core.CommandHandler
import io.github.imrkhn03.cathode.stick.core.StickDevice
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.route
import io.ktor.utils.io.jvm.javaio.toInputStream
import io.ktor.utils.io.readRemaining
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

internal class AdminApi(
    private val handler: CommandHandler,
    private val device: StickDevice,
    private val features: List<Feature>,
    private val passes: GuestPasses,
    private val admin: AdminAccess,
    private val hooks: WebHooks,
    private val guests: () -> List<ConnectedGuest>,
    private val limits: WebLimits,
) {
    private val owner = Caller("web-admin", "Web admin", DeviceRole.OWNER)

    fun install(parent: Route) = parent.route("/admin/api") {
        open("/code") {
            call.send(CodeShown.serializer(), CodeShown(admin.showCode()))
        }
        open("/signin") {
            val body = call.read(SignInBody.serializer()) ?: return@open
            when (val result = admin.signIn(body.code, call.address())) {
                is AdminSignIn.Granted -> {
                    call.response.header(HttpHeaders.SetCookie, "$COOKIE=${result.session.token}; $COOKIE_RULES")
                    call.send(SessionInfo.serializer(), SessionInfo(result.session.csrf, result.session.expiresAtMs))
                }
                AdminSignIn.Refused -> call.fail(HttpStatusCode.Unauthorized, "That is not the code on the TV")
                is AdminSignIn.LockedOut -> {
                    val seconds = (result.retryAfterMs + 999) / 1000
                    call.response.header(HttpHeaders.RetryAfter, seconds.toString())
                    call.fail(HttpStatusCode.TooManyRequests, "Too many wrong codes. Try again in $seconds seconds")
                }
            }
        }
        secured(HttpMethod.Get, "/session") { session ->
            call.send(SessionInfo.serializer(), SessionInfo(session.csrf, session.expiresAtMs))
        }
        secured(HttpMethod.Post, "/signout") { session ->
            admin.signOut(session.token)
            call.response.header(HttpHeaders.SetCookie, "$COOKIE=; Max-Age=0; $COOKIE_RULES")
            call.done(true)
        }
        secured(HttpMethod.Get, "/status") {
            val overview = Overview(
                status = device.status(DeviceRole.OWNER),
                nowPlaying = device.currentNowPlaying(),
                guests = guests(),
                features = features.map { it.name },
            )
            call.send(Overview.serializer(), overview)
        }
        secured(HttpMethod.Get, "/remotes") {
            call.send(ListSerializer(RemoteInfo.serializer()), hooks.remotes())
        }
        secured(HttpMethod.Delete, "/remotes/{id}") {
            call.done(hooks.revokeRemote(call.parameters["id"].orEmpty()))
        }
        secured(HttpMethod.Get, "/passes") {
            call.send(ListSerializer(GuestPass.serializer()), passes.active())
        }
        secured(HttpMethod.Post, "/passes") {
            val body = call.read(PassBody.serializer()) ?: return@secured
            val host = call.authority() ?: return@secured call.fail(HttpStatusCode.BadRequest, "Unknown host")
            val ttlMs = body.hours?.let { it.coerceIn(1, MAX_PASS_HOURS) * HOUR_MS } ?: GuestPasses.DEFAULT_TTL_MS
            val issued = passes.issue(body.label, ttlMs)
                ?: return@secured call.fail(HttpStatusCode.Conflict, "Every guest pass is in use. Revoke one first")
            val created = PassCreated(issued.pass, GuestPasses.guestUrl(host.host, host.port, issued.token))
            call.send(PassCreated.serializer(), created)
        }
        secured(HttpMethod.Delete, "/passes/{id}") {
            call.done(passes.revoke(call.parameters["id"].orEmpty()))
        }
        secured(HttpMethod.Delete, "/passes") {
            passes.revokeAll()
            call.done(true)
        }
        secured(HttpMethod.Get, "/apps") {
            call.reply(handler.handle(owner, Command.ListApps))
        }
        secured(HttpMethod.Post, "/launch") {
            val body = call.read(LaunchBody.serializer()) ?: return@secured
            call.reply(handler.handle(owner, Command.Launch(body.packageName)))
        }
        secured(HttpMethod.Post, "/key") {
            val body = call.read(KeyBody.serializer()) ?: return@secured
            call.reply(handler.handle(owner, Command.Key(body.key, body.long)))
        }
        secured(HttpMethod.Post, "/call") {
            val body = call.read(CallBody.serializer()) ?: return@secured
            call.reply(handler.handle(owner, Command.Call(body.feature, body.action, body.args)))
        }
        secured(HttpMethod.Post, "/power") {
            val body = call.read(PowerBody.serializer()) ?: return@secured
            when (body.action) {
                "standby" -> call.reply(handler.handle(owner, Command.Power(PowerAction.STANDBY)))
                "wake" -> call.reply(handler.handle(owner, Command.Power(PowerAction.WAKE)))
                "reboot" -> call.done(hooks.reboot())
                else -> call.fail(HttpStatusCode.BadRequest, "Unknown power action")
            }
        }
        secured(HttpMethod.Post, "/adapter") {
            val text = call.bytes(MAX_ADAPTER_BYTES)?.decodeToString() ?: return@secured
            val isObject = try {
                json.parseToJsonElement(text) is JsonObject
            } catch (_: SerializationException) {
                false
            }
            if (!isObject) return@secured call.fail(HttpStatusCode.BadRequest, "An adapter override must be a JSON object")
            call.result(hooks.installAdapter(text))
        }
        secured(HttpMethod.Get, "/backup") {
            val backup = hooks.exportBackup() ?: return@secured call.fail(HttpStatusCode.NotFound, "Nothing to back up")
            call.response.header(HttpHeaders.ContentDisposition, "attachment; filename=\"cathode-backup.bin\"")
            call.respondBytes(backup, ContentType.Application.OctetStream)
        }
        secured(HttpMethod.Post, "/backup") {
            val bytes = call.bytes(limits.maxUploadBytes) ?: return@secured
            if (bytes.isEmpty()) return@secured call.fail(HttpStatusCode.BadRequest, "The backup is empty")
            call.result(hooks.restoreBackup(bytes))
        }
        secured(HttpMethod.Get, "/update") {
            call.send(UpdateStatus.serializer(), hooks.checkForUpdate())
        }
        secured(HttpMethod.Post, "/update/install") {
            call.result(hooks.installUpdate())
        }
        secured(HttpMethod.Post, "/tv-build") {
            val upload = call.file(limits.maxAppUploadBytes) ?: return@secured
            try {
                if (upload.length() == 0L) return@secured call.fail(HttpStatusCode.BadRequest, "The file is empty")
                call.result(hooks.installTvBuild(upload, replace = call.request.queryParameters["replace"] == "1"))
            } finally {
                upload.delete()
            }
        }
    }

    /** Reachable before sign-in. The Origin check on every POST is what keeps other sites out. */
    private fun Route.open(path: String, body: suspend RoutingContext.() -> Unit) =
        route(path, HttpMethod.Post) { handle { body() } }

    private fun Route.secured(method: HttpMethod, path: String, body: suspend RoutingContext.(AdminSession) -> Unit) =
        route(path, method) {
            handle {
                val session = admin.session(call.request.cookies[COOKIE])
                    ?: return@handle call.fail(HttpStatusCode.Unauthorized, "Sign in first")
                if (method != HttpMethod.Get && !admin.csrfMatches(session, call.request.headers[CSRF_HEADER])) {
                    return@handle call.fail(HttpStatusCode.Forbidden, "Reload the page and try again")
                }
                body(session)
            }
        }

    private suspend fun ApplicationCall.reply(reply: Reply) {
        val status = when ((reply as? Reply.Error)?.code) {
            null -> HttpStatusCode.OK
            ErrorCode.FORBIDDEN -> HttpStatusCode.Forbidden
            ErrorCode.NOT_FOUND -> HttpStatusCode.NotFound
            ErrorCode.BAD_REQUEST -> HttpStatusCode.BadRequest
            ErrorCode.UNAVAILABLE -> HttpStatusCode.ServiceUnavailable
        }
        send(Reply.serializer(), reply, status)
    }

    private suspend fun ApplicationCall.done(ok: Boolean) = result(HookResult(ok))

    private suspend fun ApplicationCall.result(result: HookResult) =
        send(HookResult.serializer(), result, if (result.ok) HttpStatusCode.OK else HttpStatusCode.UnprocessableEntity)

    private suspend fun <T> ApplicationCall.send(serializer: KSerializer<T>, value: T, status: HttpStatusCode = HttpStatusCode.OK) =
        respondText(json.encodeToString(serializer, value), ContentType.Application.Json, status)

    private suspend fun ApplicationCall.fail(status: HttpStatusCode, message: String) =
        send(Failure.serializer(), Failure(message), status)

    private suspend fun <T> ApplicationCall.read(serializer: KSerializer<T>): T? {
        val text = bytes(MAX_JSON_BYTES)?.decodeToString() ?: return null
        return try {
            json.decodeFromString(serializer, text)
        } catch (_: SerializationException) {
            fail(HttpStatusCode.BadRequest, "Unreadable request")
            null
        } catch (_: IllegalArgumentException) {
            fail(HttpStatusCode.BadRequest, "Unreadable request")
            null
        }
    }

    private suspend fun ApplicationCall.bytes(max: Int): ByteArray? {
        val declared = request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        val read = if (declared != null && declared > max) null else receiveChannel().readRemaining(max + 1L).readByteArray()
        if (read == null || read.size > max) {
            fail(HttpStatusCode.PayloadTooLarge, "That is too large")
            return null
        }
        return read
    }

    /** An app is too large to hold in memory, so its upload goes straight to a file the caller deletes. */
    private suspend fun ApplicationCall.file(max: Long): File? {
        val declared = request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        val upload = if (declared != null && declared > max) null else withContext(Dispatchers.IO) {
            val target = File.createTempFile("upload", ".bin")
            val whole = receiveChannel().toInputStream().use { body ->
                target.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (total <= max) {
                        val read = body.read(buffer)
                        if (read < 0) return@use true
                        out.write(buffer, 0, read)
                        total += read
                    }
                    false
                }
            }
            if (whole) target else null.also { target.delete() }
        }
        if (upload == null) fail(HttpStatusCode.PayloadTooLarge, "That is too large")
        return upload
    }

    @Serializable
    private data class Failure(val error: String)

    @Serializable
    private data class CodeShown(val expiresAtMs: Long)

    @Serializable
    private data class SignInBody(val code: String)

    @Serializable
    private data class SessionInfo(val csrf: String, val expiresAtMs: Long)

    @Serializable
    private data class Overview(
        val status: StickStatus,
        val nowPlaying: NowPlaying?,
        val guests: List<ConnectedGuest>,
        val features: List<String>,
    )

    @Serializable
    private data class PassBody(val label: String = "", val hours: Int? = null)

    @Serializable
    private data class PassCreated(val pass: GuestPass, val url: String)

    @Serializable
    private data class LaunchBody(val packageName: String)

    @Serializable
    private data class KeyBody(val key: RemoteKey, val long: Boolean = false)

    @Serializable
    private data class CallBody(val feature: String, val action: String, val args: JsonObject = JsonObject(emptyMap()))

    @Serializable
    private data class PowerBody(val action: String)

    companion object {
        const val COOKIE = "cathode_admin"
        const val CSRF_HEADER = "X-Cathode-CSRF"
        private const val COOKIE_RULES = "Path=/admin; HttpOnly; SameSite=Strict"
        private const val MAX_JSON_BYTES = 64 * 1024
        private const val MAX_ADAPTER_BYTES = 256 * 1024
        private const val MAX_PASS_HOURS = 168
        private const val HOUR_MS = 60 * 60_000L
        private val json = Json {
            classDiscriminator = "t"
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
