package io.github.imrkhn03.cathode.tv.settings.system

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.StickService
import io.github.imrkhn03.cathode.stick.core.ProbeReport
import io.github.imrkhn03.cathode.stick.core.RolePreference
import io.github.imrkhn03.cathode.stick.core.Verdict
import io.github.imrkhn03.cathode.stick.core.batteryHealthWords
import io.github.imrkhn03.cathode.stick.core.batteryHeatVerdict
import io.github.imrkhn03.cathode.stick.core.formatBytes
import io.github.imrkhn03.cathode.stick.core.formatDuration
import io.github.imrkhn03.cathode.stick.core.percentOf
import io.github.imrkhn03.cathode.stick.probe.FoundationsProbe
import io.github.imrkhn03.cathode.stick.system.BatteryFacts
import io.github.imrkhn03.cathode.stick.system.StorageFacts
import io.github.imrkhn03.cathode.stick.system.VolumeSpace
import io.github.imrkhn03.cathode.tv.settings.ActionRow
import io.github.imrkhn03.cathode.tv.settings.Fact
import io.github.imrkhn03.cathode.tv.settings.Heading
import io.github.imrkhn03.cathode.tv.settings.Notice
import io.github.imrkhn03.cathode.tv.settings.TextEntryRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SystemPage(stick: StickRuntime) {
    var message by remember { mutableStateOf<String?>(null) }
    DeviceName(stick)
    Role(stick)
    Storage(stick)
    Battery(stick)
    Problem(message)
    Power(stick) { message = it }
    Ownership(stick)
    Logs(stick)
    Heading("Developer options")
    ActionRow("Developer options", detail = "Android's own page: USB debugging, animation speed and more") {
        message = stick.openOnTv(
            stick.system.device.developerOptionsIntent(),
            "Developer options are switched off on this phone. Tap the build number seven times in Android's About phone page.",
        )
    }
    About(stick)
    Diagnostics(stick)
}

@Composable
private fun DeviceName(stick: StickRuntime) {
    val prefs by stick.settings.prefs.collectAsStateWithLifecycle(null)
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    LaunchedEffect(prefs?.name) { prefs?.name?.let { name = it } }
    Heading("Name")
    TextEntryRow(name, { name = it.take(MAX_NAME_LENGTH) }, "This TV's name") {
        if (name.isNotBlank() && name != prefs?.name) scope.launch { stick.settings.setName(name) }
    }
    Notice("What remotes see when they look for this TV. Type it on the remote, then press Done.")
}

@Composable
private fun Role(stick: StickRuntime) {
    val context = LocalContext.current
    val prefs by stick.settings.prefs.collectAsStateWithLifecycle(null)
    val scope = rememberCoroutineScope()
    Heading("What this phone is")
    val roles = listOf(
        RolePreference.AUTO to ("Automatic" to "The TV when a screen is plugged in"),
        RolePreference.TV to ("Always the TV" to "Shows the TV here even with no screen plugged in"),
        RolePreference.REMOTE to ("A remote" to "Stops being a TV and controls another one"),
    )
    for ((value, text) in roles) {
        ActionRow(text.first, detail = text.second, selected = prefs?.role == value) {
            scope.launch {
                stick.settings.setRole(value)
                if (value == RolePreference.REMOTE) {
                    StickService.stop(context)
                    context.startActivity(
                        Intent(context, stick.activities.entry)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                    )
                }
            }
        }
    }
}

@Composable
private fun Storage(stick: StickRuntime) {
    val storage by polled<StorageFacts?>(null, everyMs = SLOW_REFRESH_MS) { stick.system.device.storage() }
    Heading("Storage")
    val facts = storage
    if (facts == null) {
        Notice("Measuring…")
        return
    }
    Space("This phone", facts.phone)
    val card = facts.card
    if (card == null) Fact("microSD card", "None in the phone") else Space("microSD card", card)
}

@Composable
private fun Space(name: String, space: VolumeSpace) {
    val used = space.totalBytes - space.freeBytes
    val full = if (space.totalBytes > 0) (used * 100 / space.totalBytes).toInt() else 0
    Fact(
        name,
        "${formatBytes(space.freeBytes)} free of ${formatBytes(space.totalBytes)}",
        tone = if (full >= NEARLY_FULL_PERCENT) CathodeColors.Amber else CathodeColors.Ivory,
        note = "$full% used",
    )
}

@Composable
private fun Battery(stick: StickRuntime) {
    val battery by polled<BatteryFacts?>(null, everyMs = SLOW_REFRESH_MS) { stick.system.device.battery() }
    val facts = battery ?: return
    Heading("Battery")
    Fact("Charge", (facts.percent?.let { "$it%" } ?: "Unknown") + if (facts.charging) ", powered" else ", on battery")
    Fact(
        "Health",
        batteryHealthWords(facts.health),
        tone = if (facts.health == GOOD_HEALTH) CathodeColors.Phosphor else CathodeColors.Amber,
        note = facts.cycles?.let { "$it charge cycles" },
    )
    facts.celsius?.let { celsius ->
        val verdict = batteryHeatVerdict(celsius)
        Fact(
            "Temperature",
            "%.1f °C".format(celsius),
            tone = toneOf(verdict),
            note = when (verdict) {
                Verdict.FAIL -> "Too hot to leave running. Take the case off or add cooling."
                Verdict.WARN -> "Warm. Charging will slow down."
                else -> null
            },
        )
    }
}

@Composable
private fun Power(stick: StickRuntime, onMessage: (String?) -> Unit) {
    var restarting by remember { mutableStateOf(false) }
    var erasing by remember { mutableStateOf(false) }
    Heading("Power")
    ActionRow(if (restarting) "Press again to restart" else "Restart", detail = "Switches the phone off and on again") {
        if (restarting) {
            onMessage(stick.system.device.restart())
        } else {
            restarting = true
            erasing = false
        }
    }
    ActionRow(
        title = if (erasing) "Cancel, keep everything" else "Factory reset",
        detail = if (erasing) null else "Erases every app, account and setting on this phone",
        tone = if (erasing) CathodeColors.Ivory else CathodeColors.Amber,
    ) {
        erasing = !erasing
        restarting = false
    }
    if (erasing) {
        Notice("This erases the whole phone, Cathode included, and cannot be undone.", CathodeColors.Red)
        ActionRow("Erase this phone now", detail = "Apps, accounts, downloads, pairing and settings are all removed", tone = CathodeColors.Red) {
            erasing = false
            onMessage(stick.system.device.factoryReset())
        }
    }
}

@Composable
private fun Ownership(stick: StickRuntime) {
    var releasing by remember { mutableStateOf(false) }
    val owned = stick.policy.isDeviceOwner
    Heading("Ownership")
    Fact(
        "Appliance mode",
        if (owned) "On" else "Off",
        note = if (owned) {
            "Cathode starts by itself, has no lock screen and can switch the picture off."
        } else {
            "Run scripts/provision.sh from a computer to turn this phone into an appliance."
        },
    )
    if (owned) {
        ActionRow(
            if (releasing) "Press again to hand the phone back" else "Hand this phone back",
            detail = "Cathode stops owning the phone and can then be uninstalled",
        ) {
            if (releasing) {
                stick.quiet.leave()
                stick.policy.release()
            } else {
                releasing = true
            }
        }
    }
}

@Composable
private fun Logs(stick: StickRuntime) {
    var reads by remember { mutableIntStateOf(0) }
    val lines by produceState<List<String>?>(null, reads) {
        value = null
        if (reads > 0) value = stick.system.device.recentLog()
    }
    Heading("Logs")
    ActionRow(
        if (reads == 0) "Show recent warnings and errors" else "Read them again",
        detail = "Cathode's own log. Android does not let an app read anyone else's",
    ) { reads++ }
    val shown = lines
    when {
        reads == 0 -> Unit
        shown == null -> Notice("Reading…")
        shown.isEmpty() -> Notice("Nothing logged since the phone started.")
        else -> for (line in shown) Label(line, style = CathodeType.Caption, color = CathodeColors.IvoryDim, maxLines = 2)
    }
}

@Composable
private fun About(stick: StickRuntime) {
    val about = remember { stick.system.device.about() }
    Heading("About")
    Fact("Cathode", about.version)
    Fact("Phone", about.model)
    Fact("Android", about.android, note = "Security patch ${about.securityPatch}")
    Fact("Build", about.build)
    Fact("Running for", formatDuration(about.uptimeMs))
}

@Composable
private fun Diagnostics(stick: StickRuntime) {
    val context = LocalContext.current
    var runs by remember { mutableIntStateOf(0) }
    val report by produceState<ProbeReport?>(null, runs) {
        value = null
        if (runs > 0) value = withContext(Dispatchers.Default) { FoundationsProbe(context, stick).run() }
    }
    Heading("Diagnostics")
    ActionRow(if (runs == 0) "Run the checks" else "Run the checks again", detail = "Display, streaming, control, sound and heat") { runs++ }
    ActionRow("Start a fresh two-hour heat test", detail = "Clears the temperature log") {
        stick.heat.clear()
        runs++
    }
    val current = report
    if (current == null) {
        if (runs > 0) Notice("Checking…")
        return
    }
    for ((section, lines) in current.lines.groupBy { it.section }) {
        Heading(section)
        for (line in lines) Fact(line.name, line.value, tone = toneOf(line.verdict), note = line.note)
    }
}

private fun toneOf(verdict: Verdict) = when (verdict) {
    Verdict.PASS -> CathodeColors.Phosphor
    Verdict.INFO -> CathodeColors.Ivory
    Verdict.WARN -> CathodeColors.Amber
    Verdict.FAIL -> CathodeColors.Red
}

private const val MAX_NAME_LENGTH = 40
private const val SLOW_REFRESH_MS = 15_000L
private const val NEARLY_FULL_PERCENT = 90
private const val GOOD_HEALTH = 2
