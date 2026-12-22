package io.github.imrkhn03.cathode.remote.client

import io.github.imrkhn03.cathode.protocol.NowPlaying
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackTest {
    private val song = NowPlaying(app = "music", durationMs = 200_000, positionMs = 60_000, playing = true)

    @Test
    fun `a playing title moves on with the clock`() {
        assertEquals(63_000, song.positionAt(receivedAtMs = 10_000, nowMs = 13_000))
    }

    @Test
    fun `a paused title stays where it was`() {
        assertEquals(60_000, song.copy(playing = false).positionAt(receivedAtMs = 10_000, nowMs = 13_000))
    }

    @Test
    fun `playback at double speed covers twice the ground`() {
        assertEquals(66_000, song.copy(speed = 2f).positionAt(receivedAtMs = 10_000, nowMs = 13_000))
    }

    @Test
    fun `the position never runs past the end`() {
        assertEquals(200_000, song.positionAt(receivedAtMs = 0, nowMs = 900_000))
    }

    @Test
    fun `a title of unknown length keeps counting`() {
        assertEquals(960_000, song.copy(durationMs = null).positionAt(receivedAtMs = 0, nowMs = 900_000))
    }

    @Test
    fun `a clock that went backwards does not rewind the title`() {
        assertEquals(60_000, song.positionAt(receivedAtMs = 10_000, nowMs = 9_000))
    }

    @Test
    fun `the lyric line is the last one that has started`() {
        val starts = listOf(1_000L, 5_000L, 9_000L)
        assertEquals(0, lyricIndexAt(starts, 1_000))
        assertEquals(1, lyricIndexAt(starts, 8_999))
        assertEquals(2, lyricIndexAt(starts, 60_000))
    }

    @Test
    fun `no lyric line is current before the first one starts`() {
        assertEquals(-1, lyricIndexAt(listOf(1_000L, 5_000L), 999))
        assertEquals(-1, lyricIndexAt(emptyList(), 5_000))
    }

    @Test
    fun `positions read like a player's clock`() {
        assertEquals("0:00", clockText(0))
        assertEquals("4:07", clockText(247_000))
        assertEquals("1:02:09", clockText(3_729_000))
        assertEquals("0:00", clockText(-500))
    }

    @Test
    fun `a changing picture is asked for four times a second`() {
        val pacer = PreviewPacer()
        assertEquals(200, pacer.delayAfter(FrameOutcome.CHANGED, tookMs = 50))
        assertEquals(200, pacer.delayAfter(FrameOutcome.CHANGED, tookMs = 50))
    }

    @Test
    fun `a still picture eases down to twice a second`() {
        val pacer = PreviewPacer()
        val waits = List(8) { pacer.delayAfter(FrameOutcome.SAME, tookMs = 0) }
        assertEquals(listOf(300L, 350L, 400L, 450L, 500L, 500L, 500L, 500L), waits)
    }

    @Test
    fun `the picture speeds up again as soon as it changes or is touched`() {
        val pacer = PreviewPacer()
        repeat(8) { pacer.delayAfter(FrameOutcome.SAME, tookMs = 0) }
        assertEquals(250, pacer.delayAfter(FrameOutcome.CHANGED, tookMs = 0))
        repeat(8) { pacer.delayAfter(FrameOutcome.SAME, tookMs = 0) }
        pacer.touched()
        assertEquals(300, pacer.delayAfter(FrameOutcome.SAME, tookMs = 0))
    }

    @Test
    fun `a slow link still leaves a gap between requests`() {
        assertEquals(50, PreviewPacer().delayAfter(FrameOutcome.CHANGED, tookMs = 900))
    }

    @Test
    fun `a TV that does not answer is asked less and less often`() {
        val pacer = PreviewPacer()
        val waits = List(6) { pacer.delayAfter(FrameOutcome.FAILED, tookMs = 8_000) }
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 8_000L, 8_000L), waits)
    }

    @Test
    fun `one answer ends the backing off`() {
        val pacer = PreviewPacer()
        repeat(3) { pacer.delayAfter(FrameOutcome.FAILED, tookMs = 0) }
        assertEquals(250, pacer.delayAfter(FrameOutcome.CHANGED, tookMs = 0))
        assertEquals(1_000, pacer.delayAfter(FrameOutcome.FAILED, tookMs = 0))
    }
}
