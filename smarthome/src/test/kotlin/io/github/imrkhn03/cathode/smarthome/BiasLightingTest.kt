package io.github.imrkhn03.cathode.smarthome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val WHITE = 0xFFFFFFFF.toInt()
private const val BLACK = 0xFF000000.toInt()
private const val RED = 0xFFFF0000.toInt()

/**
 * Eight spots on a 6 by 6 picture, one beside each LED of a strip with two LEDs per edge, named clockwise
 * from the top-left corner as seen from the front.
 */
private val SPOTS = listOf(
    "top-left" to (1 to 0),
    "top-right" to (4 to 0),
    "right-upper" to (5 to 1),
    "right-lower" to (5 to 4),
    "bottom-right" to (4 to 5),
    "bottom-left" to (1 to 5),
    "left-lower" to (0 to 4),
    "left-upper" to (0 to 1),
)

class BiasLightingTest {
    private fun layout(start: Corner, direction: Winding) =
        StripLayout(top = 2, right = 2, bottom = 2, left = 2, start = start, direction = direction, depth = 1f / 6)

    private fun frame(width: Int, height: Int, lit: Map<Pair<Int, Int>, Int>): Frame =
        Frame(IntArray(width * height) { lit[it % width to it / width] ?: BLACK }, width, height)

    /** The spot each LED sees, found by lighting one spot at a time and noting which LED answers. */
    private fun ledOrder(layout: StripLayout): List<String> {
        val ledOfSpot = SPOTS.associate { (name, spot) ->
            val colours = sampleEdges(frame(6, 6, mapOf(spot to WHITE)), layout)
            name to colours.indices.single { colours[it] != Rgb.BLACK }
        }
        return ledOfSpot.entries.sortedBy { it.value }.map { it.key }
    }

    private val clockwiseFromTopLeft = SPOTS.map { it.first }

    private fun startingAt(spot: String, order: List<String>): List<String> =
        order.dropWhile { it != spot } + order.takeWhile { it != spot }

    @Test
    fun `clockwise from the top left the strip runs along the top first`() {
        assertEquals(clockwiseFromTopLeft, ledOrder(layout(Corner.TOP_LEFT, Winding.CLOCKWISE)))
    }

    @Test
    fun `clockwise from the top right the strip runs down the right edge first`() {
        assertEquals(startingAt("right-upper", clockwiseFromTopLeft), ledOrder(layout(Corner.TOP_RIGHT, Winding.CLOCKWISE)))
    }

    @Test
    fun `clockwise from the bottom right the strip runs along the bottom towards the left first`() {
        assertEquals(startingAt("bottom-right", clockwiseFromTopLeft), ledOrder(layout(Corner.BOTTOM_RIGHT, Winding.CLOCKWISE)))
    }

    @Test
    fun `clockwise from the bottom left the strip climbs the left edge first`() {
        assertEquals(startingAt("left-lower", clockwiseFromTopLeft), ledOrder(layout(Corner.BOTTOM_LEFT, Winding.CLOCKWISE)))
    }

    @Test
    fun `counter-clockwise from the top left the strip runs down the left edge first`() {
        assertEquals(
            startingAt("left-upper", clockwiseFromTopLeft.reversed()),
            ledOrder(layout(Corner.TOP_LEFT, Winding.COUNTER_CLOCKWISE)),
        )
    }

    @Test
    fun `counter-clockwise from the top right the strip runs along the top towards the left first`() {
        assertEquals(
            startingAt("top-right", clockwiseFromTopLeft.reversed()),
            ledOrder(layout(Corner.TOP_RIGHT, Winding.COUNTER_CLOCKWISE)),
        )
    }

    @Test
    fun `counter-clockwise from the bottom right the strip climbs the right edge first`() {
        assertEquals(
            startingAt("right-lower", clockwiseFromTopLeft.reversed()),
            ledOrder(layout(Corner.BOTTOM_RIGHT, Winding.COUNTER_CLOCKWISE)),
        )
    }

    @Test
    fun `counter-clockwise from the bottom left the strip runs along the bottom towards the right first`() {
        assertEquals(
            startingAt("bottom-left", clockwiseFromTopLeft.reversed()),
            ledOrder(layout(Corner.BOTTOM_LEFT, Winding.COUNTER_CLOCKWISE)),
        )
    }

    @Test
    fun `an edge without LEDs is skipped`() {
        val noBottom = StripLayout(top = 2, right = 1, bottom = 0, left = 1, start = Corner.BOTTOM_LEFT, depth = 1f / 6)
        val colours = sampleEdges(frame(6, 6, mapOf((4 to 0) to RED)), noBottom)
        assertEquals(4, colours.size)
        assertEquals(listOf(false, false, true, false), colours.map { it != Rgb.BLACK })
    }

    @Test
    fun `an LED shows the average colour of its stretch of the edge`() {
        val topOnly = StripLayout(top = 1, depth = 0.5f)
        val half = frame(4, 2, mapOf((0 to 0) to WHITE, (1 to 0) to WHITE))
        assertEquals(listOf(Rgb(128, 128, 128)), sampleEdges(half, topOnly))
    }

    @Test
    fun `sampling depth decides how far into the picture an LED looks`() {
        val inner = frame(10, 10, (0 until 10).associate { (it to 2) to WHITE })
        assertEquals(listOf(Rgb.BLACK), sampleEdges(inner, StripLayout(top = 1, depth = 0.2f)))
        assertEquals(listOf(Rgb(85, 85, 85)), sampleEdges(inner, StripLayout(top = 1, depth = 0.3f)))
    }

    @Test
    fun `more LEDs than pixels still gives every LED a colour`() {
        assertEquals(List(5) { Rgb(255, 0, 0) }, sampleEdges(solidFrame(2, 2, RED), StripLayout(top = 5)))
    }

    @Test
    fun `a frame must match its stated size`() {
        assertThrows(IllegalArgumentException::class.java) { Frame(IntArray(5), 2, 2) }
    }

    @Test
    fun `smoothing moves each frame part of the way to the new colour`() {
        val lighting = BiasLighting(StripLayout(top = 1), smoothing = 0.5f)
        assertEquals(listOf(Rgb.BLACK), lighting.render(solidFrame(4, 4, BLACK), emptyList()))
        assertEquals(listOf(Rgb(128, 128, 128)), lighting.render(solidFrame(4, 4, WHITE), emptyList()))
        assertEquals(listOf(Rgb(191, 191, 191)), lighting.render(solidFrame(4, 4, WHITE), emptyList()))
    }

    @Test
    fun `without smoothing the strip follows the picture at once`() {
        val lighting = BiasLighting(StripLayout(top = 1), smoothing = 0f)
        lighting.render(solidFrame(4, 4, BLACK), emptyList())
        assertEquals(listOf(Rgb(255, 0, 0)), lighting.render(solidFrame(4, 4, RED), emptyList()))
    }

    @Test
    fun `the brightness cap scales every LED down`() {
        val lighting = BiasLighting(StripLayout(top = 1), smoothing = 0f, maxBrightness = 51)
        assertEquals(listOf(Rgb(51, 51, 51)), lighting.render(solidFrame(4, 4, WHITE), emptyList()))
        assertEquals(listOf(Rgb(51, 0, 0)), lighting.render(solidFrame(4, 4, RED), emptyList()))
    }

    @Test
    fun `near-black noise still counts as a black frame`() {
        assertTrue(solidFrame(4, 4, 0xFF050505.toInt()).isBlack())
        assertFalse(frame(4, 4, mapOf((2 to 2) to RED)).isBlack())
    }

    @Test
    fun `a frame that stays black falls back to the artwork colours`() {
        val lighting = BiasLighting(StripLayout(top = 2), smoothing = 0f, blackFramesBeforeArtwork = 3)
        val artwork = listOf(Rgb(200, 40, 0))
        val black = solidFrame(4, 4, BLACK)
        assertEquals(List(2) { Rgb.BLACK }, lighting.render(black, artwork))
        assertEquals(List(2) { Rgb.BLACK }, lighting.render(black, artwork))
        assertEquals(List(2) { Rgb(200, 40, 0) }, lighting.render(black, artwork))
    }

    @Test
    fun `the picture takes over again as soon as it is not black`() {
        val lighting = BiasLighting(StripLayout(top = 1), smoothing = 0f, blackFramesBeforeArtwork = 1)
        val artwork = listOf(Rgb(200, 40, 0))
        assertEquals(listOf(Rgb(200, 40, 0)), lighting.render(solidFrame(4, 4, BLACK), artwork))
        assertEquals(listOf(Rgb(255, 255, 255)), lighting.render(solidFrame(4, 4, WHITE), artwork))
        assertEquals(listOf(Rgb(200, 40, 0)), lighting.render(solidFrame(4, 4, BLACK), artwork))
    }

    @Test
    fun `a black frame with no artwork leaves the strip dark`() {
        val lighting = BiasLighting(StripLayout(top = 1), smoothing = 0f, blackFramesBeforeArtwork = 1)
        assertEquals(listOf(Rgb.BLACK), lighting.render(solidFrame(4, 4, BLACK), emptyList()))
    }

    @Test
    fun `no frame at all is treated like a black one`() {
        val lighting = BiasLighting(StripLayout(top = 1), smoothing = 0f, blackFramesBeforeArtwork = 1)
        assertEquals(listOf(Rgb(0, 0, 255)), lighting.render(null, listOf(Rgb(0, 0, 255))))
    }

    @Test
    fun `artwork colours spread around the strip as a gradient that closes on itself`() {
        val red = Rgb(255, 0, 0)
        val blue = Rgb(0, 0, 255)
        assertEquals(listOf(red, Rgb(128, 0, 128), blue, Rgb(128, 0, 128)), artworkGlow(listOf(red, blue), 4))
        assertEquals(List(3) { red }, artworkGlow(listOf(red), 3))
        assertEquals(List(2) { Rgb.BLACK }, artworkGlow(emptyList(), 2))
    }

    @Test
    fun `an argb pixel loses its alpha`() {
        assertEquals(Rgb(0x12, 0x34, 0x56), Rgb.ofArgb(0x80123456.toInt()))
    }
}
