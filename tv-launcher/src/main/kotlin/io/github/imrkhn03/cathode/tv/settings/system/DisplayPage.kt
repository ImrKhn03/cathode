package io.github.imrkhn03.cathode.tv.settings.system

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.DisplayStrategy
import io.github.imrkhn03.cathode.stick.core.PictureScale
import io.github.imrkhn03.cathode.stick.core.StrategyPreference
import io.github.imrkhn03.cathode.tv.settings.ActionRow
import io.github.imrkhn03.cathode.tv.settings.Fact
import io.github.imrkhn03.cathode.tv.settings.Heading
import io.github.imrkhn03.cathode.tv.settings.Notice
import io.github.imrkhn03.cathode.tv.settings.SliderRow
import io.github.imrkhn03.cathode.tv.settings.ToggleRow
import kotlinx.coroutines.launch

@Composable
internal fun DisplayPage(stick: StickRuntime) {
    val picture = stick.system.picture
    val state by stick.displays.displays.collectAsStateWithLifecycle()
    val prefs by stick.settings.prefs.collectAsStateWithLifecycle(null)
    val choices by picture.choices.collectAsStateWithLifecycle()
    val tintReady by picture.tintReady.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var panelChanges by remember { mutableIntStateOf(0) }
    val panelDark by polled(false, panelChanges) { picture.panelDark() }
    val monitor = state.external
    if (monitor == null) {
        Fact("Screen", "Nothing plugged in", tone = CathodeColors.Amber, note = "The picture is on the phone itself.")
    } else {
        Fact("Screen", monitor.name)
        Fact("Picture", "${monitor.width} × ${monitor.height} at ${"%.0f".format(monitor.refreshRate)} Hz" + if (monitor.hdr) ", HDR" else "")
        Fact(
            "How the picture gets there",
            when (state.strategy) {
                DisplayStrategy.EXTENDED -> "Second screen"
                DisplayStrategy.DEX -> "Samsung DeX, full screen"
                DisplayStrategy.MIRROR -> "Mirroring the phone"
                null -> "Not decided"
            },
            note = state.mirrorProblem.takeIf { state.strategy == DisplayStrategy.MIRROR },
            tone = if (state.strategy == DisplayStrategy.MIRROR && state.mirrorProblem != null) CathodeColors.Red else CathodeColors.Ivory,
        )
    }
    Problem(message)

    Heading("Picture route")
    val routes = listOf(
        StrategyPreference.AUTO to ("Automatic" to "Second screen when the phone allows it, mirroring when it does not"),
        StrategyPreference.EXTENDED to ("Second screen" to "The monitor at its own resolution, phone screen dark"),
        StrategyPreference.DEX to ("Samsung DeX" to "Start DeX on the phone first"),
        StrategyPreference.MIRROR to ("Mirror" to "Works with every app, keeps the phone screen on"),
    )
    for ((value, text) in routes) {
        ActionRow(text.first, detail = text.second, selected = prefs?.strategy == value) {
            scope.launch { stick.settings.setStrategy(value) }
        }
    }

    Heading("Size")
    val sizes = listOf(
        PictureScale.COUCH to ("Couch" to "Everything larger, to read from across the room"),
        PictureScale.DESK to ("Desk" to "Everything smaller so more fits, for sitting close"),
    )
    for ((scale, text) in sizes) {
        ActionRow(text.first, detail = text.second, selected = choices.scale == scale) {
            val size = stick.displays.targetSize()
            val shortSide = minOf(size.width, size.height)
            if (shortSide == 0) {
                message = "There is no screen to resize."
            } else {
                scope.launch { message = picture.setScale(scale, stick.displays.targetDisplayId(), shortSide) }
            }
        }
    }

    Heading("The phone's own screen")
    Fact(
        "While the TV is on",
        when (state.strategy) {
            DisplayStrategy.EXTENDED, DisplayStrategy.DEX -> "Covered in black so it stays dark and cool"
            DisplayStrategy.MIRROR -> "Stays on and shows the same picture"
            null -> "Shows the TV itself"
        },
    )
    ToggleRow("Hold it at its lowest brightness", panelDark, detail = "Off lets the phone pick its own brightness again") { dark ->
        message = picture.setPanelDark(dark)
        panelChanges++
    }

    Heading("Night light and dimming")
    if (!tintReady) Notice("These need Cathode remote control switched on under Accessibility on the phone.")
    SliderRow(
        title = "Night light",
        value = choices.nightLight,
        range = 0..100,
        valueText = if (choices.nightLight == 0) "Off" else "${choices.nightLight}%",
        step = TINT_STEP,
        detail = "Warms the picture for the evening. OK switches it on or off",
        onClick = { scope.launch { picture.setNightLight(if (choices.nightLight == 0) TINT_PRESET else 0) } },
    ) { scope.launch { picture.setNightLight(it) } }
    SliderRow(
        title = "Dimming",
        value = choices.dimming,
        range = 0..100,
        valueText = if (choices.dimming == 0) "Off" else "${choices.dimming}%",
        step = TINT_STEP,
        detail = "Darkens the picture beyond what the monitor allows. OK switches it on or off",
        onClick = { scope.launch { picture.setDimming(if (choices.dimming == 0) TINT_PRESET else 0) } },
    ) { scope.launch { picture.setDimming(it) } }
}

private const val TINT_STEP = 10
private const val TINT_PRESET = 50
