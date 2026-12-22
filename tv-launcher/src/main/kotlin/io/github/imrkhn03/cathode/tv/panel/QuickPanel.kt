package io.github.imrkhn03.cathode.tv.panel

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.TvIcon
import io.github.imrkhn03.cathode.design.focusWhenReady
import io.github.imrkhn03.cathode.design.glass
import io.github.imrkhn03.cathode.stick.Panel
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.PictureScale
import io.github.imrkhn03.cathode.stick.core.SLEEP_PRESETS_MINUTES
import io.github.imrkhn03.cathode.stick.core.sleepPresetAfter
import io.github.imrkhn03.cathode.stick.core.sleepRemainingMs
import io.github.imrkhn03.cathode.stick.core.sleepTimerWords
import io.github.imrkhn03.cathode.stick.system.BluetoothState
import io.github.imrkhn03.cathode.stick.system.SoundState
import io.github.imrkhn03.cathode.tv.settings.ActionRow
import io.github.imrkhn03.cathode.tv.settings.ChoiceRow
import io.github.imrkhn03.cathode.tv.settings.Heading
import io.github.imrkhn03.cathode.tv.settings.Notice
import io.github.imrkhn03.cathode.tv.settings.SliderRow
import io.github.imrkhn03.cathode.tv.settings.ToggleRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
internal fun Scrim(panel: Panel?) {
    val brush = when (panel) {
        Panel.QUICK -> Brush.horizontalGradient(0.3f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.72f))
        else -> Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.86f), 1f to Color.Black.copy(alpha = 0.96f))
    }
    Box(Modifier.fillMaxSize().background(brush))
}

/** Long-press Home: the settings people reach for while something is playing, without leaving it. */
@Composable
internal fun QuickPanel(stick: StickRuntime, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var message by remember { mutableStateOf<String?>(null) }
    val sound by remember { stick.system.sound.watch() }.collectAsState(SoundState())
    val bluetooth by remember { stick.system.bluetooth.watch() }.collectAsState(BluetoothState())
    val picture by stick.system.picture.choices.collectAsState()
    val sleep by stick.features.sleep.state.collectAsState()
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1_000)
            value = System.currentTimeMillis()
        }
    }
    val network by produceState(stick.system.network.facts(), now / NETWORK_REFRESH_MS) {
        value = withContext(Dispatchers.IO) { stick.system.network.facts() }
    }
    var confirmRestart by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { first.focusWhenReady() }

    Column(
        Modifier
            .width(380.dp)
            .fillMaxHeight()
            .padding(vertical = 18.dp)
            .padding(end = 18.dp)
            .glass(corner = 22.dp, opacity = 0.94f)
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label("Quick settings", style = CathodeType.Title)
                Label(
                    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(now)),
                    style = CathodeType.Caption,
                    color = CathodeColors.IvoryDim,
                )
            }
            TvIcon(TvGlyph.GEAR, Modifier.size(20.dp), color = CathodeColors.IvoryDim)
        }
        Spacer(Modifier.height(10.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Heading("Sound")
            SliderRow(
                title = "Volume",
                value = sound.volume,
                range = 0..sound.max.coerceAtLeast(1),
                valueText = if (sound.muted) "Muted" else "${sound.volume * 100 / sound.max.coerceAtLeast(1)}",
                modifier = Modifier.focusRequester(first),
                barWidth = PANEL_BAR,
                onClick = { message = stick.system.sound.setMuted(!sound.muted) },
            ) { message = stick.system.sound.setVolume(it) }
            ToggleRow("Mute", sound.muted) { message = stick.system.sound.setMuted(it) }
            ActionRow("Sound output", detail = sound.outputs.firstOrNull { it.active }?.name ?: "This phone") {
                if (!stick.system.sound.chooseOutput(stick.displays::launchOnTv)) message = "Android has no output picker here."
            }

            Heading("Timer")
            val remaining = sleepRemainingMs(sleep.endsAtMs, now)
            val options = listOf("Off") + SLEEP_PRESETS_MINUTES.map { sleepTimerWords(it * MINUTE_MS) }
            val current = sleepPresetAfter(remaining, 0)?.let { SLEEP_PRESETS_MINUTES.indexOf(it) + 1 } ?: 0
            ChoiceRow(
                "Sleep timer",
                options,
                selected = current,
                detail = if (remaining > 0) "Turns off in ${sleepTimerWords(remaining)}" else "Left and right to set",
            ) { chosen ->
                if (chosen == 0) stick.features.sleep.cancel() else stick.features.sleep.start(SLEEP_PRESETS_MINUTES[chosen - 1] * MINUTE_MS)
            }

            Heading("Picture")
            SliderRow(
                title = "Night light",
                value = picture.nightLight,
                range = 0..100,
                step = 10,
                valueText = if (picture.nightLight == 0) "Off" else "${picture.nightLight}%",
                barWidth = PANEL_BAR,
            ) { scope.launch { stick.system.picture.setNightLight(it) } }
            ChoiceRow(
                "Size",
                listOf("Couch", "Desk"),
                selected = if (picture.scale == PictureScale.DESK) 1 else 0,
            ) { chosen ->
                val size = stick.displays.targetSize()
                val shortSide = minOf(size.width, size.height)
                if (shortSide > 0) {
                    val scale = if (chosen == 1) PictureScale.DESK else PictureScale.COUCH
                    scope.launch { message = stick.system.picture.setScale(scale, stick.displays.targetDisplayId(), shortSide) }
                }
            }

            Heading("Connections")
            ToggleRow(
                "Bluetooth",
                bluetooth.on,
                detail = bluetooth.paired.filter { it.connected }.joinToString { it.name }.ifEmpty { null },
            ) { message = stick.system.bluetooth.setEnabled(it) }
            ActionRow(
                "Wi-Fi",
                detail = when {
                    !network.online -> "Not connected"
                    network.address != null -> "Connected · ${network.address}"
                    else -> "Connected"
                },
            ) { stick.displays.launchOnTv(Intent(Settings.ACTION_WIFI_SETTINGS)) }

            Heading("Power")
            ActionRow("Standby", detail = "The screen goes dark; any key wakes it") {
                onClose()
                stick.power.standby()
            }
            ActionRow(
                if (confirmRestart) "Press again to restart" else "Restart",
                tone = if (confirmRestart) CathodeColors.Amber else CathodeColors.Ivory,
            ) {
                if (confirmRestart) message = stick.system.device.restart() else confirmRestart = true
            }
            message?.let {
                Spacer(Modifier.height(6.dp))
                Notice(it, tone = CathodeColors.Amber)
            }
        }
    }
}

private const val MINUTE_MS = 60_000L
private val PANEL_BAR = 104.dp
private const val NETWORK_REFRESH_MS = 10_000L
