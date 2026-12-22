package io.github.imrkhn03.cathode.remote

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import io.github.imrkhn03.cathode.media.OpusDecoder
import io.github.imrkhn03.cathode.media.OpusEncoder
import io.github.imrkhn03.cathode.remote.client.CallResult
import io.github.imrkhn03.cathode.remote.client.Connection
import io.github.imrkhn03.cathode.remote.client.ListenEvent
import io.github.imrkhn03.cathode.remote.client.RemoteController
import io.github.imrkhn03.cathode.remote.client.SoundFormat
import io.github.imrkhn03.cathode.remote.client.listenEvent
import io.github.imrkhn03.cathode.remote.client.soundFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.util.Base64

/**
 * Sound between this phone and the TV: the TV's sound in this phone's headphones, and this phone's microphone
 * through the TV's speakers for karaoke. Both stop when the TV says so or the connection drops.
 */
class RemoteSound(context: Context, private val controller: RemoteController, private val scope: CoroutineScope) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val listeningState = MutableStateFlow(false)
    private val singingState = MutableStateFlow(false)
    private var ear: Job? = null
    private var voice: Job? = null

    val listening: StateFlow<Boolean> = listeningState.asStateFlow()
    val singing: StateFlow<Boolean> = singingState.asStateFlow()

    /** Starts the TV's sound on this phone. Answers why it could not, or null once it is on its way. */
    suspend fun listen(): String? {
        if (ear?.isActive == true) return null
        val format = when (val reply = controller.call("listen", "private.start")) {
            is CallResult.Ok -> soundFormat(reply.data) ?: return "This TV sends sound this phone cannot play"
            is CallResult.Refused -> return reply.message
            CallResult.Unreachable -> return "The TV did not answer"
        }
        ear = scope.launch(Dispatchers.Default) { play(format) }
        return null
    }

    suspend fun stopListening() {
        ear?.cancelAndJoin()
        ear = null
        controller.call("listen", "private.stop")
    }

    /** Opens this phone's microphone onto the TV's speakers. The caller has the microphone permission. */
    suspend fun sing(): String? {
        if (voice?.isActive == true) return null
        val format = when (val reply = controller.call("listen", "karaoke.start")) {
            is CallResult.Ok -> soundFormat(reply.data) ?: return "This TV takes sound this phone cannot send"
            is CallResult.Refused -> return reply.message
            CallResult.Unreachable -> return "The TV did not answer"
        }
        voice = scope.launch(Dispatchers.IO) { record(format) }
        return null
    }

    suspend fun stopSinging() {
        val singer = voice ?: return
        singer.cancelAndJoin()
        voice = null
        controller.call("listen", "karaoke.stop")
    }

    private suspend fun play(format: SoundFormat) {
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()
        val mask = if (format.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        var decoder: OpusDecoder? = null
        var track: AudioTrack? = null
        var held = false
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> scope.launch { stopListening() }
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> held = true
                    AudioManager.AUDIOFOCUS_GAIN -> held = false
                }
            }
            .build()
        listeningState.value = true
        try {
            audio.requestAudioFocus(focus)
            val sound = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(format.rate).setChannelMask(mask).build())
                .setBufferSizeInBytes(AudioTrack.getMinBufferSize(format.rate, mask, AudioFormat.ENCODING_PCM_16BIT) * JITTER_BUFFERS)
                .build()
                .also { track = it }
            sound.play()
            var setup = format.setup
            coroutineScope {
                val lost = launch {
                    controller.connection.first { it !is Connection.Connected }
                    this@coroutineScope.cancel()
                }
                controller.featureEvents
                    .filter { it.feature == "listen" }
                    .mapNotNull { listenEvent(it.data) }
                    .takeWhile { it != ListenEvent.PrivateStopped }
                    .collect { heard ->
                        if (heard !is ListenEvent.Sound) return@collect
                        val opus = decoder ?: run {
                            setup = heard.setup ?: setup ?: (controller.call("listen", "private.setup") as? CallResult.Ok)?.data?.let(::soundFormat)?.setup
                            setup?.let { OpusDecoder(format.channels, it, format.rate) }?.also { decoder = it }
                        } ?: return@collect
                        for (pcm in opus.decode(heard.packet)) {
                            if (!held) sound.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
                        }
                    }
                lost.cancel()
            }
        } catch (_: IllegalStateException) {
        } catch (_: IllegalArgumentException) {
        } catch (_: IOException) {
        } finally {
            audio.abandonAudioFocusRequest(focus)
            decoder?.close()
            track?.release()
            listeningState.value = false
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun record(format: SoundFormat) {
        val frame = ByteArray(format.rate / FRAMES_PER_SECOND * BYTES_PER_SAMPLE)
        val source = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaRecorder.AudioSource.VOICE_PERFORMANCE else MediaRecorder.AudioSource.MIC
        val smallest = AudioRecord.getMinBufferSize(format.rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        var recorder: AudioRecord? = null
        var encoder: OpusEncoder? = null
        singingState.value = true
        try {
            val microphone = AudioRecord(source, format.rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(smallest, frame.size * 4)).also { recorder = it }
            if (microphone.state != AudioRecord.STATE_INITIALIZED) return
            val opus = OpusEncoder(1, format.rate, VOICE_BITRATE).also { encoder = it }
            microphone.startRecording()
            coroutineScope {
                val watchers = listOf(
                    launch {
                        controller.connection.first { it !is Connection.Connected }
                        this@coroutineScope.cancel()
                    },
                    launch {
                        controller.featureEvents.first { it.feature == "listen" && listenEvent(it.data) == ListenEvent.KaraokeStopped }
                        this@coroutineScope.cancel()
                    },
                )
                var setupSent = false
                var live = true
                while (live && isActive) {
                    var filled = 0
                    while (live && filled < frame.size) {
                        val read = microphone.read(frame, filled, frame.size - filled)
                        if (read <= 0) live = false else filled += read
                    }
                    if (!live) break
                    for (packet in opus.encode(frame)) {
                        val setup = opus.setup.takeIf { !setupSent }
                        val sent = controller.call(
                            "listen",
                            "karaoke.mic",
                            JsonObject(
                                buildMap {
                                    if (setup != null) put("setup", JsonPrimitive(Base64.getEncoder().encodeToString(setup)))
                                    put("data", JsonPrimitive(Base64.getEncoder().encodeToString(packet)))
                                },
                            ),
                        )
                        if (sent !is CallResult.Ok) live = false
                        if (setup != null) setupSent = true
                    }
                }
                watchers.forEach { it.cancel() }
            }
        } catch (_: IllegalStateException) {
        } catch (_: IllegalArgumentException) {
        } catch (_: IOException) {
        } finally {
            recorder?.release()
            encoder?.close()
            singingState.value = false
        }
    }

    private companion object {
        const val JITTER_BUFFERS = 4
        const val FRAMES_PER_SECOND = 50
        const val BYTES_PER_SAMPLE = 2
        const val VOICE_BITRATE = 48_000
    }
}
