package io.github.imrkhn03.cathode.stick.core

import io.github.imrkhn03.cathode.pairing.AcceptedLink
import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRegistry
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.LinkException
import io.github.imrkhn03.cathode.pairing.StickLinkAcceptor
import io.github.imrkhn03.cathode.pairing.WebSocketTransport
import io.github.imrkhn03.cathode.protocol.DEFAULT_PORT
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.protocol.Event
import io.github.imrkhn03.cathode.protocol.LINK_PATH
import io.github.imrkhn03.cathode.protocol.LinkFrame
import io.github.imrkhn03.cathode.protocol.MalformedFrameException
import io.github.imrkhn03.cathode.protocol.Packet
import io.github.imrkhn03.cathode.protocol.RejectReason
import io.github.imrkhn03.cathode.protocol.Reply
import io.github.imrkhn03.cathode.protocol.Wire
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

data class ConnectedRemote(val deviceId: String, val name: String)

/** The WebSocket endpoint remotes talk to. One connection is one paired remote. */
class CommandServer(
    private val acceptor: StickLinkAcceptor,
    private val registry: DeviceRegistry,
    private val handler: CommandHandler,
    private val device: StickDevice,
    private val features: List<Feature> = emptyList(),
    private val requestedPort: Int = DEFAULT_PORT,
) {
    private val connectedState = MutableStateFlow<List<ConnectedRemote>>(emptyList())
    private var server: EmbeddedServer<*, *>? = null

    val connected: StateFlow<List<ConnectedRemote>> get() = connectedState

    /** Starts listening and returns the port in use, which differs from the request when that was 0. */
    @Synchronized
    fun start(): Int {
        server?.let { return runBlocking { it.engine.resolvedConnectors().first().port } }
        val started = embeddedServer(CIO, port = requestedPort, host = "0.0.0.0") {
            install(WebSockets) {
                pingPeriodMillis = PING_MS
                timeoutMillis = PING_TIMEOUT_MS
                maxFrameSize = MAX_FRAME_BYTES
            }
            routing {
                webSocket(LINK_PATH) {
                    val transport = WebSocketTransport(this)
                    val accepted = try {
                        withTimeoutOrNull(HANDSHAKE_TIMEOUT_MS) { acceptor.accept(transport) }
                    } catch (_: LinkException) {
                        return@webSocket
                    } catch (_: ClosedReceiveChannelException) {
                        return@webSocket
                    }
                    if (accepted == null) {
                        send(Frame.Text(Wire.encodeFrame(LinkFrame.Reject(RejectReason.TIMEOUT))))
                        return@webSocket
                    }
                    serve(accepted)
                }
            }
        }.start(wait = false)
        server = started
        return runBlocking { started.engine.resolvedConnectors().first().port }
    }

    @Synchronized
    fun stop() {
        server?.stop(gracePeriodMillis = 200, timeoutMillis = 1000)
        server = null
        connectedState.value = emptyList()
    }

    private suspend fun serve(accepted: AcceptedLink) {
        val remote = ConnectedRemote(accepted.device.id, accepted.device.name)
        connectedState.update { it + remote }
        try {
            coroutineScope {
                val fields = launch {
                    device.textFields.collect { accepted.link.send(Packet.Push(it)) }
                }
                val statuses = launch {
                    device.statusChanges.collect {
                        val role = registry.find(accepted.device.id)?.role ?: return@collect
                        accepted.link.send(Packet.Push(Event.Status(device.status(role))))
                    }
                }
                val playing = launch {
                    device.nowPlaying.collect { accepted.link.send(Packet.Push(Event.Playing(it))) }
                }
                val pushes = features.map { feature ->
                    launch {
                        feature.events.collect {
                            if (it.to == null || it.to == accepted.device.id) {
                                accepted.link.send(Packet.Push(Event.Feature(feature.name, it.data)))
                            }
                        }
                    }
                }
                try {
                    answerRequests(accepted)
                } finally {
                    (pushes + fields + statuses + playing).forEach { it.cancel() }
                }
            }
        } catch (_: LinkException) {
        } catch (_: MalformedFrameException) {
        } catch (_: ClosedReceiveChannelException) {
        } finally {
            connectedState.update { it - remote }
        }
    }

    private suspend fun answerRequests(accepted: AcceptedLink) {
        while (true) {
            val packet = accepted.link.receive() as? Packet.Request ?: continue
            val role = registry.find(accepted.device.id)?.role
            val reply = when (role) {
                null -> Reply.Error(ErrorCode.FORBIDDEN, "This remote is no longer paired")
                else -> handler.handle(Caller(accepted.device.id, accepted.device.name, role), packet.command)
            }
            accepted.link.send(Packet.Response(packet.id, reply))
            if (role == null) return
        }
    }

    private companion object {
        const val PING_MS = 15_000L
        const val PING_TIMEOUT_MS = 30_000L
        const val HANDSHAKE_TIMEOUT_MS = 120_000L
        const val MAX_FRAME_BYTES = 2 * 1024 * 1024L
    }
}
