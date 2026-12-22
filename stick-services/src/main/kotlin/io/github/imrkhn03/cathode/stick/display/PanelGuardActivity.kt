package io.github.imrkhn03.cathode.stick.display

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import io.github.imrkhn03.cathode.stick.core.DisplayStrategy
import io.github.imrkhn03.cathode.stick.stick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * A black, dim screen on the phone's own panel while the picture is on the monitor. It refuses input
 * focus so key presses from the remote keep going to the monitor.
 */
class PanelGuardActivity : Activity() {
    private val scope = CoroutineScope(Dispatchers.Main.immediate)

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

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val MINIMUM_BRIGHTNESS = 0.01f
    }
}
