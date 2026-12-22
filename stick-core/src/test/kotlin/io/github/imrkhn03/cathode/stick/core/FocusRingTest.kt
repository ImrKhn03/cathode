package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FocusRingTest {
    private val wide = 2560
    private val tall = 1440

    @Test
    fun `a button or a list row gets a ring where it sits`() {
        assertEquals(FocusBox(100, 200, 400, 300), ringFor(100, 200, 400, 300, wide, tall))
        assertEquals("a row across the whole screen is still one item", FocusBox(0, 600, 2560, 700), ringFor(0, 600, 2560, 700, wide, tall))
    }

    @Test
    fun `a whole screen or a film playing full screen gets no ring`() {
        assertNull(ringFor(0, 0, 2560, 1440, wide, tall))
        assertNull("a player that leaves only a thin bar", ringFor(0, 0, 2560, 1300, wide, tall))
        assertNull("a page-sized panel", ringFor(200, 100, 2400, 1340, wide, tall))
    }

    @Test
    fun `an item partly scrolled off the screen is ringed where it shows`() {
        assertEquals(FocusBox(0, 1300, 500, 1440), ringFor(-40, 1300, 500, 1600, wide, tall))
    }

    @Test
    fun `nothing is drawn for an item with no size or one that is off the screen`() {
        assertNull(ringFor(100, 100, 100, 300, wide, tall))
        assertNull(ringFor(100, 1500, 400, 1700, wide, tall))
        assertNull(ringFor(2600, 100, 2900, 300, wide, tall))
        assertNull("a speck too small to be a control", ringFor(100, 100, 104, 103, wide, tall))
        assertNull("a screen with no size", ringFor(0, 0, 100, 100, 0, 0))
    }
}
