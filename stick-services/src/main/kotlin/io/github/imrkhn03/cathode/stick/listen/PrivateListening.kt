package io.github.imrkhn03.cathode.stick.listen

import android.content.Context
import android.media.AudioManager
import io.github.imrkhn03.cathode.media.OpusEncoder
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.stick.core.CAPTURE_CHANNELS
import io.github.imrkhn03.cathode.stick.core.CAPTURE_RATE
import io.github.imrkhn03.cathode.stick.core.levelDb
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The TV's sound sent to remotes for their headphones, while the TV's own speaker stays quiet. Each
 * listener gets the same Opus packets, addressed to it alone.
 */
class PrivateListening(private val context: Context, private val capture: SoundCapture, private val scope: CoroutineScope) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val mutex = Mutex()
    private val listeners = linkedSetOf<String>()

    /** Listeners already sent the decoder setup, which travels with each one's first packet. */
    private val primed = mutableSetOf<String>()
    private var job: Job? = null
    private var encoder: OpusEncoder? = null
    private var mutedHere = false
    private val out = MutableSharedFlow<FeatureEvent>(extraBufferCapacity = OUT_BUFFER, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val events: SharedFlow<FeatureEvent> = out.asSharedFlow()

    fun listening(): List<String> = synchronized(listeners) { listeners.toList() }

    /** Null when the TV's sound could not be captured. */
    suspend fun start(deviceId: String): JsonObject? = mutex.withLock {
        if (job == null) {
            if (!capture.hold(HOLDER)) return@withLock null
            val opus = OpusEncoder(CAPTURE_CHANNELS).also { encoder = it }
            muteSpeaker()
            job = scope.launch(Dispatchers.Default) {
                var seq = 0L
                capture.frames.collect { frame ->
                    val level = levelDb(frame)
                    for (packet in opus.encode(frame)) {
                        val data = Base64.getEncoder().encodeToString(packet)
                        for (to in listening()) {
                            val first = synchronized(primed) { primed.add(to) }
                            out.tryEmit(
                                FeatureEvent(
                                    buildJsonObject {
                                        put("t", "audio")
                                        put("seq", seq)
                                        put("data", data)
                                        put("level", level)
                                        if (first) opus.setup?.let { put("setup", Base64.getEncoder().encodeToString(it)) }
                                    },
                                    to,
                                ),
                            )
                        }
                        seq++
                    }
                }
            }
        }
        synchronized(listeners) { listeners += deviceId }
        describe()
    }

    private fun describe(): JsonObject = buildJsonObject {
        put("codec", "opus")
        put("rate", CAPTURE_RATE)
        put("channels", CAPTURE_CHANNELS)
        encoder?.setup?.let { put("setup", Base64.getEncoder().encodeToString(it)) }
    }

    /** The encoder's setup appears with its first packet, so a remote that started early asks again. */
    fun setup(): JsonObject = describe()

    suspend fun stop(deviceId: String) = mutex.withLock {
        val empty = synchronized(listeners) {
            listeners -= deviceId
            listeners.isEmpty()
        }
        synchronized(primed) { primed -= deviceId }
        out.tryEmit(FeatureEvent(buildJsonObject { put("t", "stopped") }, deviceId))
        if (empty) shutDown()
    }

    suspend fun stopAll() = mutex.withLock {
        val everyone = synchronized(listeners) { listeners.toList().also { listeners.clear() } }
        everyone.forEach { out.tryEmit(FeatureEvent(buildJsonObject { put("t", "stopped") }, it)) }
        shutDown()
    }

    private suspend fun shutDown() {
        job?.cancelAndJoin()
        synchronized(primed) { primed.clear() }
        job = null
        encoder?.close()
        encoder = null
        restoreSpeaker()
        capture.release(HOLDER)
    }

    private fun muteSpeaker() {
        if (audio.isStreamMute(AudioManager.STREAM_MUSIC)) return
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
        mutedHere = true
    }

    private fun restoreSpeaker() {
        if (!mutedHere) return
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
        mutedHere = false
    }

    private companion object {
        const val HOLDER = "private-listening"
        const val OUT_BUFFER = 200
    }
}
