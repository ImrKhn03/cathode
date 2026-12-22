package io.github.imrkhn03.cathode.remote

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.remote.client.tvPhoneSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/** How this phone behaves as a remote: the lock screen, and what it tells the TV about itself. */
@Composable
internal fun ThisPhone(runtime: RemoteRuntime, tv: Tv) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = runtime.prefs
    val onTv by runtime.phone.tvSettings.collectAsStateWithLifecycle()
    var background by remember { mutableStateOf(prefs.background) }
    var calls by remember { mutableStateOf(prefs.shareCalls) }
    var notifications by remember { mutableStateOf(prefs.shareNotifications) }
    var calendar by remember { mutableStateOf(prefs.shareCalendar) }
    var seesNotifications by remember { mutableStateOf(PhoneReporter.canSeeNotifications(context)) }
    var choosing by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { seesNotifications = PhoneReporter.canSeeNotifications(context) }

    /** Changes the TV's side too when this phone is allowed to, and reads back what the TV now does. */
    fun askTv(vararg change: Pair<String, Any?>) {
        scope.launch {
            (tv.read("phone", "settings.set", *change) ?: tv.read("phone", "settings.get"))?.let(::tvPhoneSettings)?.let(runtime.phone::learned)
        }
    }
    fun shareCalendar(on: Boolean) {
        calendar = on
        prefs.shareCalendar = on
        if (on) askTv("calendarNudges" to true)
        scope.launch { runtime.phone.sendCalendar(clear = !on) }
    }
    val calendarAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) shareCalendar(true) else tv.say("Calendar reminders need to read this phone's calendar")
    }

    SectionTitle("Lock screen")
    SwitchRow(
        "Stay connected when the app is closed",
        checked = background,
        detail = "Puts what the TV is playing on this phone's lock screen, with the volume buttons turning the TV up and down. It lets go by itself when the TV is idle.",
    ) { on ->
        background = on
        prefs.background = on
        if (on) RemoteLinkService.start(context) else RemoteLinkService.stop(context)
    }

    SectionTitle("What this phone tells the TV")
    SwitchRow("Pause the TV for phone calls", calls, "Pauses when this phone rings and carries on when the call ends") { on ->
        calls = on
        prefs.shareCalls = on
        if (on) askTv("calls" to true)
    }
    if (calls && onTv?.calls == false) OwnerOnly()

    val canRelay = remember { PhoneReporter.hasRelay(context) }
    if (canRelay) {
        SwitchRow("Show this phone's notifications on the TV", notifications, "Only from the apps you choose, as a small note in the corner") { on ->
            notifications = on
            prefs.shareNotifications = on
        }
    }
    if (canRelay && notifications) {
        if (!seesNotifications) {
            Notice("Android asks you to allow this by hand. Turn on “Cathode: show on the TV” in the next screen.")
            Button(onClick = { openNotificationAccess(context) }) { Text("Allow notification access") }
        }
        val chosen = onTv?.notificationApps.orEmpty()
        EntryRow(
            title = "Apps to show",
            detail = if (chosen.isEmpty()) "None chosen yet, so nothing is sent" else "${chosen.size} chosen",
            glyph = TvGlyph.GRID,
            enabled = onTv != null,
            onClick = { choosing = true },
        )
    }

    SwitchRow("Calendar reminders on the TV", calendar, "A note a few minutes before each of today's events") { on ->
        if (on && !PhoneReporter.canReadCalendar(context)) calendarAccess.launch(Manifest.permission.READ_CALENDAR) else shareCalendar(on)
    }
    if (calendar && onTv?.calendarNudges == false) OwnerOnly()

    SwitchRow(
        "Notice when the household comes and goes",
        checked = onTv?.presence == true,
        detail = "The TV wakes to ambient mode when the first phone comes home and pauses when the last one leaves. It reads this from remotes staying connected.",
        enabled = onTv != null,
    ) { on -> askTv("presence" to on) }

    if (choosing) {
        AppChooser(
            context = context,
            chosen = onTv?.notificationApps.orEmpty(),
            onDone = { apps ->
                choosing = false
                if (apps != null) askTv("notificationApps" to JsonArray(apps.sorted().map(::JsonPrimitive)))
            },
        )
    }
}

@Composable
private fun OwnerOnly() {
    Notice("This is switched off on the TV, and only its owner can switch it on: Settings, then Phone.")
}

private data class PhoneApp(val packageName: String, val label: String)

@Composable
private fun AppChooser(context: Context, chosen: Set<String>, onDone: (Set<String>?) -> Unit) {
    var picked by remember { mutableStateOf(chosen) }
    val apps by produceState<List<PhoneApp>?>(null) {
        value = withContext(Dispatchers.IO) {
            val packages = context.packageManager
            packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { PhoneApp(it.activityInfo.packageName, it.loadLabel(packages).toString()) }
                .filter { it.packageName != context.packageName }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase() }
        }
    }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text("Apps to show on the TV") },
        text = {
            val known = apps
            if (known == null) {
                Text("Looking at this phone's apps…")
            } else {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(known, key = { it.packageName }) { app ->
                        val on = app.packageName in picked
                        Row(
                            Modifier.fillMaxWidth().clickable { picked = if (on) picked - app.packageName else picked + app.packageName }.padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = on, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp))
                            Text(app.label)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(picked) }) { Text("Done") } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Cancel") } },
    )
}

private fun openNotificationAccess(context: Context) {
    val relay = ComponentName(context, PhoneNotificationRelay::class.java)
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, relay.flattenToString())
    } else {
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    }
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
