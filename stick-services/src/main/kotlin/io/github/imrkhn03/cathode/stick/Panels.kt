package io.github.imrkhn03.cathode.stick

import android.content.Context
import android.content.Intent
import io.github.imrkhn03.cathode.stick.display.DisplayController

enum class Panel { QUICK, SWITCHER }

/** The panels that open over whatever app is on the TV. */
class Panels(
    private val context: Context,
    private val displays: DisplayController,
    private val activities: StickActivities,
) {
    fun quickPanel(): Boolean = show(Panel.QUICK)

    fun switcher(): Boolean = show(Panel.SWITCHER)

    private fun show(panel: Panel): Boolean {
        val target = activities.panel ?: return false
        return displays.launchOnTv(Intent(context, target).putExtra(EXTRA_PANEL, panel.name))
    }

    companion object {
        const val EXTRA_PANEL = "panel"
    }
}
