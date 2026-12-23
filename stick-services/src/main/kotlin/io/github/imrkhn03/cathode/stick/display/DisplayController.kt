package io.github.imrkhn03.cathode.stick.display

import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.Display
import io.github.imrkhn03.cathode.stick.StickActivities
import io.github.imrkhn03.cathode.stick.core.DisplayFacts
import io.github.imrkhn03.cathode.stick.core.DisplayModeOption
import io.github.imrkhn03.cathode.stick.core.DisplayStrategy
import io.github.imrkhn03.cathode.stick.core.StrategyPreference
import io.github.imrkhn03.cathode.stick.core.chooseStrategy
import io.github.imrkhn03.cathode.stick.core.mirrorOverrideFor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class ExternalDisplay(
    val id: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val refreshRate: Float,
    val densityDpi: Int,
    val hdr: Boolean,
    val modes: List<DisplayModeOption>,
)

data class DisplayState(
    val external: ExternalDisplay? = null,
    val strategy: DisplayStrategy? = null,
    val dexActive: Boolean = false,
    val canLaunchOnExternal: Boolean = false,
    val mirrorProblem: String? = null,
)

class DisplayController(private val context: Context, private val activities: StickActivities) {
    private val manager = context.getSystemService(DisplayManager::class.java)
    private val activityManager = context.getSystemService(ActivityManager::class.java)
    private var preference = StrategyPreference.AUTO
    private var mirrorApplied = false
    private val state = MutableStateFlow(DisplayState())

    val displays: StateFlow<DisplayState> get() = state

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refresh()
        override fun onDisplayRemoved(displayId: Int) = refresh()
        override fun onDisplayChanged(displayId: Int) = refresh()
    }

    init {
        manager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        refresh()
    }

    fun setPreference(value: StrategyPreference) {
        preference = value
        refresh()
    }

    fun externalDisplayObject(): Display? =
        (manager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION) + manager.getDisplays(DEX_CATEGORY))
            .firstOrNull { it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF }

    fun targetDisplayId(): Int {
        val current = state.value
        return when (current.strategy) {
            DisplayStrategy.EXTENDED, DisplayStrategy.DEX -> current.external?.id ?: Display.DEFAULT_DISPLAY
            DisplayStrategy.MIRROR, null -> Display.DEFAULT_DISPLAY
        }
    }

    /** The pixel size touches on the TV picture are measured in. Zero when the display is gone. */
    fun targetSize(): Size {
        val display = manager.getDisplay(targetDisplayId()) ?: return Size(0, 0)
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        display.getRealMetrics(metrics)
        return Size(metrics.widthPixels, metrics.heightPixels)
    }

    fun targetDisplay(): Display? = manager.getDisplay(targetDisplayId())

    fun launchOnTv(intent: Intent): Boolean {
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(targetDisplayId())
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options.toBundle())
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    fun showLauncher(): Boolean = launchOnTv(Intent(context, activities.tv))

    /**
     * Key presses go to whichever display last had a screen opened on it. After a dialog on the phone's
     * panel closes that is the panel, whose guard takes no keys, so every press would wait there until
     * Android declares the app frozen. Opening a screen on the TV's display hands the keys back.
     */
    fun refocusTv(): Boolean =
        launchOnTv(Intent(context, TvFocusActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))

    /** In extended modes the phone's own panel shows a black guard so it stays dark and cool. */
    fun showPanelGuard() {
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
        val intent = Intent(context, PanelGuardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent, options.toBundle())
        } catch (_: SecurityException) {
        }
    }

    /** Makes the phone render at the monitor's resolution so the mirrored picture fills it. */
    fun applyMirrorOverride() {
        val external = state.value.external ?: return
        val target = mirrorOverrideFor(external.width, external.height)
        val problem = WindowManagerShim.forceSize(Display.DEFAULT_DISPLAY, target.width, target.height)
            ?: WindowManagerShim.forceDensity(Display.DEFAULT_DISPLAY, target.density)
        mirrorApplied = problem == null
        state.value = state.value.copy(mirrorProblem = problem)
    }

    fun clearMirrorOverride() {
        if (!mirrorApplied) return
        WindowManagerShim.clearSize(Display.DEFAULT_DISPLAY)
        WindowManagerShim.clearDensity(Display.DEFAULT_DISPLAY)
        mirrorApplied = false
    }

    private fun refresh() {
        val display = externalDisplayObject()
        if (display == null) {
            state.value = DisplayState()
            return
        }
        val dex = isDexActive()
        val canLaunch = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            activityManager.isActivityStartAllowedOnDisplay(context, display.displayId, Intent(context, activities.tv))
        state.value = DisplayState(
            external = describe(display),
            strategy = chooseStrategy(DisplayFacts(dexActive = dex, canLaunchOnExternal = canLaunch), preference),
            dexActive = dex,
            canLaunchOnExternal = canLaunch,
            mirrorProblem = state.value.mirrorProblem,
        )
    }

    private fun describe(display: Display): ExternalDisplay {
        val mode = display.mode
        val metrics = android.util.DisplayMetrics().also {
            @Suppress("DEPRECATION")
            display.getRealMetrics(it)
        }
        return ExternalDisplay(
            id = display.displayId,
            name = display.name,
            width = mode.physicalWidth,
            height = mode.physicalHeight,
            refreshRate = mode.refreshRate,
            densityDpi = metrics.densityDpi,
            hdr = display.isHdr,
            modes = display.supportedModes.map {
                DisplayModeOption(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate)
            },
        )
    }

    /** Samsung adds two fields to Configuration that say whether DeX is driving the display. */
    private fun isDexActive(): Boolean = try {
        val configuration = context.resources.configuration
        val type = configuration.javaClass
        type.getField("semDesktopModeEnabled").getInt(configuration) ==
            type.getField("SEM_DESKTOP_MODE_ENABLED").getInt(null)
    } catch (_: ReflectiveOperationException) {
        false
    }

    private companion object {
        const val DEX_CATEGORY = "com.samsung.android.hardware.display.category.DESKTOP"
    }
}
