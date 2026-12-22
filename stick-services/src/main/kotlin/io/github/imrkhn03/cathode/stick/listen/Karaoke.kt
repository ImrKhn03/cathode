package io.github.imrkhn03.cathode.stick.listen

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.audiofx.PresetReverb
import io.github.imrkhn03.cathode.library.LrcLib
import io.github.imrkhn03.cathode.library.LyricLine
import io.github.imrkhn03.cathode.library.lineAt
import io.github.imrkhn03.cathode.media.OpusDecoder
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.stick.core.CAPTURE_RATE
import io.github.imrkhn03.cathode.stick.media.MediaHub
import java.util.Base64
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What the TV shows while someone sings: the song, the line being sung and the next one. */
data class KaraokeScreen(
    val title: String?,
    val artist: String?,
    val lines: List<LyricLine>,
    val current: Int = -1,
    val singing: Boolean = false,
) {
    val now: String? get() = lines.getOrNull(current)?.text?.takeIf { it.isNotBlank() }
    val next: String? get() = lines.drop(current + 1).firstOrNull { it.text.isNotBlank() }?.text
}

/**
 * A phone's microphone through the TV's speakers, with a little hall reverb, and the song's timed lyrics on
 * screen. Lyrics follow whatever is playing, so any music app works.
 */
class Karaoke(private val media: MediaHub, private val lyrics: LrcLib) {
    private val mutex = Mutex()
    private val screen = MutableStateFlow<KaraokeScreen?>(null)
    private val out = MutableSharedFlow<FeatureEvent>(extraBufferCapacity = 16)
    private var singerId: String? = null
    private var decoder: OpusDecoder? = null
    private var track: AudioTrack? = null
    private var reverb: PresetReverb? = null
    private var song: Pair<String?, String?>? = null

    val shown: StateFlow<KaraokeScreen?> = screen.asStateFlow()
    val events: SharedFlow<FeatureEvent> = out.asSharedFlow()

    fun singer(): String? = singerId

    suspend fun start(deviceId: String): JsonObject = mutex.withLock {
        singerId = deviceId
        val playing = media.current()
        screen.value = KaraokeScreen(playing?.title, playing?.artist, emptyList())
        song = null
        buildJsonObject {
            put("codec", "opus")
            put("rate", CAPTURE_RATE)
            put("channels", 1)
            put("song", playing?.title)
        }
    }

    /** One Opus packet from the singer's phone, or the encoder's setup that comes before them. */
    suspend fun mic(deviceId: String, args: JsonObject): JsonElement = mutex.withLock {
        if (deviceId != singerId) throw FeatureException(ErrorCode.FORBIDDEN, "Someone else has the microphone")
        val setup = (args["setup"] as? JsonPrimitive)?.content
        val data = (args["data"] as? JsonPrimitive)?.content
        try {
            if (setup != null) open(Base64.getDecoder().decode(setup))
            if (data != null) {
                val opus = decoder ?: throw FeatureException(ErrorCode.BAD_REQUEST, "Send the setup first")
                val sound = track ?: throw FeatureException(ErrorCode.BAD_REQUEST, "Send the setup first")
                for (pcm in opus.decode(Base64.getDecoder().decode(data))) sound.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
            }
        } catch (_: IllegalArgumentException) {
            throw FeatureException(ErrorCode.BAD_REQUEST, "That is not base64")
        }
        buildJsonObject { put("ok", true) }
    }

    suspend fun stop() = mutex.withLock {
        singerId?.let { out.tryEmit(FeatureEvent(buildJsonObject { put("t", "karaoke.stopped") }, it)) }
        singerId = null
        close()
        screen.value = null
        song = null
    }

    /** Keeps the lyrics with the song: fetches them when the song changes and moves the line along. */
    suspend fun run() {
        while (true) {
            val showing = screen.value
            if (showing != null) {
                val playing = media.current()
                val key = playing?.title to playing?.artist
                if (key != song && playing?.title != null) {
                    song = key
                    val found = lyrics.synced(playing.title!!, playing.artist.orEmpty(), playing.durationMs?.let { (it / 1_000).toInt() })
                    screen.value = KaraokeScreen(playing.title, playing.artist, found.orEmpty())
                }
                screen.value?.let { now ->
                    val at = lineAt(now.lines, (playing?.positionMs ?: 0) + LEAD_MS)
                    val singing = track != null
                    if (at != now.current || singing != now.singing) screen.value = now.copy(current = at, singing = singing)
                }
            }
            delay(TICK_MS)
        }
    }

    private fun open(setup: ByteArray) {
        close()
        decoder = OpusDecoder(1, setup)
        val sound = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(CAPTURE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(AudioTrack.getMinBufferSize(CAPTURE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        reverb = try {
            PresetReverb(0, sound.audioSessionId).apply {
                preset = PresetReverb.PRESET_MEDIUMHALL
                enabled = true
            }
        } catch (_: RuntimeException) {
            null
        }
        sound.play()
        track = sound
    }

    private fun close() {
        reverb?.release()
        reverb = null
        track?.run {
            pause()
            flush()
            release()
        }
        track = null
        decoder?.close()
        decoder = null
    }

    private companion object {
        const val TICK_MS = 100L
        const val LEAD_MS = 150L
    }
}
