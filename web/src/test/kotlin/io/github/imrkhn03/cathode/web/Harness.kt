package io.github.imrkhn03.cathode.web

import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.Packet
import io.github.imrkhn03.cathode.protocol.Reply
import io.github.imrkhn03.cathode.protocol.Wire
import io.github.imrkhn03.cathode.stick.core.CommandHandler
import io.github.imrkhn03.cathode.stick.core.EchoFeature
import io.github.imrkhn03.cathode.stick.core.FakeDevice
import io.github.imrkhn03.cathode.stick.core.MemoryStore
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.header
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

class FakeHooks : WebHooks {
    val revoked = CopyOnWriteArrayList<String>()
    val adapters = CopyOnWriteArrayList<String>()
    val restored = CopyOnWriteArrayList<ByteArray>()
    val left = CopyOnWriteArrayList<String>()
    val tvBuilds = CopyOnWriteArrayList<Pair<String, Boolean>>()
    val tvBuildFiles = CopyOnWriteArrayList<File>()
    var installs = 0
    var reboots = 0

    override suspend fun remotes() = listOf(RemoteInfo("r1", "Imran's phone", DeviceRole.OWNER, 42, connected = true))
    override suspend fun revokeRemote(id: String) = (id == "r1").also { if (it) revoked += id }
    override suspend fun installAdapter(json: String) = HookResult(true).also { adapters += json }
    override suspend fun exportBackup(): ByteArray = byteArrayOf(1, 2, 3)
    override suspend fun restoreBackup(bytes: ByteArray) = HookResult(true).also { restored += bytes }
    override suspend fun checkForUpdate() = UpdateStatus("1.0.0", UpdateOffer("1.1.0", "cathode.apk", "https://github.com/a.apk", 9, false, "New"))
    override suspend fun installUpdate() = HookResult(false, "Nothing downloaded").also { installs++ }
    override suspend fun installTvBuild(file: File, replace: Boolean): HookResult {
        tvBuildFiles += file
        tvBuilds += file.readText() to replace
        return HookResult(true, "Installing")
    }
    override suspend fun reboot() = true.also { reboots++ }
    override suspend fun guestLeft(deviceId: String) {
        left += deviceId
    }
}

class HttpReply(val status: Int, val headers: Map<String, List<String>>, val body: String) {
    fun header(name: String): String? = headers[name.lowercase()]?.firstOrNull()

    fun json(): JsonObject = Json.parseToJsonElement(body).jsonObject
}

class Stage(limits: WebLimits = WebLimits(passCheckMs = 20)) {
    val clock = AtomicLong(10_000_000)
    val device = FakeDevice()
    val echo = EchoFeature()
    val hooks = FakeHooks()
    val board = Board()
    val passes = GuestPasses(MemoryStore(), clock::get)
    val admin = AdminAccess(board, clock::get)
    val server = WebServer(CommandHandler(device, listOf(echo)), device, listOf(echo), passes, admin, hooks, 0, clock::get, limits)
    val client = HttpClient(io.ktor.client.engine.cio.CIO) { install(WebSockets) }
    val port = server.start()
    val origin = "http://127.0.0.1:$port"

    fun close() {
        client.close()
        server.stop()
    }

    fun pass(label: String = "Asha"): IssuedPass = checkNotNull(passes.issue(label))

    fun within(block: suspend () -> Unit) = runBlocking { withTimeout(30_000) { block() } }

    suspend fun socket(block: suspend DefaultClientWebSocketSession.() -> Unit) =
        client.webSocket("ws://127.0.0.1:$port/ws", request = { header("Origin", origin) }, block = block)

    suspend fun guest(token: String, name: String = "Asha", block: suspend GuestSocket.() -> Unit) = socket {
        send(Frame.Text("""{"hello":"$token","name":"$name","client":"client-0001"}"""))
        val welcome = Json.parseToJsonElement((incoming.receive() as Frame.Text).readText()).jsonObject.getValue("welcome").jsonObject
        GuestSocket(this, welcome).block()
    }

    fun request(
        method: String,
        path: String,
        body: ByteArray? = null,
        host: String? = "127.0.0.1:$port",
        origin: String? = this.origin,
        headers: Map<String, String> = emptyMap(),
    ): HttpReply = Socket("127.0.0.1", port).use { socket ->
        socket.soTimeout = 10_000
        val lines = buildList {
            add("$method $path HTTP/1.1")
            host?.let { add("Host: $it") }
            origin?.let { add("Origin: $it") }
            headers.forEach { (name, value) -> add("$name: $value") }
            if (body != null) add("Content-Length: ${body.size}")
        }
        socket.getOutputStream().apply {
            write((lines.joinToString("\r\n") + "\r\n\r\n").encodeToByteArray())
            body?.let(::write)
            flush()
        }
        val input = socket.getInputStream()
        val status = input.line().split(" ")[1].toInt()
        val found = generateSequence { input.line().takeIf { it.isNotEmpty() } }
            .map { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
            .groupBy({ it.first }, { it.second })
        val length = found["content-length"]?.first()?.toInt()
        val content = when {
            found["transfer-encoding"]?.first() == "chunked" -> generateSequence {
                input.line().toInt(16).takeIf { it > 0 }?.let { size -> input.readNBytes(size).also { input.line() } }
            }.fold(ByteArray(0)) { all, chunk -> all + chunk }
            length != null -> input.readNBytes(length)
            else -> ByteArray(0)
        }
        HttpReply(status, found, content.decodeToString())
    }

    fun upgrade(path: String = "/ws", host: String? = "127.0.0.1:$port", origin: String? = this.origin): HttpReply = request(
        "GET",
        path,
        host = host,
        origin = origin,
        headers = mapOf(
            "Upgrade" to "websocket",
            "Connection" to "Upgrade",
            "Sec-WebSocket-Key" to "dGhlIHNhbXBsZSBub25jZQ==",
            "Sec-WebSocket-Version" to "13",
        ),
    )

    private fun InputStream.line(): String {
        val bytes = ByteArrayOutputStream()
        while (true) {
            val next = read()
            if (next == -1 || next == '\n'.code) break
            if (next != '\r'.code) bytes.write(next)
        }
        return bytes.toString(Charsets.UTF_8)
    }
}

class GuestSocket(private val session: DefaultClientWebSocketSession, val welcome: JsonObject) {
    private var nextId = 1L

    suspend fun ask(command: Command): Reply {
        val id = nextId++
        session.send(Frame.Text(Wire.encodePacket(Packet.Request(id, command)).decodeToString()))
        while (true) {
            val packet = next() as? Packet.Response ?: continue
            if (packet.id == id) return packet.reply
        }
    }

    suspend fun next(): Packet = Wire.decodePacket((session.incoming.receive() as Frame.Text).data)

    suspend fun nextWithin(ms: Long): Packet? = withTimeoutOrNull(ms) { next() }

    suspend fun closeCode(): Short? = session.closeReason.await()?.code

    suspend fun sendRaw(text: String) = session.send(Frame.Text(text))
}
