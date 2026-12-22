package io.github.imrkhn03.cathode.tv.settings.system

import io.github.imrkhn03.cathode.tv.settings.ChoiceRow
import io.github.imrkhn03.cathode.stick.core.NightSound
import io.github.imrkhn03.cathode.stick.core.VolumeBoost
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.percentOf
import io.github.imrkhn03.cathode.stick.core.volumeCeiling
import io.github.imrkhn03.cathode.stick.system.SoundState
import io.github.imrkhn03.cathode.tv.settings.ActionRow
import io.github.imrkhn03.cathode.tv.settings.Fact
import io.github.imrkhn03.cathode.tv.settings.Heading
import io.github.imrkhn03.cathode.tv.settings.Notice
import io.github.imrkhn03.cathode.tv.settings.SliderRow
import io.github.imrkhn03.cathode.tv.settings.ToggleRow
import kotlinx.coroutines.launch

@Composable
internal fun SoundPage(stick: StickRuntime) {
    val sound = stick.system.sound
    val scope = rememberCoroutineScope()
    val state by remember { sound.watch() }.collectAsStateWithLifecycle(SoundState())
    val limit by sound.limit.collectAsStateWithLifecycle()
    var message by remember { mutableStateOf<String?>(null) }
    var navigationSounds by remember(state.navigationSounds) { mutableStateOf(state.navigationSounds) }
    val ceiling = volumeCeiling(state.max, limit)

    if (state.fixed) Notice("This phone sends sound at one fixed level. Set the volume on the monitor or speaker.", CathodeColors.Amber)
    SliderRow(
        title = "Volume",
        value = state.volume,
        range = 0..ceiling,
        valueText = if (state.muted) "Muted" else "${percentOf(state.volume, state.max)}%",
        detail = "Left and right change it. OK mutes",
        onClick = { message = sound.setMuted(!state.muted) },
    ) { message = sound.setVolume(it) }
    SliderRow(
        title = "Volume limit",
        value = limit,
        range = LOWEST_LIMIT..NO_LIMIT,
        valueText = if (limit >= NO_LIMIT) "None" else "$limit%",
        step = LIMIT_STEP,
        detail = "The loudest this TV will go, from any remote or app",
    ) { scope.launch { sound.setLimit(it) } }
    Problem(message)

    Heading("Output")
    if (state.outputs.isEmpty()) Notice("Android reports no speakers.")
    for (output in state.outputs) {
        Fact(output.name, if (output.active) "Playing here" else output.kind, tone = if (output.active) CathodeColors.Phosphor else CathodeColors.Ivory)
    }
    ActionRow("Choose where sound plays", detail = "Android's own list of speakers and headphones") {
        message = if (sound.chooseOutput(stick.displays::launchOnTv)) {
            null
        } else {
            "This Android build has no list to choose from. Sound follows the last Bluetooth accessory connected, then the monitor."
        }
    }

    val night by stick.system.nightSound.night.collectAsStateWithLifecycle()
    val boost by stick.system.nightSound.boost.collectAsStateWithLifecycle()
    ChoiceRow(
        "Volume boost",
        options = VolumeBoost.entries.map { if (it == VolumeBoost.OFF) "Off" else "+${it.gainDb.toInt()} dB" },
        selected = boost.ordinal,
        detail = "For a quiet monitor, once the volume is already at the top. Quiet sound is lifted and loud moments are held back; the higher steps even them out more",
    ) { stick.system.nightSound.setBoost(VolumeBoost.entries[it]) }
    if (boost != VolumeBoost.OFF && !night.wholeMix) {
        Notice("This phone does not let the boost reach all sound, only apps that hand it their audio", CathodeColors.Amber)
    }

    Heading("Night mode")
    ChoiceRow(
        "Night mode",
        options = listOf("Off", "Light", "Strong"),
        selected = night.level.ordinal,
        detail = "Quiets loud scenes and lifts voices, so you can watch late without waking anyone",
    ) { scope.launch { stick.system.nightSound.setLevel(NightSound.entries[it]) } }
    if (night.level != NightSound.OFF && !night.wholeMix) {
        Notice("This phone does not let night mode shape all sound, only apps that hand it their audio", CathodeColors.Amber)
    }

    Heading("Navigation")
    ToggleRow("Navigation sounds", navigationSounds, detail = "The clicks Android plays as the D-pad moves") { on ->
        message = sound.setNavigationSounds(on)
        if (message == null) navigationSounds = on
    }
}

private const val NO_LIMIT = 100
private const val LOWEST_LIMIT = 20
private const val LIMIT_STEP = 10
