package io.github.imrkhn03.cathode.stick.input

import io.github.imrkhn03.cathode.stick.core.Cursor
import io.github.imrkhn03.cathode.stick.core.movedBy
import io.github.imrkhn03.cathode.stick.core.scrollStroke
import io.github.imrkhn03.cathode.stick.display.DisplayController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The on-screen cursor and the touches made with it or sent straight from mirror touch. Main thread only. */
class PointerController(private val displays: DisplayController, private val scope: CoroutineScope) {
    private val shown = MutableStateFlow<Cursor?>(null)
    private val byMouse = MutableStateFlow(false)
    private var position = Cursor()
    private var hiding: Job? = null

    /** Null while the cursor is hidden. */
    val cursor: StateFlow<Cursor?> get() = shown

    /**
     * True while a mouse drives the cursor. A mouse reports its place a hundred times a second, so the
     * cursor is drawn exactly there, where the touchpad's and the camera's sparser moves are eased.
     */
    val followsMouse: StateFlow<Boolean> get() = byMouse

    fun move(dx: Float, dy: Float, fromMouse: Boolean = false): Boolean {
        val aspect = aspect() ?: return false
        position = position.movedBy(dx, dy, aspect)
        byMouse.value = fromMouse
        reveal()
        return true
    }

    /** The cursor's place in the TV display's pixels, as an event sent to that display needs it. */
    fun pixels(): Pair<Float, Float>? {
        val size = displays.targetSize()
        if (size.width == 0 || size.height == 0) return null
        return position.x * (size.width - 1) to position.y * (size.height - 1)
    }

    fun click(long: Boolean): Boolean {
        reveal()
        return tapAt(position.x, position.y, long)
    }

    fun scroll(dx: Float, dy: Float): Boolean {
        val aspect = aspect() ?: return false
        reveal()
        val stroke = position.scrollStroke(dx, dy, aspect)
        return swipeAt(stroke.x1, stroke.y1, stroke.x2, stroke.y2, SCROLL_MS)
    }

    /** Where the cursor is, shown or not. */
    val at: Cursor get() = position

    /** A wheel notch: the content under the cursor moves by ([dx], [dy]) and stays there. */
    fun wheel(dx: Float, dy: Float): Boolean {
        val aspect = aspect() ?: return false
        reveal()
        val stroke = position.scrollStroke(dx, dy, aspect)
        return dragAt(stroke.x1, stroke.y1, stroke.x2, stroke.y2, SCROLL_MS.toLong())
    }

    /** A press that began at [from] and was let go where the cursor is now. */
    fun dragFrom(from: Cursor, durationMs: Long): Boolean {
        reveal()
        return dragAt(from.x, from.y, position.x, position.y, durationMs)
    }

    private fun dragAt(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val service = CathodeAccessibilityService.instance ?: return false
        val size = displays.targetSize()
        if (size.width == 0) return false
        val w = size.width - 1
        val h = size.height - 1
        return service.drag(displays.targetDisplayId(), x1 * w, y1 * h, x2 * w, y2 * h, durationMs)
    }

    fun tapAt(x: Float, y: Float, long: Boolean): Boolean {
        val service = CathodeAccessibilityService.instance ?: return false
        val size = displays.targetSize()
        if (size.width == 0) return false
        return service.tap(displays.targetDisplayId(), x * (size.width - 1), y * (size.height - 1), long)
    }

    fun swipeAt(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Int): Boolean {
        val service = CathodeAccessibilityService.instance ?: return false
        val size = displays.targetSize()
        if (size.width == 0) return false
        val w = size.width - 1
        val h = size.height - 1
        return service.stroke(displays.targetDisplayId(), x1 * w, y1 * h, x2 * w, y2 * h, durationMs.toLong())
    }

    private fun aspect(): Float? {
        val size = displays.targetSize()
        return if (size.width == 0 || size.height == 0) null else size.width.toFloat() / size.height
    }

    private fun reveal() {
        shown.value = position
        hiding?.cancel()
        hiding = scope.launch {
            delay(HIDE_AFTER_MS)
            shown.value = null
        }
    }

    private companion object {
        const val HIDE_AFTER_MS = 5_000L
        const val SCROLL_MS = 180
    }
}
