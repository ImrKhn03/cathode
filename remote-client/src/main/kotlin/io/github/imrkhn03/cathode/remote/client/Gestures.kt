package io.github.imrkhn03.cathode.remote.client

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.RemoteKey
import kotlin.math.abs

enum class TouchKind { TAP, LONG_PRESS, DRAG }

/** What a finished one-finger touch was: travel past [slopPx] makes it a drag however long it was held. */
fun touchKind(travelPx: Float, heldMs: Long, slopPx: Float, longPressMs: Long): TouchKind = when {
    travelPx > slopPx -> TouchKind.DRAG
    heldMs >= longPressMs -> TouchKind.LONG_PRESS
    else -> TouchKind.TAP
}

/**
 * Turns a drag on the swipe pad into arrow keys: one key each time the finger covers [stepPx] along
 * the axis it is mostly moving on, so a long swipe moves the TV's focus several places.
 */
class SwipeStepper(private val stepPx: Float) {
    private var x = 0f
    private var y = 0f

    init {
        require(stepPx > 0f) { "A step needs a length" }
    }

    fun reset() {
        x = 0f
        y = 0f
    }

    fun drag(dx: Float, dy: Float): List<RemoteKey> {
        x += dx
        y += dy
        val keys = mutableListOf<RemoteKey>()
        while (true) {
            if (abs(x) >= stepPx && abs(x) >= abs(y)) {
                keys += if (x > 0) RemoteKey.DPAD_RIGHT else RemoteKey.DPAD_LEFT
                x -= if (x > 0) stepPx else -stepPx
                y = 0f
            } else if (abs(y) >= stepPx) {
                keys += if (y > 0) RemoteKey.DPAD_DOWN else RemoteKey.DPAD_UP
                y -= if (y > 0) stepPx else -stepPx
                x = 0f
            } else {
                return keys
            }
        }
    }
}

/** The arrow that repeats while a swiping finger rests within [edgePx] of a border of the pad, if any. */
fun edgeKey(x: Float, y: Float, width: Float, height: Float, edgePx: Float): RemoteKey? {
    val nearest = listOf(
        x to RemoteKey.DPAD_LEFT,
        width - x to RemoteKey.DPAD_RIGHT,
        y to RemoteKey.DPAD_UP,
        height - y to RemoteKey.DPAD_DOWN,
    ).minBy { it.first }
    return nearest.second.takeIf { nearest.first <= edgePx }
}

/**
 * A distance on the touchpad as a fraction of the TV picture's width. Both axes divide by the pad's
 * width, so one swipe across the pad carries the cursor across the TV and diagonals keep their angle.
 */
fun pointerFraction(deltaPx: Float, padWidthPx: Float, sensitivity: Float = 1f): Float =
    if (padWidthPx <= 0f) 0f else deltaPx / padWidthPx * sensitivity

/** Adds up cursor movement and lets it out at most once every [minIntervalMs], about sixty times a second. */
class PointerCoalescer(private val minIntervalMs: Long = 16) {
    private var dx = 0f
    private var dy = 0f
    private var lastSentMs: Long? = null

    fun add(dx: Float, dy: Float) {
        this.dx += dx
        this.dy += dy
    }

    fun take(nowMs: Long): Command.Pointer? {
        val last = lastSentMs
        if (last != null && nowMs - last < minIntervalMs) return null
        return flush()?.also { lastSentMs = nowMs }
    }

    /** Whatever is still waiting, for when the finger lifts. */
    fun flush(): Command.Pointer? {
        if (dx == 0f && dy == 0f) return null
        return Command.Pointer(dx, dy).also {
            dx = 0f
            dy = 0f
        }
    }
}

/** Where the TV picture sits inside the view that shows it, letterboxed to keep its shape. */
data class PictureFrame(val left: Float, val top: Float, val width: Float, val height: Float) {
    fun contains(x: Float, y: Float): Boolean = x >= left && x <= left + width && y >= top && y <= top + height

    fun fractionX(x: Float): Float = ((x - left) / width).coerceIn(0f, 1f)

    fun fractionY(y: Float): Float = ((y - top) / height).coerceIn(0f, 1f)
}

fun fitPicture(viewWidth: Float, viewHeight: Float, pictureWidth: Int, pictureHeight: Int): PictureFrame? {
    if (viewWidth <= 0f || viewHeight <= 0f || pictureWidth <= 0 || pictureHeight <= 0) return null
    val scale = minOf(viewWidth / pictureWidth, viewHeight / pictureHeight)
    val width = pictureWidth * scale
    val height = pictureHeight * scale
    return PictureFrame((viewWidth - width) / 2f, (viewHeight - height) / 2f, width, height)
}

/**
 * The touch to replay on the TV for a touch on its mirrored picture. A touch that starts outside the
 * picture is nothing. A drag that ends outside it stops at the picture's edge.
 */
fun mirrorCommand(
    frame: PictureFrame,
    downX: Float,
    downY: Float,
    upX: Float,
    upY: Float,
    kind: TouchKind,
    heldMs: Long,
): Command? {
    if (!frame.contains(downX, downY)) return null
    val x = frame.fractionX(downX)
    val y = frame.fractionY(downY)
    return when (kind) {
        TouchKind.TAP -> Command.TapAt(x, y)
        TouchKind.LONG_PRESS -> Command.TapAt(x, y, long = true)
        TouchKind.DRAG -> Command.SwipeAt(
            x,
            y,
            frame.fractionX(upX),
            frame.fractionY(upY),
            heldMs.coerceIn(MIN_SWIPE_MS, MAX_SWIPE_MS).toInt(),
        )
    }
}

private const val MIN_SWIPE_MS = 30L
private const val MAX_SWIPE_MS = 3000L
