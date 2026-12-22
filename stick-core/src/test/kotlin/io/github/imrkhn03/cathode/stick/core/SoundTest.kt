package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

class SoundTest {
    private fun pcm(frames: Int, sample: (frame: Int, channel: Int) -> Int): ByteArray {
        val buf = ByteBuffer.allocate(frames * CAPTURE_CHANNELS * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until frames) for (c in 0 until CAPTURE_CHANNELS) buf.putShort(sample(f, c).toShort())
        return buf.array()
    }

    @Test
    fun `a frame is twenty milliseconds of 48 kHz stereo 16-bit sound`() {
        assertEquals(3840, FRAME_BYTES)
    }

    @Test
    fun `silence reads as the floor and full scale as 0 dB`() {
        assertEquals(SILENCE_DB, levelDb(pcm(960) { _, _ -> 0 }), 0.01f)
        assertEquals(0f, levelDb(pcm(960) { f, _ -> if (f % 2 == 0) 32767 else -32767 }), 0.01f)
    }

    @Test
    fun `a half-scale sine is about 9 dB down`() {
        val sine = pcm(960) { f, _ -> (16384 * sin(2 * PI * 1000 * f / CAPTURE_RATE)).roundToInt() }
        assertEquals(-9.03f, levelDb(sine), 0.1f)
    }

    @Test
    fun `only the given length is measured`() {
        val loudThenSilent = pcm(480) { f, _ -> if (f < 240) 32767 else 0 }
        assertEquals(0f, levelDb(loudThenSilent, length = 240 * 4), 0.01f)
    }

    @Test
    fun `speech audio is mono at 16 kHz, averaging channels and each run of three samples`() {
        val stereo = pcm(6) { f, c -> if (c == 0) 300 * (f + 1) else 100 * (f + 1) }
        val mono = ByteBuffer.wrap(toSpeechAudio(stereo, stereo.size)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(4, mono.capacity())
        assertEquals(400, mono.getShort(0).toInt())
        assertEquals(1000, mono.getShort(2).toInt())
    }

    @Test
    fun `a ragged tail shorter than three frames is dropped`() {
        val stereo = pcm(4) { _, _ -> 1000 }
        assertEquals(2, toSpeechAudio(stereo, stereo.size).size)
    }

    @Test
    fun `a WAV file says mono 16 kHz 16-bit and carries the samples unchanged`() {
        val samples = byteArrayOf(1, 2, 3, 4)
        val file = wav(samples)
        val head = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(file, 0, 4))
        assertEquals(file.size - 8, head.getInt(4))
        assertEquals("WAVEfmt ", String(file, 8, 8))
        assertEquals(1, head.getShort(20).toInt())
        assertEquals(1, head.getShort(22).toInt())
        assertEquals(SPEECH_RATE, head.getInt(24))
        assertEquals(SPEECH_RATE * 2, head.getInt(28))
        assertEquals(16, head.getShort(34).toInt())
        assertEquals("data", String(file, 36, 4))
        assertEquals(4, head.getInt(40))
        assertEquals(samples.toList(), file.copyOfRange(44, 48).toList())
    }

    @Test
    fun `captions keep the newest two lines, wrapped at word boundaries`() {
        val board = CaptionBoard(maxChars = 20, maxLines = 2, holdMs = 4_000)
        board.final("The quick brown fox jumps over", nowMs = 0)
        board.partial("the lazy dog and keeps running", nowMs = 100)
        assertEquals(listOf("the lazy dog and", "keeps running"), board.lines(nowMs = 200))
    }

    @Test
    fun `a partial is replaced as it grows rather than appended`() {
        val board = CaptionBoard(maxChars = 40)
        board.partial("hello", nowMs = 0)
        board.partial("hello there", nowMs = 50)
        assertEquals(listOf("hello there"), board.lines(nowMs = 60))
    }

    @Test
    fun `the last finished sentence stays above the one being spoken`() {
        val board = CaptionBoard(maxChars = 40)
        board.final("Where were you", nowMs = 0)
        board.partial("at the station", nowMs = 100)
        assertEquals(listOf("Where were you", "at the station"), board.lines(nowMs = 150))
    }

    @Test
    fun `captions clear after a quiet stretch`() {
        val board = CaptionBoard(maxChars = 40, holdMs = 4_000)
        board.final("Goodbye", nowMs = 0)
        assertEquals(listOf("Goodbye"), board.lines(nowMs = 3_999))
        assertTrue(board.lines(nowMs = 4_001).isEmpty())
    }

    @Test
    fun `a single word longer than a line is cut rather than lost`() {
        val board = CaptionBoard(maxChars = 5)
        board.final("supercalifragilistic", nowMs = 0)
        assertEquals(listOf("ragil", "istic"), board.lines(nowMs = 1))
        board.final("abcdefg", nowMs = 2)
        assertEquals(listOf("abcde", "fg"), board.lines(nowMs = 3))
    }
}
