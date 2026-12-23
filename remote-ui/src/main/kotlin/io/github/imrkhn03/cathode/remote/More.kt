package io.github.imrkhn03.cathode.remote

import kotlinx.serialization.json.JsonPrimitive
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.remote.client.CameraState
import io.github.imrkhn03.cathode.remote.client.ChannelEntry
import io.github.imrkhn03.cathode.remote.client.LiveLineup
import io.github.imrkhn03.cathode.remote.client.PutIoAccount
import io.github.imrkhn03.cathode.remote.client.PutIoListing
import io.github.imrkhn03.cathode.remote.client.RoutineEntry
import io.github.imrkhn03.cathode.remote.client.WakeWord
import io.github.imrkhn03.cathode.remote.client.cameraState
import io.github.imrkhn03.cathode.remote.client.clockText
import io.github.imrkhn03.cathode.remote.client.liveLineup
import io.github.imrkhn03.cathode.remote.client.putIoAccount
import io.github.imrkhn03.cathode.remote.client.putIoListing
import io.github.imrkhn03.cathode.remote.client.routineEntries
import io.github.imrkhn03.cathode.remote.client.sleepRemainingMs
import io.github.imrkhn03.cathode.remote.client.tvChannel
import io.github.imrkhn03.cathode.remote.client.typedLink
import io.github.imrkhn03.cathode.remote.client.wakeWord
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

private enum class MorePage(val title: String, val detail: String, val glyph: TvGlyph, val guests: Boolean = false) {
    PARTY("Party", "Pick a film together, queue videos, quiz night", TvGlyph.PERSON, guests = true),
    SEND("Send a link", "Play a video or open a page on the TV", TvGlyph.SCREEN),
    PUTIO("put.io", "Browse your files and play them on the TV", TvGlyph.FOLDER),
    LIVE("Live TV", "Channels and the number pad", TvGlyph.GRID),
    LISTEN("Sound", "Listen on this phone, live subtitles, karaoke", TvGlyph.SPEAKER),
    GAMEPAD("Gamepad", "Play games on the TV with this phone", TvGlyph.REMOTE, guests = true),
    ROUTINES("Routines and sleep timer", "Run a routine or fade out to standby", TvGlyph.TIMER),
    PRIVACY("Camera and microphones", "The TV's sensors and what uses them", TvGlyph.CAMERA),
    PHONE("This phone", "Calls, notifications, calendar, lock-screen controls", TvGlyph.BELL),
}

@Composable
internal fun More(runtime: RemoteRuntime, tv: Tv, guest: Boolean, onGamepad: () -> Unit) {
    var page by rememberSaveable { mutableStateOf<MorePage?>(null) }
    BackHandler(page != null) { page = null }
    when (val shown = page) {
        null -> Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (entry in MorePage.entries) {
                EntryRow(
                    title = entry.title,
                    detail = if (guest && !entry.guests) "Not for guest remotes" else entry.detail,
                    glyph = entry.glyph,
                    enabled = !guest || entry.guests,
                    onClick = { if (entry == MorePage.GAMEPAD) onGamepad() else page = entry },
                )
            }
        }
        else -> Page(shown.title, onBack = { page = null }) {
            when (shown) {
                MorePage.PARTY -> Party(tv, guest)
                MorePage.SEND -> SendLink(tv)
                MorePage.PUTIO -> PutIo(tv)
                MorePage.LIVE -> LiveTv(tv)
                MorePage.LISTEN -> Sound(runtime, tv)
                MorePage.ROUTINES -> Routines(tv)
                MorePage.PRIVACY -> Privacy(tv)
                MorePage.PHONE -> ThisPhone(runtime, tv)
                MorePage.GAMEPAD -> Unit
            }
        }
    }
}

@Composable
private fun Page(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { GlyphIcon(Glyph.BACK) }
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
private fun SendLink(tv: Tv) {
    var typed by rememberSaveable { mutableStateOf("") }
    fun send() {
        val link = typedLink(typed)
        if (link == null) {
            tv.say("That is not a link the TV can open")
            return
        }
        tv.controller.send(Command.Open(link))
        tv.say("Sent to the TV")
        typed = ""
    }
    OutlinedTextField(
        value = typed,
        onValueChange = { typed = it },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        placeholder = { Text("Paste or type a link") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { send() }),
    )
    Button(onClick = ::send, enabled = typed.isNotBlank()) { Text("Send to the TV") }
    Notice("From any other app, use Share and pick Cathode. Video links play in the TV's own player, and anything else opens as a page.")
}

@Composable
private fun PutIo(tv: Tv) {
    val scope = rememberCoroutineScope()
    var account by remember { mutableStateOf<PutIoAccount?>(null) }
    var listing by remember { mutableStateOf<PutIoListing?>(null) }
    var folder by rememberSaveable { mutableLongStateOf(0L) }
    var query by rememberSaveable { mutableStateOf("") }
    var searched by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(tv) { account = tv.call("putio", "status")?.let(::putIoAccount) }
    LaunchedEffect(account?.state) {
        while (account?.state == "waiting") {
            delay(LINK_POLL_MS)
            tv.read("putio", "status")?.let(::putIoAccount)?.let { account = it }
        }
    }
    LaunchedEffect(account?.state, folder, searched) {
        if (account?.state != "linked") return@LaunchedEffect
        val asked = searched
        val reply = if (asked == null) tv.call("putio", "list", "parent" to folder) else tv.call("putio", "search", "query" to asked)
        reply?.let(::putIoListing)?.let { listing = it }
    }
    BackHandler(account?.state == "linked" && (searched != null || folder != 0L)) {
        if (searched != null) searched = null else folder = listing?.parent ?: 0L
    }

    val state = account
    when (state?.state) {
        null -> Notice("Asking the TV…")
        "linked" -> {
            state.username?.let { Text("Signed in as $it", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Search your files") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { searched = query.trim().ifEmpty { null } }),
            )
            val shown = listing
            when {
                shown == null -> Notice("Loading…")
                else -> {
                    SectionTitle(searched?.let { "Results for $it" } ?: shown.folder?.title ?: "Your files")
                    if (searched != null || folder != 0L) {
                        TextButton(onClick = { if (searched != null) searched = null else folder = shown.parent ?: 0L }) { Text("Back") }
                    }
                    if (shown.entries.isEmpty()) Notice("Nothing here.")
                    for (entry in shown.entries) {
                        EntryRow(
                            title = entry.title,
                            detail = when {
                                entry.folder -> "Folder"
                                entry.playable -> sizeText(entry.size)
                                else -> "Not something the TV can play"
                            },
                            glyph = if (entry.folder) TvGlyph.FOLDER else TvGlyph.PLAY,
                            enabled = entry.folder || entry.playable,
                            onClick = {
                                if (entry.folder) {
                                    searched = null
                                    folder = entry.id
                                } else {
                                    scope.launch { if (tv.call("putio", "play", "id" to entry.id) != null) tv.say("Playing ${entry.title}") }
                                }
                            },
                        )
                    }
                    if (shown.more) Notice("There are more files than fit here. Search to find the rest.")
                }
            }
        }
        "waiting" -> {
            Notice("On any phone or computer, open put.io/link and enter this code.")
            Text(state.code.orEmpty(), style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(8.dp))
            OutlinedButton(onClick = { scope.launch { account = tv.call("putio", "link.cancel")?.let(::putIoAccount) ?: account } }) { Text("Cancel") }
        }
        else -> {
            Notice(if (state?.state == "rejected") "put.io no longer accepts the TV's sign-in. Link it again." else "The TV is not linked to a put.io account yet.")
            Button(onClick = { scope.launch { account = tv.call("putio", "link.start")?.let(::putIoAccount) ?: account } }) { Text("Link put.io") }
        }
    }
}

private fun sizeText(bytes: Long): String = when {
    bytes >= GIGABYTE -> "%.1f GB".format(bytes.toDouble() / GIGABYTE)
    bytes >= MEGABYTE -> "%d MB".format(bytes / MEGABYTE)
    else -> "%d KB".format((bytes / 1024).coerceAtLeast(1))
}

@Composable
private fun LiveTv(tv: Tv) {
    val scope = rememberCoroutineScope()
    var lineup by remember { mutableStateOf<LiveLineup?>(null) }
    var entry by remember { mutableStateOf(ChannelEntry()) }

    fun tune(action: String, vararg args: Pair<String, Any?>) {
        scope.launch {
            val now = tv.call("live", action, *args)?.let(::tvChannel) ?: return@launch
            lineup = lineup?.copy(current = now)
        }
    }
    LaunchedEffect(tv) { lineup = tv.call("live", "channels")?.let(::liveLineup) }
    LaunchedEffect(tv) {
        tv.controller.featureEvents.collect { event ->
            if (event.feature != "live") return@collect
            val current = (event.data as? JsonObject)?.get("current")?.let(::tvChannel) ?: return@collect
            lineup = lineup?.copy(current = current)
        }
    }
    LaunchedEffect(entry) {
        val number = entry.number ?: return@LaunchedEffect
        if (!entry.full) delay(DIGIT_PAUSE_MS)
        tune("tune", "number" to number)
        entry = ChannelEntry()
    }

    val shown = lineup
    if (shown == null) {
        Notice("Asking the TV…")
        return
    }
    if (shown.channels.isEmpty()) {
        Notice("No channels yet. Add a playlist on the TV under Settings, Live TV.")
        return
    }
    Text(
        shown.current?.let { "${it.number}  ${it.name}" } ?: "Nothing tuned",
        style = MaterialTheme.typography.titleLarge,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { tune("down") }) { Text("Channel −") }
        OutlinedButton(onClick = { tune("up") }) { Text("Channel +") }
        OutlinedButton(onClick = { tune("last") }) { Text("Last") }
    }
    Text(if (entry.digits.isEmpty()) "Type a channel number" else entry.digits, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    for (row in listOf("123", "456", "789", " 0<")) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            for (key in row) {
                when (key) {
                    ' ' -> PressKey("", {}, size = 64.dp, color = androidx.compose.ui.graphics.Color.Transparent) {}
                    '<' -> PressKey("Erase", { entry = entry.erased() }, size = 64.dp) { GlyphIcon(Glyph.BACKSPACE) }
                    else -> PressKey(key.toString(), { entry = entry.typed(key) }, size = 64.dp) { Text(key.toString(), style = MaterialTheme.typography.titleLarge) }
                }
            }
        }
    }
    SectionTitle("Channels")
    for (channel in shown.channels.sortedByDescending { it.favourite }) {
        EntryRow(
            title = "${channel.number}  ${channel.name}",
            detail = listOfNotNull(channel.group, "Favourite".takeIf { channel.favourite }).joinToString(" · ").ifEmpty { null },
            onClick = { tune("tune", "number" to channel.number) },
        )
    }
}

@Composable
private fun Routines(tv: Tv) {
    val scope = rememberCoroutineScope()
    var routines by remember { mutableStateOf<List<RoutineEntry>?>(null) }
    var sleepLeftMs by remember { mutableStateOf<Long?>(null) }

    fun sleep(action: String, vararg args: Pair<String, Any?>) {
        scope.launch { tv.call("routines", action, *args)?.let { sleepLeftMs = sleepRemainingMs(it) } }
    }
    LaunchedEffect(tv) {
        routines = tv.call("routines", "list")?.let(::routineEntries)
        while (true) {
            sleepLeftMs = tv.read("routines", "sleep.status")?.let(::sleepRemainingMs)
            delay(SLEEP_POLL_MS)
        }
    }

    SectionTitle("Sleep timer")
    val left = sleepLeftMs
    if (left != null) {
        Text("Standby in ${clockText(left)}", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { sleep("sleep.extend") }) { Text("Add time") }
            OutlinedButton(onClick = { sleep("sleep.cancel") }) { Text("Cancel") }
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (minutes in SLEEP_CHOICES) {
                FilterChip(selected = false, onClick = { sleep("sleep.start", "minutes" to minutes) }, label = { Text("$minutes min") })
            }
        }
    }
    SectionTitle("Routines")
    val known = routines
    when {
        known == null -> Notice("Asking the TV…")
        known.isEmpty() -> Notice("No routines yet. Make one on the TV under Settings, Routines, or ask the assistant to.")
        else -> for (routine in known) {
            EntryRow(
                title = routine.name,
                detail = if (routine.enabled) null else "Switched off, but it can still be run by hand",
                glyph = TvGlyph.PLAY,
                onClick = { scope.launch { if (tv.call("routines", "run", "name" to routine.name) != null) tv.say("${routine.name} is running") } },
            )
        }
    }
}

@Composable
private fun Privacy(tv: Tv) {
    val scope = rememberCoroutineScope()
    var camera by remember { mutableStateOf<CameraState?>(null) }
    var wake by remember { mutableStateOf<WakeWord?>(null) }
    LaunchedEffect(tv) {
        while (true) {
            tv.read("camera", "status")?.let(::cameraState)?.let { camera = it }
            tv.read("wake", "status")?.let(::wakeWord)?.let { wake = it }
            delay(PRIVACY_POLL_MS)
        }
    }
    fun cameraSet(action: String, vararg args: Pair<String, Any?>) {
        scope.launch { tv.call("camera", action, *args)?.let(::cameraState)?.let { camera = it } }
    }

    val seen = camera
    if (seen == null) {
        Notice("Asking the TV…")
        return
    }
    SwitchRow(
        "Camera and microphones",
        checked = seen.sensors,
        detail = "One switch for every sensor on the TV. Off means nothing can open them.",
    ) { cameraSet("sensors.set", "on" to it) }
    Notice(
        when {
            !seen.sensors -> "Everything is off."
            seen.running && wake?.micOpen == true -> "The camera and a microphone are in use now."
            seen.running -> "The camera is in use now" + if (seen.people > 0) ", and sees ${seen.people}." else "."
            wake?.micOpen == true -> "A microphone is in use now."
            else -> "Nothing is in use now."
        },
    )
    seen.problem?.let { Notice(it, MaterialTheme.colorScheme.error) }
    SectionTitle("Camera")
    SwitchRow("Hand gestures", seen.gestures, "Hold up an open palm to pause or play. To skip, raise your hand, hold it still a moment, then sweep right for next or left for previous", enabled = seen.sensors) { cameraSet("settings.set", "gestures" to it) }
    SwitchRow("Point with a pinch", seen.pointing, "Pinch and move your hand to steer a cursor on the TV", enabled = seen.sensors) { cameraSet("settings.set", "pointing" to it) }
    SwitchRow(
        "Pause when everyone leaves",
        seen.awayPause,
        "Picks up where you were when someone comes back. With hand gestures on, crossed arms switch this from the sofa",
        enabled = seen.sensors,
    ) { cameraSet("awayPause.set", "on" to it) }
    if (seen.awayPause) {
        Text("Pause after the room has been empty for", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (minutes in PAUSE_WAIT_CHOICES) {
                FilterChip(
                    selected = seen.pauseAfterEmptyMinutes == minutes,
                    enabled = seen.sensors,
                    onClick = { cameraSet("settings.set", "rules" to JsonObject(mapOf("pauseAfterEmptyMinutes" to JsonPrimitive(minutes)))) },
                    label = { Text("$minutes min") },
                )
            }
        }
    }
    SwitchRow("Pause if someone dozes off", seen.doze, "After two minutes of closed eyes", enabled = seen.sensors) { cameraSet("settings.set", "doze" to it) }
    SectionTitle("Microphone")
    val word = wake
    if (word != null) {
        SwitchRow("Wake word", word.enabled, word.problem ?: "Say “Hey Cathode” to the TV", enabled = seen.sensors) { on ->
            scope.launch { tv.call("wake", "set", "on" to on)?.let(::wakeWord)?.let { wake = it } }
        }
    }
    Notice("Pictures are read on the TV phone and dropped at once. A mark shows in the corner of the TV whenever the camera or a microphone is open.")
}

private const val LINK_POLL_MS = 3_000L
private const val DIGIT_PAUSE_MS = 1_500L
private const val SLEEP_POLL_MS = 5_000L
private const val PRIVACY_POLL_MS = 3_000L
private const val MEGABYTE = 1024L * 1024
private const val GIGABYTE = MEGABYTE * 1024
private val SLEEP_CHOICES = listOf(15, 30, 60, 90)
private val PAUSE_WAIT_CHOICES = listOf(1, 2, 4, 10)
