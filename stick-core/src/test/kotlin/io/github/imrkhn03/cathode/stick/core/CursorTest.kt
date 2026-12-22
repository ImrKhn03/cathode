package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CursorTest {
    private val wide = 16f / 9f

    @Test
    fun `the cursor starts in the middle of the picture`() {
        assertEquals(Cursor(0.5f, 0.5f), Cursor())
    }

    @Test
    fun `the same finger distance covers the same distance on screen across and down`() {
        val moved = Cursor().movedBy(dx = 0.09f, dy = 0.09f, aspect = wide)
        assertEquals(0.59f, moved.x, 1e-6f)
        assertEquals(0.5f + 0.09f * wide, moved.y, 1e-6f)
    }

    @Test
    fun `the cursor stops at the edges`() {
        assertEquals(Cursor(1f, 0f), Cursor(0.9f, 0.1f).movedBy(dx = 0.5f, dy = -0.5f, aspect = wide))
    }

    @Test
    fun `a scroll drags the content by the asked distance from under the cursor`() {
        val stroke = Cursor(0.5f, 0.5f).scrollStroke(dx = 0f, dy = -0.1f, aspect = wide)
        assertEquals(0.5f, stroke.x1, 1e-6f)
        assertEquals(0.5f, stroke.y1, 1e-6f)
        assertEquals(0.5f, stroke.x2, 1e-6f)
        assertEquals(0.5f - 0.1f * wide, stroke.y2, 1e-6f)
    }

    @Test
    fun `a scroll near an edge keeps its full length and stays on the picture`() {
        val stroke = Cursor(0.5f, 0.01f).scrollStroke(dx = 0f, dy = -0.2f, aspect = wide)
        assertEquals(0.2f * wide, stroke.y1 - stroke.y2, 1e-6f)
        assertTrue(stroke.y2 >= 0f && stroke.y1 <= 1f)
    }

    @Test
    fun `an oversized scroll is cut to what fits on the picture`() {
        val stroke = Cursor().scrollStroke(dx = 4f, dy = 0f, aspect = wide)
        assertTrue(stroke.x1 >= 0f && stroke.x2 <= 1f)
        assertEquals(0.9f, stroke.x2 - stroke.x1, 1e-6f)
    }
}
