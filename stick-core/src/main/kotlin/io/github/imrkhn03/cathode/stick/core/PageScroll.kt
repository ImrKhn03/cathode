package io.github.imrkhn03.cathode.stick.core

/** A list on screen and the ways it says it can still be scrolled. [sideways] marks one that turns left and right. */
data class Scrollable(
    val area: Long,
    val down: Boolean = false,
    val up: Boolean = false,
    val forward: Boolean = false,
    val backward: Boolean = false,
    val sideways: Boolean = false,
)

/**
 * Which list an up or down arrow should scroll when the arrow found nothing further to select. Phone apps
 * scroll under a finger and often leave the rest of a page out of the arrows' reach. A list that names the
 * direction is taken first, the biggest of them being the page; a carousel is never turned.
 */
fun pageScroll(down: Boolean, lists: List<Scrollable>): Int? {
    val named = lists.withIndex().filter { if (down) it.value.down else it.value.up }.maxByOrNull { it.value.area }
    if (named != null) return named.index
    return lists.withIndex()
        .filter { !it.value.sideways && if (down) it.value.forward else it.value.backward }
        .maxByOrNull { it.value.area }
        ?.index
}

/**
 * Where a finger goes down and where it lifts to move a list one press's worth. The list's own scroll
 * action moves a whole screen at a time, which skips rows, so the page is dragged about a row instead.
 */
fun pageDrag(down: Boolean, top: Int, bottom: Int): Pair<Float, Float> {
    val middle = (top + bottom) / 2f
    val half = (bottom - top) * STEP / 2
    return if (down) middle + half to middle - half else middle - half to middle + half
}

private const val STEP = 0.3f
