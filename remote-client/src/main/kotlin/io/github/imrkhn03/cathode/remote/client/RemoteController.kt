package io.github.imrkhn03.cathode.remote.client

import io.github.imrkhn03.cathode.pairing.LinkException
import io.github.imrkhn03.cathode.pairing.LinkFailure
import io.github.imrkhn03.cathode.protocol.AppEntry
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.protocol.Event
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.protocol.Reply
import io.github.imrkhn03.cathode.protocol.StickStatus
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

enum class FailureReason { UNREACHABLE, WRONG_CODE, PAIRING_LOCKED, PAIRING_BUSY, NOT_PAIRED, REFUSED }

sealed interface CallResult {
    data class Ok(val data: JsonElement) : CallResult
    data class Refused(val code: ErrorCode, val message: String) : CallResult
    data object Unreachable : CallResult
}

sealed interface Connection {
    data object Idle : Connection
    data class Connecting(val name: String) : Connection
    data class NeedsCode(val name: String) : Connection
    data class Connected(val tv: SavedTv) : Connection
    data class Failed(val name: String, val reason: FailureReason) : Connection
}

/** A name for this install that a TV can match when it pairs again, without learning [seed] itself. */
fun remoteTag(seed: String?): String =
    if (seed.isNullOrEmpty()) {
        ""
    } else {
        MessageDigest.getInstance("SHA-256").digest("cathode-remote:$seed".encodeToByteArray())
            .take(TAG_BYTES).joinToString("") { "%02x".format(it) }
    }

private const val TAG_BYTES = 16

class RemoteController(
    private val scope: CoroutineScope,
    private val store: TvStore,
    private val deviceName: String,
    private val deviceTag: String = "",
    private val client: RemoteClient = RemoteClient(),
    private val retryDelayMs: Long = 1_500,
) {
    private val connectionState = MutableStateFlow<Connection>(Connection.Idle)
    private val statusState = MutableStateFlow<StickStatus?>(null)
    private val appsState = MutableStateFlow<List<AppEntry>>(emptyList())
    private val fieldState = MutableStateFlow<Event.TextField?>(null)
    private val refusalFlow = MutableSharedFlow<Reply.Error>(extraBufferCapacity = 8)
    private val playingState = MutableStateFlow<NowPlaying?>(null)
    private val featureFlow = MutableSharedFlow<Event.Feature>(extraBufferCapacity = 64)
    private val outbox = Channel<Command>(capacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val icons = ConcurrentHashMap<String, ByteArray>()

    private var job: Job? = null
    private var codeEntry: CompletableDeferred<String>? = null

    @Volatile
    private var session: RemoteSession? = null

    val connection: StateFlow<Connection> get() = connectionState
    val status: StateFlow<StickStatus?> get() = statusState
    val apps: StateFlow<List<AppEntry>> get() = appsState

    /** The text field focused on the TV, or null when there is none to type into. */
    val textField: StateFlow<Event.TextField?> get() = fieldState

    /** Commands the TV turned down, such as a guest trying to type. */
    val refusals: SharedFlow<Reply.Error> get() = refusalFlow

    val nowPlaying: StateFlow<NowPlaying?> get() = playingState

    val featureEvents: SharedFlow<Event.Feature> get() = featureFlow

    fun connect(tv: SavedTv) = begin(tv.name) {
        stayConnected(client.connect(this, tv.host, tv.port, tv.pairedKey()), tv)
    }

    /** Pairs with the TV at [host], unless it already knows this remote: then it just connects. */
    fun pair(name: String, host: String, port: Int) = begin(name) {
        for (known in store.tvs.value) {
            val opened = try {
                client.connect(this, host, port, known.pairedKey())
            } catch (e: LinkException) {
                if (e.failure == LinkFailure.UNKNOWN_DEVICE || e.failure == LinkFailure.BAD_PROOF) continue
                throw e
            }
            stayConnected(opened, store.save(known.copy(host = host, port = port)))
        }
        val entry = CompletableDeferred<String>()
        codeEntry = entry
        var saved: SavedTv? = null
        val opened = client.pairAndConnect(
            scope = this,
            host = host,
            port = port,
            deviceName = deviceName,
            deviceTag = deviceTag,
            askCode = {
                connectionState.value = Connection.NeedsCode(name)
                entry.await().also { connectionState.value = Connection.Connecting(name) }
            },
            onPaired = { key ->
                saved = store.save(
                    SavedTv(key.deviceId, name, host, port, Base64.getEncoder().encodeToString(key.key)),
                )
            },
        )
        stayConnected(opened, checkNotNull(saved))
    }

    fun submitCode(code: String) {
        codeEntry?.complete(code.trim())
    }

    fun disconnect() {
        val running = job
        job = scope.launch {
            running?.cancelAndJoin()
            connectionState.value = Connection.Idle
        }
    }

    fun forget(tv: SavedTv) {
        if ((connectionState.value as? Connection.Connected)?.tv?.deviceId == tv.deviceId) disconnect()
        store.forget(tv.deviceId)
    }

    /** Queues a command for the connected TV. Dropped when there is none. */
    fun send(command: Command) {
        if (session != null) outbox.trySend(command)
    }

    /** Asks the connected TV and waits up to [timeoutMs] for the answer. Null when there is no TV or it did not answer. */
    suspend fun ask(command: Command, timeoutMs: Long = ASK_TIMEOUT_MS): Reply? = try {
        session?.request(command, timeoutMs)
    } catch (_: IOException) {
        null
    } catch (_: TimeoutCancellationException) {
        null
    }

    suspend fun call(
        feature: String,
        action: String,
        args: JsonObject = JsonObject(emptyMap()),
        timeoutMs: Long = ASK_TIMEOUT_MS,
    ): CallResult =
        when (val reply = ask(Command.Call(feature, action, args), timeoutMs)) {
            is Reply.Data -> CallResult.Ok(reply.data)
            is Reply.Error -> CallResult.Refused(reply.code, reply.message)
            else -> CallResult.Unreachable
        }

    suspend fun icon(packageName: String): ByteArray? {
        icons[packageName]?.let { return it }
        val png = (ask(Command.AppIcon(packageName)) as? Reply.Icon)
            ?.let { Base64.getDecoder().decode(it.pngBase64) }
            ?: return null
        icons[packageName] = png
        return png
    }

    private fun begin(name: String, block: suspend CoroutineScope.() -> Unit) {
        val previous = job
        job = scope.launch {
            previous?.cancelAndJoin()
            connectionState.value = Connection.Connecting(name)
            try {
                coroutineScope(block)
            } catch (e: LinkException) {
                connectionState.value = Connection.Failed(name, reasonFor(e.failure))
            } catch (e: TimeoutCancellationException) {
                connectionState.value = Connection.Failed(name, FailureReason.UNREACHABLE)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                connectionState.value = Connection.Failed(name, FailureReason.UNREACHABLE)
            } finally {
                codeEntry = null
            }
        }
    }

    /** Serves [first], and every time a session is lost keeps trying until the TV answers again. */
    private suspend fun CoroutineScope.stayConnected(first: RemoteSession, tv: SavedTv): Nothing {
        var live = first
        while (true) {
            serve(live, tv)
            connectionState.value = Connection.Connecting(tv.name)
            live = reopen(tv)
        }
    }

    private suspend fun CoroutineScope.reopen(tv: SavedTv): RemoteSession {
        while (true) {
            delay(retryDelayMs)
            try {
                return client.connect(this, tv.host, tv.port, tv.pairedKey())
            } catch (_: IOException) {
            } catch (_: TimeoutCancellationException) {
            }
        }
    }

    private suspend fun serve(opened: RemoteSession, tv: SavedTv) {
        try {
            coroutineScope {
                session = opened
                while (outbox.tryReceive().isSuccess) Unit
                connectionState.value = Connection.Connected(tv)
                launch {
                    opened.events.collect {
                        when (it) {
                            is Event.Status -> statusState.value = it.status
                            is Event.TextField -> fieldState.value = it.takeIf { field -> field.focused }
                            is Event.Playing -> playingState.value = it.nowPlaying
                            is Event.Feature -> featureFlow.tryEmit(it)
                        }
                    }
                }
                launch {
                    (opened.request(Command.GetStatus) as? Reply.Status)?.let {
                        statusState.value = it.status
                        if (it.status.id.isNotEmpty() && it.status.id != tv.stickId) {
                            store.save(tv.copy(stickId = it.status.id))
                        }
                    }
                    (opened.request(Command.ListApps) as? Reply.Apps)?.let { appsState.value = it.apps }
                    (opened.request(Command.GetNowPlaying) as? Reply.Playing)?.let { playingState.value = it.nowPlaying }
                    for (command in outbox) {
                        val reply = opened.request(command)
                        if (reply is Reply.Error) refusalFlow.tryEmit(reply)
                    }
                }
                opened.ended.join()
                coroutineContext.cancelChildren()
            }
        } catch (_: IOException) {
        } finally {
            session = null
            statusState.value = null
            fieldState.value = null
            playingState.value = null
            withContext(NonCancellable) { opened.close() }
        }
    }

    private fun reasonFor(failure: LinkFailure): FailureReason = when (failure) {
        LinkFailure.WRONG_CODE -> FailureReason.WRONG_CODE
        LinkFailure.PAIRING_LOCKED -> FailureReason.PAIRING_LOCKED
        LinkFailure.PAIRING_BUSY -> FailureReason.PAIRING_BUSY
        LinkFailure.UNKNOWN_DEVICE -> FailureReason.NOT_PAIRED
        LinkFailure.TIMEOUT -> FailureReason.UNREACHABLE
        LinkFailure.BAD_PROOF, LinkFailure.BAD_MESSAGE, LinkFailure.UNSUPPORTED_VERSION -> FailureReason.REFUSED
    }

    private companion object {
        const val ASK_TIMEOUT_MS = 8_000L
    }
}
