package io.github.imrkhn03.cathode.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DozeWatchTest {
    private fun DozeWatch.feed(fromMs: Long, toMs: Long, closed: Boolean?): Int =
        (fromMs..toMs step 1_000).count { see(it, closed) }

    @Test
    fun `eyes closed for two minutes is noticed once`() {
        val watch = DozeWatch()
        assertEquals(0, watch.feed(0, 119_000, true))
        assertEquals(1, watch.feed(120_000, 300_000, true))
    }

    @Test
    fun `blinks of opening do not restart the watch`() {
        val watch = DozeWatch()
        watch.feed(0, 60_000, true)
        watch.feed(61_000, 62_000, false)
        assertEquals(1, watch.feed(63_000, 125_000, true))
    }

    @Test
    fun `eyes open for a few seconds start a new watch`() {
        val watch = DozeWatch()
        watch.feed(0, 90_000, true)
        watch.feed(91_000, 95_000, false)
        assertEquals(0, watch.feed(96_000, 200_000, true))
        assertEquals(1, watch.feed(216_000, 216_000, true))
    }

    @Test
    fun `losing the face for half a minute starts over`() {
        val watch = DozeWatch()
        watch.feed(0, 90_000, true)
        watch.feed(91_000, 121_000, null)
        assertEquals(0, watch.feed(122_000, 200_000, true))
    }

    @Test
    fun `both eyes must be shut`() {
        assertTrue(eyesClosed(0.8f, 0.7f))
        assertFalse(eyesClosed(0.9f, 0.2f))
    }
}
