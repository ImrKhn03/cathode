package io.github.imrkhn03.cathode.stick.system

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.View
import android.view.WindowManager
import io.github.imrkhn03.cathode.stick.core.PictureScale
import io.github.imrkhn03.cathode.stick.core.densityForScale
import io.github.imrkhn03.cathode.stick.core.pictureTintArgb
import io.github.imrkhn03.cathode.stick.display.WindowManagerShim
import io.github.imrkhn03.cathode.stick.input.CathodeAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PictureChoices(val scale: PictureScale? = null, val nightLight: Int = 0, val dimming: Int = 0)

class PictureControl internal constructor(
    private val context: Context,
    private val owner: OwnerPolicy,
    private val settings: SettingsAccess,
    private val store: SystemStore,
    scope: CoroutineScope,
) {
    private val tint = PictureTint(context)

    val choices: StateFlow<PictureChoices> = store.data.map { stored ->
        PictureChoices(
            scale = PictureScale.entries.firstOrNull { it.name == stored[SystemStore.PICTURE_SCALE] },
            nightLight = stored[SystemStore.NIGHT_LIGHT] ?: 0,
            dimming = stored[SystemStore.DIMMING] ?: 0,
        )
    }.stateIn(scope, SharingStarted.Eagerly, PictureChoices())

    /** Night light and dimming are drawn by the accessibility service, so they wait for it to be switched on. */
    val tintReady: StateFlow<Boolean> get() = CathodeAccessibilityService.connected

    init {
        scope.launch {
            combine(choices, CathodeAccessibilityService.connected) { chosen, connected ->
                if (connected) pictureTintArgb(chosen.nightLight, chosen.dimming) else 0
            }.collect { colour -> withContext(Dispatchers.Main) { tint.show(colour) } }
        }
    }

    suspend fun setScale(scale: PictureScale, displayId: Int, shortSidePx: Int): String? {
        val problem = withContext(Dispatchers.Main) {
            WindowManagerShim.forceDensity(displayId, densityForScale(shortSidePx, scale))
        }
        if (problem == null) store.put(SystemStore.PICTURE_SCALE, scale.name)
        return problem
    }

    suspend fun setNightLight(percent: Int) = store.put(SystemStore.NIGHT_LIGHT, percent.coerceIn(0, 100))

    suspend fun setDimming(percent: Int) = store.put(SystemStore.DIMMING, percent.coerceIn(0, 100))

    fun panelDark(): Boolean =
        settings.system(Settings.System.SCREEN_BRIGHTNESS_MODE) == MANUAL &&
            (settings.system(Settings.System.SCREEN_BRIGHTNESS)?.toIntOrNull() ?: FULL_BRIGHTNESS) <= LOWEST_BRIGHTNESS

    fun setPanelDark(dark: Boolean): String? {
        val wanted = if (dark) {
            listOf(Settings.System.SCREEN_BRIGHTNESS_MODE to MANUAL, Settings.System.SCREEN_BRIGHTNESS to LOWEST_BRIGHTNESS.toString())
        } else {
            listOf(Settings.System.SCREEN_BRIGHTNESS_MODE to AUTOMATIC)
        }
        if (owner.isOwner && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return owner.attempt { admin -> for ((name, value) in wanted) setSystemSetting(admin, name, value) }
        }
        return if (wanted.all { (name, value) -> settings.putSystem(name, value) }) null else NOT_OWNER
    }

    private companion object {
        const val MANUAL = "0"
        const val AUTOMATIC = "1"
        const val LOWEST_BRIGHTNESS = 1
        const val FULL_BRIGHTNESS = 255
    }
}

/** One see-through window per screen, above every app. Main thread only. */
private class PictureTint(context: Context) : DisplayManager.DisplayListener {
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val windows = HashMap<Int, Pair<WindowManager, View>>()
    private var colour = 0

    init {
        displays.registerDisplayListener(this, Handler(Looper.getMainLooper()))
    }

    fun show(argb: Int) {
        colour = argb
        sync()
    }

    override fun onDisplayAdded(displayId: Int) = sync()

    override fun onDisplayRemoved(displayId: Int) = sync()

    override fun onDisplayChanged(displayId: Int) = Unit

    private fun sync() {
        val service = CathodeAccessibilityService.instance
        if (service == null) {
            windows.clear()
            return
        }
        val wanted = if (colour == 0) emptyList() else tintable(displays.displays.toList())
        for (id in windows.keys - wanted.map { it.displayId }.toSet()) {
            windows.remove(id)?.let { (manager, view) -> remove(manager, view) }
        }
        for (display in wanted) {
            val window = windows[display.displayId] ?: attach(service, display)?.also { windows[display.displayId] = it }
            window?.second?.setBackgroundColor(colour)
        }
    }

    private fun tintable(all: List<Display>): List<Display> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) all else all.filter { it.displayId == Display.DEFAULT_DISPLAY }

    private fun attach(service: AccessibilityService, display: Display): Pair<WindowManager, View>? {
        val manager = service.createDisplayContext(display).getSystemService(WindowManager::class.java)
        val view = View(service)
        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        return try {
            manager.addView(view, layout)
            manager to view
        } catch (_: WindowManager.BadTokenException) {
            null
        } catch (_: WindowManager.InvalidDisplayException) {
            null
        }
    }

    private fun remove(manager: WindowManager, view: View) {
        try {
            manager.removeView(view)
        } catch (_: IllegalArgumentException) {
        }
    }
}
