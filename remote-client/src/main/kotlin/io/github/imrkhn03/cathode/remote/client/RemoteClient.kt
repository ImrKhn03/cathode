package io.github.imrkhn03.cathode.remote.client

import io.github.imrkhn03.cathode.pairing.LinkException
import io.github.imrkhn03.cathode.pairing.LinkFailure
import io.github.imrkhn03.cathode.pairing.PairedKey
import io.github.imrkhn03.cathode.pairing.RemoteLink
import io.github.imrkhn03.cathode.pairing.SecureLink
import io.github.imrkhn03.cathode.pairing.WebSocketTransport
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.Event
import io.github.imrkhn03.cathode.protocol.LINK_PATH
import io.github.imrkhn03.cathode.protocol.MalformedFrameException
import io.github.imrkhn03.cathode.protocol.Packet
import io.github.imrkhn03.cathode.protocol.Reply
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.close
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class RemoteClient : AutoCloseable {
    private val http = HttpClient(CIO) {
        install(WebSockets) {
            pingIntervalMillis = PING_MS
        }
    }

    /**
     * Pairs with the TV at [host], then opens a session on the same connection. [onPaired] runs as soon as
     * the key exists, so it is saved even if the session then fails.
     */
    suspend fun pairAndConnect(
        scope: CoroutineScope,
        host: String,
        port: Int,
        deviceName: String,
        askCode: suspend () -> String,
        deviceTag: String = "",
        onPaired: suspend (PairedKey) -> Unit,
    ): RemoteSession = withSocket(host, port) { socket, link ->
        val paired = link.pair(deviceName, deviceTag, askCode)
        onPaired(paired)
        RemoteSession(scope, socket, link.open(paired))
    }

    suspend fun connect(scope: CoroutineScope, host: String, port: Int, paired: PairedKey): RemoteSession =
        withSocket(host, port) { socket, link -> RemoteSession(scope, socket, link.open(paired)) }

    private suspend fun withSocket(
        host: String,
        port: Int,
        block: suspend (DefaultClientWebSocketSession, RemoteLink) -> RemoteSession,
    ): RemoteSession {
        val socket = try {
            withTimeout(CONNECT_TIMEOUT_MS) { http.webSocketSession(host = host, port = port, path = LINK_PATH) }
        } catch (e: IOException) {
            throw UnreachableException("Cannot reach $host:$port", e)
        }
        var handedOver = false
        try {
            return block(socket, RemoteLink(WebSocketTransport(socket))).also { handedOver = true }
        } catch (e: ClosedReceiveChannelException) {
            throw LinkException(LinkFailure.BAD_MESSAGE, "The TV closed the connection", e)
        } catch (e: MalformedFrameException) {
            throw LinkException(LinkFailure.BAD_MESSAGE, "The TV sent something unreadable", e)
        } finally {
            if (!handedOver) socket.close()
        }
    }

    override fun close() = http.close()

    private companion object {
        const val PING_MS = 15_000L
        const val CONNECT_TIMEOUT_MS = 8_000L
    }
}

class UnreachableException(message: String, cause: Throwable) : IOException(message, cause)

class RemoteSession internal constructor(
    scope: CoroutineScope,
    private val socket: DefaultClientWebSocketSession,
    private val link: SecureLink,
) {
    private val nextId = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<Reply>>()
    private val eventFlow = MutableSharedFlow<Event>(extraBufferCapacity = 32)
    private val reader: Job

    val events: SharedFlow<Event> get() = eventFlow

    /** Completes when the connection ends, for any reason. */
    val ended: Job get() = reader

    init {
        reader = scope.launch {
            try {
                while (true) {
                    when (val packet = link.receive()) {
                        is Packet.Response -> pending.remove(packet.id)?.complete(packet.reply)
                        is Packet.Push -> eventFlow.tryEmit(packet.event)
                        is Packet.Request -> Unit
                    }
                }
            } catch (_: LinkException) {
            } catch (_: MalformedFrameException) {
            } catch (_: ClosedReceiveChannelException) {
            } catch (_: IOException) {
            } finally {
                pending.values.forEach { it.completeExceptionally(IOException(ENDED)) }
                pending.clear()
            }
        }
    }

    suspend fun request(command: Command, timeoutMs: Long = timeoutFor(command)): Reply {
        val id = nextId.getAndIncrement()
        val reply = CompletableDeferred<Reply>()
        pending[id] = reply
        try {
            if (!reader.isActive) throw IOException(ENDED)
            link.send(Packet.Request(id, command))
            return withTimeout(timeoutMs) { reply.await() }
        } finally {
            pending.remove(id)
        }
    }

    suspend fun close() {
        reader.cancel()
        socket.close()
    }

    private companion object {
        const val REQUEST_TIMEOUT_MS = 8_000L

        /** The assistant may take several rounds and work an app step by step, so feature calls can run long. */
        const val CALL_TIMEOUT_MS = 180_000L

        fun timeoutFor(command: Command): Long = if (command is Command.Call) CALL_TIMEOUT_MS else REQUEST_TIMEOUT_MS
        const val ENDED = "The connection to the TV ended"
    }
}
