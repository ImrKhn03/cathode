package io.github.imrkhn03.cathode.stick.core

/** A point of the TV picture, each coordinate from 0 to 1. */
data class Cursor(val x: Float = 0.5f, val y: Float = 0.5f)

data class Stroke(val x1: Float, val y1: Float, val x2: Float, val y2: Float)

/**
 * [dx] and [dy] are fractions of the picture's width, so the same finger movement covers the same distance
 * on screen in both directions. [aspect] is width divided by height.
 */
fun Cursor.movedBy(dx: Float, dy: Float, aspect: Float): Cursor =
    Cursor((x + dx).coerceIn(0f, 1f), (y + dy * aspect).coerceIn(0f, 1f))

/**
 * The finger stroke that drags the content under the cursor by ([dx], [dy]). The stroke is shifted back
 * onto the picture when the cursor sits near an edge, so a scroll there still travels its full length.
 */
fun Cursor.scrollStroke(dx: Float, dy: Float, aspect: Float): Stroke {
    val spanX = dx.coerceIn(-MAX_SCROLL, MAX_SCROLL)
    val spanY = (dy * aspect).coerceIn(-MAX_SCROLL, MAX_SCROLL)
    val startX = startFor(x, spanX)
    val startY = startFor(y, spanY)
    return Stroke(startX, startY, startX + spanX, startY + spanY)
}

private fun startFor(at: Float, span: Float): Float {
    val low = EDGE + maxOf(0f, -span)
    val high = 1f - EDGE - maxOf(0f, span)
    return at.coerceIn(low, high)
}

private const val EDGE = 0.02f
private const val MAX_SCROLL = 0.9f
