package io.github.imrkhn03.cathode.tv.settings.system

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.ZoneOption
import io.github.imrkhn03.cathode.stick.core.searchTimeZones
import io.github.imrkhn03.cathode.stick.core.zoneWords
import io.github.imrkhn03.cathode.stick.system.ClockState
import io.github.imrkhn03.cathode.tv.settings.ActionRow
import io.github.imrkhn03.cathode.tv.settings.ChoiceRow
import io.github.imrkhn03.cathode.tv.settings.Fact
import io.github.imrkhn03.cathode.tv.settings.Heading
import io.github.imrkhn03.cathode.tv.settings.Notice
import io.github.imrkhn03.cathode.tv.settings.TextEntryRow
import io.github.imrkhn03.cathode.tv.settings.ToggleRow
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class ClockView { MAIN, ZONES, LANGUAGES }

@Composable
internal fun ClockPage(stick: StickRuntime) {
    val clock = stick.system.clock
    val context = LocalContext.current
    var changes by remember { mutableIntStateOf(0) }
    var returns by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var view by remember { mutableStateOf(ClockView.MAIN) }
    val state by polled<ClockState?>(null, changes, everyMs = CLOCK_REFRESH_MS) { clock.state() }
    val now by polled(Date(), changes, everyMs = CLOCK_REFRESH_MS) { Date() }
    val current = state
    if (current == null) {
        Notice("Reading the clock…")
        return
    }
    val leave: () -> Unit = {
        view = ClockView.MAIN
        returns++
        changes++
    }
    if (view != ClockView.MAIN) BackHandler(onBack = leave)
    when (view) {
        ClockView.ZONES -> {
            ZonePicker(stick, current.zone, onBack = leave) { zone ->
                message = clock.setZone(zone.id) ?: "The time zone is now ${zoneWords(zone)}."
                leave()
            }
            return
        }
        ClockView.LANGUAGES -> {
            LanguagePicker(stick, message, onBack = leave) { tag -> message = clock.setLanguage(tag) }
            return
        }
        ClockView.MAIN -> Unit
    }

    Fact("Now", "${DateFormat.getTimeFormat(context).format(now)}, ${DateFormat.getLongDateFormat(context).format(now)}")
    Problem(message)

    Heading("Time")
    ToggleRow("Set the time automatically", current.automaticTime, detail = "From the network", modifier = Modifier.focusRequester(rememberReturnLanding(returns))) { on ->
        message = clock.setAutomaticTime(on)
        changes++
    }
    ChoiceRow("Clock", listOf("12 hour", "24 hour"), if (current.twentyFourHour) 1 else 0) { choice ->
        message = clock.setTwentyFourHour(choice == 1)
        changes++
    }

    Heading("Time zone")
    ToggleRow("Set the time zone automatically", current.automaticZone, detail = "From the network and where the phone is") { on ->
        message = clock.setAutomaticZone(on)
        changes++
    }
    ActionRow("Time zone", detail = zoneWords(current.zone) + if (current.automaticZone) " · choosing one switches automatic off" else "") {
        view = ClockView.ZONES
    }

    Heading("Language")
    Fact("Language", current.language)
    ActionRow("Change the language", detail = "For this TV and every app on it") { view = ClockView.LANGUAGES }
}

@Composable
private fun ZonePicker(stick: StickRuntime, current: ZoneOption, onBack: () -> Unit, onPick: (ZoneOption) -> Unit) {
    val zones by produceState(emptyList<ZoneOption>()) {
        value = withContext(Dispatchers.Default) { stick.system.clock.zones() }
    }
    var query by remember { mutableStateOf(current.id.substringBefore('/')) }
    Heading("Time zone")
    ActionRow("Back", detail = "Keep ${zoneWords(current)}", modifier = Modifier.focusRequester(rememberLanding()), onClick = onBack)
    TextEntryRow(query, { query = it }, "A city or region")
    Notice("Type part of a city or region on the remote to narrow the list.")
    val matches = searchTimeZones(zones, query, MAX_ZONES)
    if (zones.isNotEmpty() && matches.isEmpty()) Notice("No time zone matches that.")
    for (zone in matches) {
        ActionRow(zoneWords(zone), detail = zone.id.replace('_', ' '), selected = zone.id == current.id) { onPick(zone) }
    }
}

@Composable
private fun LanguagePicker(stick: StickRuntime, message: String?, onBack: () -> Unit, onPick: (String) -> Unit) {
    val clock = stick.system.clock
    var opened by remember { mutableStateOf<String?>(null) }
    Heading("Language")
    ActionRow("Back", modifier = Modifier.focusRequester(rememberLanding()), onClick = onBack)
    Problem(message ?: opened)
    ActionRow("Android's language screen", detail = "Every language the phone has, and the order to prefer them in") {
        opened = stick.openOnTv(clock.languageIntent())
    }
    for (language in clock.languages) {
        ActionRow(language.name, detail = language.tag) { onPick(language.tag) }
    }
}

private const val CLOCK_REFRESH_MS = 5_000L
private const val MAX_ZONES = 40
