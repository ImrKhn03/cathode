package io.github.imrkhn03.cathode.stick.core

import kotlin.math.hypot
import kotlinx.serialization.Serializable

/**
 * A mouse paired with the phone gets its pointer on the phone's own panel, which is dark while the picture
 * is on the monitor. This is how far the TV's cursor moves, as a fraction of the picture's width, for each
 * pixel that pointer moves. One figure serves both directions so the mouse feels the same across and down,
 * and it is the smallest that still lets a sweep of the whole panel cover the whole picture.
 */
fun mouseScale(panelWidth: Int, panelHeight: Int, aspect: Float): Float =
    maxOf(1f / panelWidth, 1f / (panelHeight * aspect))

enum class MousePress { CLICK, LONG_PRESS, DRAG }

/** What a button press amounts to once released, from how long it was held and where the cursor went. */
fun mousePress(heldMs: Long, from: Cursor, to: Cursor, aspect: Float): MousePress = when {
    hypot(to.x - from.x, (to.y - from.y) / aspect) > DRAG_SLOP -> MousePress.DRAG
    heldMs >= LONG_PRESS_MS -> MousePress.LONG_PRESS
    else -> MousePress.CLICK
}

private const val DRAG_SLOP = 0.012f
private const val LONG_PRESS_MS = 500L

@Serializable
enum class MouseAct { HOVER, PRESS, DRAG, RELEASE, SCROLL }

/** One Android motion event: its action, the buttons held during it, and the button it reports as changed. */
data class MouseMotion(val action: Int, val buttons: Int, val actionButton: Int = 0)

/**
 * The events a real mouse produces for [act], in order. A press and a release each come as a pair: web
 * pages take the click from the button event and ignore the plain down and up, while native screens do the
 * reverse.
 */
fun mouseMotions(act: MouseAct): List<MouseMotion> = when (act) {
    MouseAct.HOVER -> listOf(MouseMotion(ACTION_HOVER_MOVE, buttons = 0))
    MouseAct.PRESS -> listOf(
        MouseMotion(ACTION_DOWN, buttons = BUTTON_PRIMARY),
        MouseMotion(ACTION_BUTTON_PRESS, buttons = BUTTON_PRIMARY, actionButton = BUTTON_PRIMARY),
    )
    MouseAct.DRAG -> listOf(MouseMotion(ACTION_MOVE, buttons = BUTTON_PRIMARY))
    MouseAct.RELEASE -> listOf(
        MouseMotion(ACTION_BUTTON_RELEASE, buttons = 0, actionButton = BUTTON_PRIMARY),
        MouseMotion(ACTION_UP, buttons = 0),
    )
    MouseAct.SCROLL -> listOf(MouseMotion(ACTION_SCROLL, buttons = 0))
}

/**
 * A mouse reports faster than the shell may answer. Of moves that queued up one after another only the
 * last still matters; presses, releases and wheel notches are all kept, in order.
 */
fun latestMoves(queued: List<ShellRequest.Mouse>): List<ShellRequest.Mouse> =
    queued.filterIndexed { index, request ->
        val next = queued.getOrNull(index + 1)
        !(request.act.isMove && next?.act == request.act)
    }

private val MouseAct.isMove get() = this == MouseAct.HOVER || this == MouseAct.DRAG

private const val ACTION_DOWN = 0
private const val ACTION_UP = 1
private const val ACTION_MOVE = 2
private const val ACTION_HOVER_MOVE = 7
private const val ACTION_SCROLL = 8
private const val ACTION_BUTTON_PRESS = 11
private const val ACTION_BUTTON_RELEASE = 12
private const val BUTTON_PRIMARY = 1
