package io.github.imrkhn03.cathode.tv.panel

import android.content.Intent
import android.os.Build
import android.view.WindowManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import io.github.imrkhn03.cathode.stick.Panel
import io.github.imrkhn03.cathode.stick.Panels
import io.github.imrkhn03.cathode.stick.stick
import kotlinx.coroutines.delay

/** Opens over whatever app is on the TV, so the quick panel and the app switcher never take the picture away. */
class PanelActivity : ComponentActivity() {
    private var panel by mutableStateOf<Panel?>(null)
    private var leaving by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        panel = panelOf(intent)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply { blurBehindRadius = BLUR_RADIUS }
        }
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        val stick = stick
        setContent {
            BackHandler { close() }
            val shown = !leaving
            LaunchedEffect(leaving) {
                if (leaving) {
                    delay(LEAVE_MS)
                    finish()
                    @Suppress("DEPRECATION")
                    overridePendingTransition(0, 0)
                }
            }
            Box(Modifier.fillMaxSize()) {
                AnimatedVisibility(shown, enter = fadeIn(tween(220)), exit = fadeOut(tween(LEAVE_MS.toInt()))) {
                    Scrim(panel)
                }
                when (panel) {
                    Panel.QUICK -> AnimatedVisibility(
                        shown,
                        modifier = Modifier.align(Alignment.CenterEnd),
                        enter = slideInHorizontally(tween(320)) { it } + fadeIn(tween(200)),
                        exit = slideOutHorizontally(tween(LEAVE_MS.toInt())) { it } + fadeOut(tween(LEAVE_MS.toInt())),
                    ) { QuickPanel(stick, onClose = ::close) }
                    Panel.SWITCHER -> AnimatedVisibility(
                        shown,
                        modifier = Modifier.align(Alignment.Center),
                        enter = slideInVertically(tween(320)) { it / 3 } + fadeIn(tween(220)),
                        exit = slideOutVertically(tween(LEAVE_MS.toInt())) { it / 3 } + fadeOut(tween(LEAVE_MS.toInt())),
                    ) { Switcher(stick, onClose = ::close) }
                    null -> Unit
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        leaving = false
        panel = panelOf(intent)
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing) finish()
    }

    private fun close() {
        leaving = true
    }

    private fun panelOf(intent: Intent?): Panel? =
        intent?.getStringExtra(Panels.EXTRA_PANEL)?.let { name -> Panel.entries.firstOrNull { it.name == name } }

    private companion object {
        const val LEAVE_MS = 220L
        const val BLUR_RADIUS = 48
    }
}
