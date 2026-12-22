package io.github.imrkhn03.cathode.tv.settings.system

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.formatBytes
import io.github.imrkhn03.cathode.stick.system.AppList
import io.github.imrkhn03.cathode.stick.system.InstalledApp
import io.github.imrkhn03.cathode.stick.system.UninstallOutcome
import io.github.imrkhn03.cathode.tv.settings.ActionRow
import io.github.imrkhn03.cathode.tv.settings.Fact
import io.github.imrkhn03.cathode.tv.settings.Heading
import io.github.imrkhn03.cathode.tv.settings.Notice
import io.github.imrkhn03.cathode.tv.settings.ToggleRow
import java.util.Date
import kotlinx.coroutines.launch

@Composable
internal fun AppsPage(stick: StickRuntime) {
    val apps = stick.system.apps
    val scope = rememberCoroutineScope()
    val launchable by stick.apps.apps.collectAsStateWithLifecycle()
    var reloads by remember { mutableIntStateOf(0) }
    var returns by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    val list by produceState<AppList?>(null, launchable.size, reloads) { value = apps.installed() }
    val loaded = list
    if (loaded == null) {
        Notice("Measuring the apps…")
        return
    }
    val app = loaded.apps.firstOrNull { it.packageName == opened }
    if (app != null) {
        val leave: () -> Unit = {
            opened = null
            returns++
        }
        BackHandler(onBack = leave)
        AppPanel(
            app = app,
            measured = loaded.measured,
            message = message,
            onOpen = {
                val start = stick.apps.launchIntent(app.packageName)
                message = if (start == null) "${app.label} has nothing to open." else stick.openOnTv(start)
            },
            onClear = {
                message = "Clearing ${app.label}…"
                scope.launch {
                    message = apps.clearData(app.packageName) ?: "Cleared everything ${app.label} had saved."
                    reloads++
                }
            },
            onUninstall = {
                message = "Removing ${app.label}…"
                scope.launch {
                    when (val outcome = apps.uninstall(app.packageName)) {
                        UninstallOutcome.Removed -> {
                            message = "Removed ${app.label}."
                            leave()
                            reloads++
                        }
                        is UninstallOutcome.NeedsConfirmation ->
                            message = stick.openOnTv(outcome.prompt) ?: "Confirm on Android's own screen."
                        is UninstallOutcome.Failed -> message = outcome.reason
                    }
                }
            },
            onInfo = { message = stick.openOnTv(apps.infoIntent(app.packageName)) },
            onBack = leave,
        )
        return
    }

    val shown = loaded.apps
        .filter { showSystem || !it.system }
        .sortedWith(compareByDescending<InstalledApp> { it.totalBytes }.thenBy { it.label.lowercase() })
    Fact("Apps", "${shown.size}", note = "${formatBytes(shown.sumOf { it.totalBytes })} in all, largest first")
    Problem(message)
    if (!loaded.measured) {
        Notice("These sizes leave out what each app has saved, because Android has not let Cathode see storage use.")
        ActionRow("Allow storage figures", detail = "Switch Cathode on in Android's usage access list") {
            message = stick.openOnTv(apps.usageAccessIntent())
        }
    }
    ToggleRow("Show system apps", showSystem, detail = "The ones that came with the phone", modifier = Modifier.focusRequester(rememberReturnLanding(returns))) { showSystem = it }
    Heading(if (showSystem) "Every app" else "Installed apps")
    if (shown.isEmpty()) Notice("Nothing installed yet.")
    for (entry in shown) {
        ActionRow(entry.label, detail = formatBytes(entry.totalBytes) + if (entry.system) " · came with the phone" else "") {
            message = null
            opened = entry.packageName
        }
    }
}

@Composable
private fun AppPanel(
    app: InstalledApp,
    measured: Boolean,
    message: String?,
    onOpen: () -> Unit,
    onClear: () -> Unit,
    onUninstall: () -> Unit,
    onInfo: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var confirming by remember(app.packageName) { mutableStateOf<String?>(null) }
    Heading(app.label)
    Fact("Storage", formatBytes(app.totalBytes))
    Fact("The app itself", formatBytes(app.appBytes))
    if (measured) {
        Fact("What it has saved", formatBytes(app.dataBytes), note = "${formatBytes(app.cacheBytes)} of that is temporary")
    }
    Fact("Version", app.version)
    Fact("Package", app.packageName)
    if (app.installedAtMs > 0) Fact("Installed", DateFormat.getMediumDateFormat(context).format(Date(app.installedAtMs)))
    Problem(message)
    ActionRow("Open", modifier = Modifier.focusRequester(rememberLanding(app.packageName)), onClick = onOpen)
    ActionRow(
        title = if (confirming == CLEAR) "Press again to clear ${app.label}" else "Clear data",
        detail = "Signs it out and forgets everything it saved",
    ) {
        if (confirming == CLEAR) {
            confirming = null
            onClear()
        } else {
            confirming = CLEAR
        }
    }
    if (!app.system) {
        ActionRow(
            title = if (confirming == UNINSTALL) "Press again to uninstall ${app.label}" else "Uninstall",
            detail = "Removes the app and everything it saved",
        ) {
            if (confirming == UNINSTALL) {
                confirming = null
                onUninstall()
            } else {
                confirming = UNINSTALL
            }
        }
    }
    ActionRow("App info", detail = "Android's own page: permissions, notifications, defaults", onClick = onInfo)
    ActionRow("Back to all apps", onClick = onBack)
}

private const val CLEAR = "clear"
private const val UNINSTALL = "uninstall"
