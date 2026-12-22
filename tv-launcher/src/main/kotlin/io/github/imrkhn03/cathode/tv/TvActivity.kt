package io.github.imrkhn03.cathode.tv

import io.github.imrkhn03.cathode.tv.settings.settingsDirectory
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.imrkhn03.cathode.stick.core.DisplayModeOption
import io.github.imrkhn03.cathode.stick.core.bestMode
import io.github.imrkhn03.cathode.stick.stick

class TvActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        useSharpestSmoothestMode()
        stick.features.settingsPages.pages = settingsDirectory()
        setContent { CathodeTv(stick) }
    }

    override fun onResume() {
        super.onResume()
        stick.launcher.inFront = true
    }

    override fun onPause() {
        stick.launcher.inFront = false
        super.onPause()
    }

    private fun useSharpestSmoothestMode() {
        val screen: Display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        } ?: return
        val best = bestMode(
            screen.supportedModes.map { DisplayModeOption(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) },
        ) ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.id }
    }
}
