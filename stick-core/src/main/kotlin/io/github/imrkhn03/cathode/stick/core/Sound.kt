package io.github.imrkhn03.cathode.stick.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.sqrt

const val CAPTURE_RATE = 48_000
const val CAPTURE_CHANNELS = 2
const val FRAME_MS = 20
const val FRAME_BYTES = CAPTURE_RATE / 1_000 * FRAME_MS * CAPTURE_CHANNELS * Short.SIZE_BYTES
const val SPEECH_RATE = 16_000
const val SILENCE_DB = -96f

/** RMS level of 16-bit little-endian PCM in dB below full scale, [SILENCE_DB] for silence. */
fun levelDb(pcm: ByteArray, length: Int = pcm.size): Float {
    val samples = ByteBuffer.wrap(pcm, 0, length).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    if (!samples.hasRemaining()) return SILENCE_DB
    var sum = 0.0
    val count = samples.remaining()
    while (samples.hasRemaining()) {
        val s = samples.get() / FULL_SCALE
        sum += s * s
    }
    val rms = sqrt(sum / count)
    return if (rms <= 0.0) SILENCE_DB else (20 * log10(rms)).toFloat().coerceIn(SILENCE_DB, 0f)
}

/** Captured sound as speech recognisers want it: one channel at 16 kHz. */
fun toSpeechAudio(pcm: ByteArray, length: Int): ByteArray {
    val input = ByteBuffer.wrap(pcm, 0, length).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    val outFrames = input.remaining() / CAPTURE_CHANNELS / DECIMATION
    val out = ByteBuffer.allocate(outFrames * Short.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
    repeat(outFrames) {
        var sum = 0
        repeat(DECIMATION * CAPTURE_CHANNELS) { sum += input.get() }
        out.putShort((sum / (DECIMATION * CAPTURE_CHANNELS)).toShort())
    }
    return out.array()
}

/** [speech] from [toSpeechAudio] as a WAV file, the form cloud speech recognisers take. */
fun wav(speech: ByteArray): ByteArray = ByteBuffer.allocate(WAV_HEADER + speech.size).order(ByteOrder.LITTLE_ENDIAN).apply {
    put("RIFF".toByteArray())
    putInt(WAV_HEADER - 8 + speech.size)
    put("WAVEfmt ".toByteArray())
    putInt(16)
    putShort(1)
    putShort(1)
    putInt(SPEECH_RATE)
    putInt(SPEECH_RATE * Short.SIZE_BYTES)
    putShort(Short.SIZE_BYTES.toShort())
    putShort(16)
    put("data".toByteArray())
    putInt(speech.size)
    put(speech)
}.array()

/** What live subtitles show: the newest words, wrapped to the screen and cleared after a quiet stretch. */
class CaptionBoard(private val maxChars: Int = 42, private val maxLines: Int = 2, private val holdMs: Long = 4_000) {
    private var finished = ""
    private var speaking = ""
    private var lastHeardMs = Long.MIN_VALUE

    fun partial(text: String, nowMs: Long) {
        speaking = text.trim()
        lastHeardMs = nowMs
    }

    fun final(text: String, nowMs: Long) {
        val done = text.trim()
        if (done.isNotEmpty()) finished = done
        speaking = ""
        lastHeardMs = nowMs
    }

    fun lines(nowMs: Long): List<String> {
        if (lastHeardMs == Long.MIN_VALUE || nowMs - lastHeardMs > holdMs) return emptyList()
        val wrapped = wrap(finished) + wrap(speaking)
        return wrapped.takeLast(maxLines)
    }

    private fun wrap(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val lines = mutableListOf<String>()
        var line = StringBuilder()
        for (word in text.split(Regex("\\s+"))) {
            var rest = word
            while (rest.length > maxChars) {
                if (line.isNotEmpty()) {
                    lines += line.toString()
                    line = StringBuilder()
                }
                lines += rest.take(maxChars)
                rest = rest.drop(maxChars)
            }
            if (rest.isEmpty()) continue
            if (line.isNotEmpty() && line.length + 1 + rest.length > maxChars) {
                lines += line.toString()
                line = StringBuilder()
            }
            if (line.isNotEmpty()) line.append(' ')
            line.append(rest)
        }
        if (line.isNotEmpty()) lines += line.toString()
        return lines
    }
}

private const val FULL_SCALE = 32767.0
private const val WAV_HEADER = 44
private const val DECIMATION = CAPTURE_RATE / SPEECH_RATE
