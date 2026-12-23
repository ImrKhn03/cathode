package io.github.imrkhn03.cathode.stick.display

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import io.github.imrkhn03.cathode.stick.core.DisplayStrategy
import io.github.imrkhn03.cathode.stick.input.MouseRelay
import io.github.imrkhn03.cathode.stick.stick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A black, dim screen on the phone's own panel while the picture is on the monitor. It refuses input
 * focus so key presses from the remote keep going to the monitor. Android still opens some of its own
 * dialogs here, a Bluetooth pairing request for one: being covered by one asks the shell to carry it to
 * the TV, and being uncovered again hands the keys back to the TV. A paired mouse points at this panel
 * too, so what it does here is passed on to the TV's cursor.
 */
class PanelGuardActivity : Activity() {
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var carrying: Job? = null
    private var shownBefore = false
    private val mouse by lazy { MouseRelay(stick, scope) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        )
        window.attributes = window.attributes.apply { screenBrightness = MINIMUM_BRIGHTNESS }
        setContentView(View(this).apply { setBackgroundColor(Color.BLACK) })
        scope.launch {
            stick.displays.displays.collect {
                val extended = it.strategy == DisplayStrategy.EXTENDED || it.strategy == DisplayStrategy.DEX
                if (!extended) finish()
            }
        }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        mouse.relay(event, window.decorView) || super.dispatchGenericMotionEvent(event)

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        mouse.relay(event, window.decorView) || super.dispatchTouchEvent(event)

    override fun onPause() {
        super.onPause()
        if (isFinishing) return
        carrying?.cancel()
        carrying = scope.launch {
            repeat(CARRY_TRIES) {
                if (stick.shell.carryToTv() > 0) return@launch
                delay(CARRY_WAIT_MS)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        carrying?.cancel()
        if (shownBefore) stick.displays.refocusTv()
        shownBefore = true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val MINIMUM_BRIGHTNESS = 0.01f
        const val CARRY_TRIES = 4
        const val CARRY_WAIT_MS = 300L
    }
}
