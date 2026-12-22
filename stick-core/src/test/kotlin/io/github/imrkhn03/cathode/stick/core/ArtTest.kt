package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtTest {
    private val white = 0xFFFFFFFF.toInt()
    private val red = 0xFFFF0033.toInt()
    private val blue = 0xFF1565C0.toInt()
    private val yellow = 0xFFFFD600.toInt()

    private fun pixels(vararg runs: Pair<Int, Int>): IntArray = runs.flatMap { (color, count) -> List(count) { color } }.toIntArray()

    private fun r(color: Int) = color shr 16 and 0xFF
    private fun g(color: Int) = color shr 8 and 0xFF
    private fun b(color: Int) = color and 0xFF

    @Test
    fun `a red mark on a white disc is red, not pink`() {
        val color = brandColor(pixels(white to 70, red to 30))
        assertEquals(red, color)
    }

    @Test
    fun `the hue with the most vivid pixels wins over a smaller accent`() {
        val color = brandColor(pixels(blue to 60, yellow to 15, white to 25))
        assertTrue("expected blue, got ${Integer.toHexString(color)}", b(color) > r(color) && b(color) > g(color))
    }

    @Test
    fun `a grey or black-and-white icon gets the neutral tile colour`() {
        assertEquals(NEUTRAL_TILE_COLOR, brandColor(pixels(white to 50, 0xFF202020.toInt() to 40, 0xFF808080.toInt() to 10)))
    }

    @Test
    fun `transparent pixels are ignored and an empty icon gets the neutral`() {
        assertEquals(red, brandColor(pixels(0x00FFFFFF to 500, red to 20)))
        assertEquals(NEUTRAL_TILE_COLOR, brandColor(pixels(0x00FFFFFF to 100)))
        assertEquals(NEUTRAL_TILE_COLOR, brandColor(IntArray(0)))
    }

    @Test
    fun `a few stray coloured pixels do not colour a neutral icon`() {
        assertEquals(NEUTRAL_TILE_COLOR, brandColor(pixels(white to 990, red to 10)))
    }

    @Test
    fun `the result is fully opaque`() {
        assertEquals(0xFF, brandColor(pixels(blue to 10)) ushr 24)
    }
}
