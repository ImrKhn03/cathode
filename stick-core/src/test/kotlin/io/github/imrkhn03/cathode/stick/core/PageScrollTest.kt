package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageScrollTest {
    private val page = Scrollable(area = 2_560 * 1_328, down = true, up = false)
    private val carousel = Scrollable(area = 2_560 * 1_440, forward = true, sideways = true)

    @Test
    fun `down scrolls the list that can go down`() {
        assertEquals(1, pageScroll(down = true, listOf(carousel, page)))
    }

    @Test
    fun `of two lists the bigger one is the page`() {
        val panel = Scrollable(area = 400 * 600, down = true)
        assertEquals(1, pageScroll(down = true, listOf(panel, page)))
    }

    @Test
    fun `a carousel that turns sideways is never turned by down or up`() {
        assertNull(pageScroll(down = true, listOf(carousel)))
        assertNull(pageScroll(down = false, listOf(carousel.copy(backward = true))))
    }

    @Test
    fun `a list that only says forward and backward is scrolled that way`() {
        val old = Scrollable(area = 1_000, forward = true, backward = true)
        assertEquals(0, pageScroll(down = true, listOf(old)))
        assertEquals(0, pageScroll(down = false, listOf(old)))
    }

    @Test
    fun `a list that names its direction wins over one that does not`() {
        val old = Scrollable(area = 9_000_000, forward = true)
        assertEquals(1, pageScroll(down = true, listOf(old, page)))
    }

    @Test
    fun `one press drags the page about a row, not a whole screen`() {
        val (from, to) = pageDrag(down = true, top = 0, bottom = 1_000)
        assertEquals(650f, from, 0.5f)
        assertEquals(350f, to, 0.5f)
        assertEquals(to to from, pageDrag(down = false, top = 0, bottom = 1_000))
        assertEquals(500f to 440f, pageDrag(down = true, top = 370, bottom = 570))
    }

    @Test
    fun `a page already at its end has nowhere to go`() {
        assertNull(pageScroll(down = false, listOf(page)))
        assertNull(pageScroll(down = true, emptyList()))
    }
}
