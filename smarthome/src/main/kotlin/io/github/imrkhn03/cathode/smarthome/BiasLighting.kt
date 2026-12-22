package io.github.imrkhn03.cathode.smarthome

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

data class Rgb(val r: Int, val g: Int, val b: Int) {
    companion object {
        val BLACK = Rgb(0, 0, 0)

        fun ofArgb(argb: Int): Rgb = Rgb(argb shr 16 and 0xFF, argb shr 8 and 0xFF, argb and 0xFF)
    }
}

/** One picture, row by row from the top left. A small one is enough: 64 by 36 already gives smooth light. */
class Frame(val argb: IntArray, val width: Int, val height: Int) {
    init {
        require(width > 0 && height > 0 && argb.size == width * height) { "The frame does not match its size" }
    }
}

fun interface FrameSource {
    /** Null when the screen cannot be captured right now. */
    suspend fun frame(): Frame?
}

@Serializable
enum class Corner { TOP_LEFT, TOP_RIGHT, BOTTOM_RIGHT, BOTTOM_LEFT }

@Serializable
enum class Winding { CLOCKWISE, COUNTER_CLOCKWISE }

/**
 * How the strip runs around the back of the monitor, described as seen from the front. [start] is the
 * corner nearest the first LED and [direction] the way the strip leaves it. An edge with no LEDs is
 * skipped. [depth] is how far into the picture each LED looks, as a fraction of the picture.
 */
@Serializable
data class StripLayout(
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
    val left: Int = 0,
    val start: Corner = Corner.BOTTOM_LEFT,
    val direction: Winding = Winding.CLOCKWISE,
    val depth: Float = 0.1f,
) {
    val ledCount: Int get() = top + right + bottom + left
}

private data class Patch(val x0: Int, val y0: Int, val x1: Int, val y1: Int)

private fun span(slot: Int, slots: Int, length: Int): IntRange {
    val from = slot * length / slots
    return from until maxOf(from + 1, (slot + 1) * length / slots)
}

private fun StripLayout.patches(width: Int, height: Int): List<Patch> {
    val bandX = (depth * width).roundToInt().coerceIn(1, width)
    val bandY = (depth * height).roundToInt().coerceIn(1, height)
    val clockwise = listOf(
        Corner.TOP_LEFT to List(top) { span(it, top, width).let { x -> Patch(x.first, 0, x.last + 1, bandY) } },
        Corner.TOP_RIGHT to List(right) { span(it, right, height).let { y -> Patch(width - bandX, y.first, width, y.last + 1) } },
        Corner.BOTTOM_RIGHT to List(bottom) {
            span(it, bottom, width).let { x -> Patch(width - 1 - x.last, height - bandY, width - x.first, height) }
        },
        Corner.BOTTOM_LEFT to List(left) {
            span(it, left, height).let { y -> Patch(0, height - 1 - y.last, bandX, height - y.first) }
        },
    )
    val first = clockwise.indexOfFirst { it.first == start }
    val ring = (clockwise.drop(first) + clockwise.take(first)).flatMap { it.second }
    return if (direction == Winding.CLOCKWISE) ring else ring.reversed()
}

private fun Frame.average(patch: Patch): Rgb {
    var r = 0L
    var g = 0L
    var b = 0L
    for (y in patch.y0 until patch.y1) {
        val row = y * width
        for (x in patch.x0 until patch.x1) {
            val pixel = argb[row + x]
            r += pixel shr 16 and 0xFF
            g += pixel shr 8 and 0xFF
            b += pixel and 0xFF
        }
    }
    val count = (patch.x1 - patch.x0).toLong() * (patch.y1 - patch.y0)
    return Rgb(((r + count / 2) / count).toInt(), ((g + count / 2) / count).toInt(), ((b + count / 2) / count).toInt())
}

/** One colour per LED in strip order, each the average of the picture's edge next to that LED. */
fun sampleEdges(frame: Frame, layout: StripLayout): List<Rgb> =
    layout.patches(frame.width, frame.height).map { frame.average(it) }

private const val BLACK_LEVEL = 8

/** A screen grabber sees protected video as black, give or take compression noise. */
fun Frame.isBlack(level: Int = BLACK_LEVEL): Boolean =
    argb.all { (it shr 16 and 0xFF) <= level && (it shr 8 and 0xFF) <= level && (it and 0xFF) <= level }

/** The artwork's colours spread around the strip as one gradient that closes on itself. */
fun artworkGlow(palette: List<Rgb>, ledCount: Int): List<Rgb> {
    if (palette.isEmpty()) return List(ledCount) { Rgb.BLACK }
    return List(ledCount) { led ->
        val position = led.toFloat() * palette.size / ledCount
        val from = position.toInt() % palette.size
        val to = palette[(from + 1) % palette.size]
        val share = position - position.toInt()
        palette[from].let {
            Rgb(mix(it.r, to.r, share), mix(it.g, to.g, share), mix(it.b, to.b, share))
        }
    }
}

private fun mix(from: Int, to: Int, share: Float): Int = (from + (to - from) * share).roundToInt()

private const val CHANNELS = 3
private const val FULL = 255

/**
 * Turns frames into LED colours for one strip. [smoothing] is the share of the previous colours kept each
 * frame, from 0 for none up to just under 1. [maxBrightness] scales every LED so none exceeds it, out of
 * 255. After [blackFramesBeforeArtwork] black frames in a row the artwork's colours take over, so a fade
 * to black inside a film does not flash them.
 */
class BiasLighting(
    private val layout: StripLayout,
    private val smoothing: Float = 0.5f,
    private val maxBrightness: Int = FULL,
    private val blackFramesBeforeArtwork: Int = 10,
) {
    private var levels: FloatArray? = null
    private var blackFrames = 0

    fun render(frame: Frame?, artwork: List<Rgb>): List<Rgb> {
        val dark = frame == null || frame.isBlack()
        blackFrames = if (dark) minOf(blackFrames + 1, blackFramesBeforeArtwork) else 0
        val target = when {
            dark && artwork.isNotEmpty() && blackFrames >= blackFramesBeforeArtwork -> artworkGlow(artwork, layout.ledCount)
            frame != null -> sampleEdges(frame, layout)
            else -> List(layout.ledCount) { Rgb.BLACK }
        }
        val next = eased(target)
        levels = next
        return List(layout.ledCount) {
            Rgb(capped(next[it * CHANNELS]), capped(next[it * CHANNELS + 1]), capped(next[it * CHANNELS + 2]))
        }
    }

    private fun eased(target: List<Rgb>): FloatArray {
        val goal = FloatArray(target.size * CHANNELS)
        target.forEachIndexed { led, colour ->
            goal[led * CHANNELS] = colour.r.toFloat()
            goal[led * CHANNELS + 1] = colour.g.toFloat()
            goal[led * CHANNELS + 2] = colour.b.toFloat()
        }
        val previous = levels ?: return goal
        return FloatArray(goal.size) { previous[it] + (goal[it] - previous[it]) * (1f - smoothing) }
    }

    private fun capped(level: Float): Int = (level * maxBrightness / FULL).roundToInt().coerceIn(0, FULL)
}
