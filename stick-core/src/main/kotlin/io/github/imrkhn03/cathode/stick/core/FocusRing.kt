package io.github.imrkhn03.cathode.stick.core

/** Where the selected item of the app in front sits on the TV, in screen pixels. */
data class FocusBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/**
 * The ring to draw round a selected item at the given bounds, or null when a ring would be wrong: the item is
 * off the screen, too small to be a control, or so large that it is the page itself or a film playing full screen.
 */
fun ringFor(left: Int, top: Int, right: Int, bottom: Int, screenWidth: Int, screenHeight: Int): FocusBox? {
    if (screenWidth <= 0 || screenHeight <= 0) return null
    val shown = FocusBox(left.coerceAtLeast(0), top.coerceAtLeast(0), right.coerceAtMost(screenWidth), bottom.coerceAtMost(screenHeight))
    if (shown.width < MIN_SIDE_PX || shown.height < MIN_SIDE_PX) return null
    val share = shown.width.toLong() * shown.height / (screenWidth.toLong() * screenHeight).toDouble()
    return shown.takeIf { share <= MAX_SCREEN_SHARE }
}

private const val MIN_SIDE_PX = 8
private const val MAX_SCREEN_SHARE = 0.5
