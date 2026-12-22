package io.github.imrkhn03.cathode.tv.overlay

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.view.Display
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.overlay.TvOverlays
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The one window Cathode keeps above every app on the TV: cursor, volume, toasts, the voice card and the
 * pairing code. It takes no focus and no touches, and gives its surface back whenever it has nothing to show.
 * Main thread only.
 */
class TvOverlayWindow(private val stick: StickRuntime) : TvOverlays {
    private var attached: Attached? = null

    override fun attach(service: AccessibilityService, display: Display) {
        detach()
        val context = service.createDisplayContext(display)
        val manager = context.getSystemService(WindowManager::class.java)
        val owner = WindowOwner()
        val view = ComposeView(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            visibility = View.GONE
            setContent { OverlayContent(stick) }
        }
        try {
            manager.addView(view, layout())
        } catch (_: WindowManager.BadTokenException) {
            return
        } catch (_: WindowManager.InvalidDisplayException) {
            return
        }
        owner.resume()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope.launch { showOnlyWhenBusy(view) }
        scope.launch { showVoice(stick.features.voice) }
        scope.launch { showAdminCode(stick.features.web) }
        scope.launch { showWakeListening(stick.features.voice) }
        attached = Attached(manager, view, owner, scope)
    }

    override fun detach() {
        val window = attached ?: return
        attached = null
        window.scope.cancel()
        window.owner.destroy()
        try {
            window.manager.removeViewImmediate(window.view)
        } catch (_: IllegalArgumentException) {
        }
    }

    private suspend fun showOnlyWhenBusy(view: View) {
        val features = stick.features
        val shown = listOf(
            stick.pointer.cursor.map { it != null },
            stick.focus.shown.map { it != null },
            stick.osd.volume.map { it != null },
            stick.pairing.request.map { it != null },
            features.toasts.current.map { it != null },
            OverlayCards.card.map { it != null },
            features.captions.lines.map { it.isNotEmpty() },
            features.karaoke.shown.map { it != null },
            features.home.doorbell.map { it?.snapshotUrl != null },
            sensorsInUse(stick).map { it.shown },
        )
        combine(shown) { layers -> layers.any { it } }.distinctUntilChanged().collectLatest { busy ->
            if (!busy) delay(LEAVING_MS)
            view.visibility = if (busy) View.VISIBLE else View.GONE
        }
    }

    private fun layout() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { title = "Cathode overlay" }

    private class Attached(val manager: WindowManager, val view: View, val owner: WindowOwner, val scope: CoroutineScope)

    private companion object {
        const val LEAVING_MS = 900L
    }
}

/** Stands in for the activity a ComposeView normally finds above it. */
private class WindowOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    override val viewModelStore = ViewModelStore()

    init {
        saved.performRestore(null)
    }

    fun resume() {
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}
