package io.github.imrkhn03.cathode.stick.input

import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import io.github.imrkhn03.cathode.stick.core.FocusBox
import io.github.imrkhn03.cathode.stick.core.ringFor
import io.github.imrkhn03.cathode.stick.display.DisplayController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Follows the selected item in whatever app is in front, so the TV can draw a ring round it. Phone apps are
 * made for touch and mostly show nothing when the arrows move through them. The screen is read often for a
 * moment after a key press, to keep up with scrolling, and only now and then while it merely changes.
 */
class FocusTracker(private val displays: DisplayController, private val ownPackage: String) {
    private val box = MutableStateFlow<FocusBox?>(null)
    private val wakes = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var quickUntil = 0L

    @Volatile
    private var watchUntil = 0L

    /** Null while Cathode's own screens are in front, which draw their own focus, and when nothing is selected. */
    val shown: StateFlow<FocusBox?> get() = box

    /** A key was pressed, so the selection is about to move. */
    fun keyPressed() {
        val now = SystemClock.uptimeMillis()
        quickUntil = now + AFTER_KEY_MS
        watchUntil = maxOf(watchUntil, quickUntil)
        wakes.trySend(Unit)
    }

    suspend fun run() = coroutineScope {
        launch {
            CathodeAccessibilityService.screenChanges.collect {
                watchUntil = maxOf(watchUntil, SystemClock.uptimeMillis() + AFTER_CHANGE_MS)
                wakes.trySend(Unit)
            }
        }
        for (wake in wakes) {
            do {
                box.value = withContext(Dispatchers.Main) { read() }
                delay(if (SystemClock.uptimeMillis() < quickUntil) QUICK_MS else SLOW_MS)
            } while (SystemClock.uptimeMillis() < watchUntil)
            box.value = withContext(Dispatchers.Main) { read() }
        }
    }

    private fun read(): FocusBox? {
        val service = CathodeAccessibilityService.instance ?: return null
        val selected = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return null
        if (selected.packageName == ownPackage) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && selected.window?.displayId != displays.targetDisplayId()) return null
        val bounds = Rect().also(selected::getBoundsInScreen)
        val screen = displays.targetSize()
        return ringFor(bounds.left, bounds.top, bounds.right, bounds.bottom, screen.width, screen.height)
    }

    private companion object {
        const val AFTER_KEY_MS = 1_500L
        const val AFTER_CHANGE_MS = 350L
        const val QUICK_MS = 50L
        const val SLOW_MS = 300L
    }
}
