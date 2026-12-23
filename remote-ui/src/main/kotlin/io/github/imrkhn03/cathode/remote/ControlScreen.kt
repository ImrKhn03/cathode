package io.github.imrkhn03.cathode.remote

import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalContext
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.os.Build
import android.content.pm.PackageManager
import android.Manifest
import io.github.imrkhn03.cathode.protocol.AppCategory
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import io.github.imrkhn03.cathode.remote.client.ToastUpdate
import io.github.imrkhn03.cathode.remote.client.TvToast
import io.github.imrkhn03.cathode.remote.client.assistantQuestion
import io.github.imrkhn03.cathode.remote.client.phoneAssistantName
import io.github.imrkhn03.cathode.remote.client.toastUpdate
import kotlinx.coroutines.launch
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.protocol.AppEntry
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.EditAction
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.protocol.PowerAction
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.protocol.StickStatus
import io.github.imrkhn03.cathode.remote.client.RemoteController
import io.github.imrkhn03.cathode.remote.client.SavedTv
import io.github.imrkhn03.cathode.remote.client.typingCommands
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Tab(val title: String, val glyph: Glyph) {
    REMOTE("Remote", Glyph.PAD),
    PLAYING("Playing", Glyph.PLAYING),
    APPS("Apps", Glyph.APPS),
    MORE("More", Glyph.MORE),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ControlScreen(runtime: RemoteRuntime, saved: SavedTv) {
    val controller = runtime.controller
    val status by controller.status.collectAsStateWithLifecycle()
    val apps by controller.apps.collectAsStateWithLifecycle()
    val field by controller.textField.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.REMOTE) }
    var keyboard by rememberSaveable { mutableStateOf(false) }
    var voice by rememberSaveable { mutableStateOf(false) }
    var gamepad by rememberSaveable { mutableStateOf(false) }
    var toast by remember { mutableStateOf<TvToast?>(null) }
    var question by remember { mutableStateOf<String?>(null) }
    var phoneAssistant by remember { mutableStateOf<String?>(null) }
    val messages = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val guest = status?.role == "GUEST"
    val tv = remember(controller, saved.deviceId) {
        Tv(controller, saved.deviceId) { message -> scope.launch { messages.showSnackbar(message) } }
    }

    val context = LocalContext.current
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        val prefs = runtime.prefs
        val needed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && prefs.background && !prefs.askedToNotify &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needed) {
            prefs.askedToNotify = true
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(field != null, guest) { keyboard = field != null && !guest }
    LaunchedEffect(controller) {
        controller.refusals.collect {
            messages.showSnackbar(if (it.code == ErrorCode.FORBIDDEN) "This phone is a guest remote and cannot do that" else it.message)
        }
    }
    LaunchedEffect(controller, guest) {
        phoneAssistant = if (guest) null else tv.read("phoneAssistant", "status")?.let(::phoneAssistantName)
    }
    LaunchedEffect(controller) {
        question = tv.read("assistant", "question")?.let(::assistantQuestion)
        controller.featureEvents.collect { event ->
            when (event.feature) {
                "ticker" -> when (val update = toastUpdate(event.data)) {
                    is ToastUpdate.Showing -> toast = update.toast
                    ToastUpdate.Cleared -> toast = null
                    null -> Unit
                }
                "assistant" -> question = assistantQuestion(event.data)
            }
        }
    }

    if (gamepad) {
        Gamepad(tv, onClose = { gamepad = false })
        return
    }

    Scaffold(
        snackbarHost = { SnackbarHost(messages) },
        topBar = {
            Header(
                tv = saved,
                status = status,
                apps = apps,
                guest = guest,
                onSettings = { controller.send(Command.Call("launcher", "settings")) },
                onPower = { controller.send(Command.Power(PowerAction.TOGGLE)) },
                onLeave = { runtime.leave() },
            )
        },
        bottomBar = {
            NavigationBar(containerColor = CathodeColors.Glass) {
                for (entry in Tab.entries) {
                    NavigationBarItem(
                        selected = tab == entry,
                        onClick = { tab = entry },
                        icon = { GlyphIcon(entry.glyph) },
                        label = { Text(entry.title) },
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            toast?.let { shown ->
                ToastBanner(
                    toast = shown,
                    onAct = { controller.send(Command.Key(RemoteKey.OK)) },
                    onDismiss = {
                        toast = null
                        scope.launch { tv.read("ticker", "toast.dismiss", "id" to shown.id) }
                    },
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    Tab.REMOTE -> Pad(
                        controller,
                        runtime.prefs,
                        guest,
                        phoneAssistant,
                        onKeyboard = { keyboard = true },
                        onVoice = { voice = true },
                        onPhoneAssistant = { scope.launch { tv.call("phoneAssistant", "open", timeoutMs = ASSISTANT_OPEN_MS) } },
                    )
                    Tab.PLAYING -> Playing(tv, guest)
                    Tab.APPS -> Apps(controller, apps, guest)
                    Tab.MORE -> More(runtime, tv, guest, onGamepad = { gamepad = true })
                }
            }
        }
    }

    if (keyboard) {
        ModalBottomSheet(onDismissRequest = { keyboard = false }, containerColor = CathodeColors.TubeBlack) {
            Keyboard(controller, hint = field?.hint, secret = field?.secret == true, ready = field != null, guest = guest)
        }
    }
    if (voice) {
        ModalBottomSheet(onDismissRequest = { voice = false }, containerColor = CathodeColors.TubeBlack) { VoiceSheet(tv) }
    }
    question?.let { asked ->
        fun answer(yes: Boolean) {
            question = null
            scope.launch { tv.call("assistant", "answer", "yes" to yes) }
        }
        AlertDialog(
            onDismissRequest = { question = null },
            title = { Text("The TV is asking") },
            text = { Text(asked) },
            confirmButton = { TextButton(onClick = { answer(true) }) { Text("Yes") } },
            dismissButton = { TextButton(onClick = { answer(false) }) { Text("No") } },
        )
    }
}

@Composable
private fun ToastBanner(toast: TvToast, onAct: () -> Unit, onDismiss: () -> Unit) {
    Surface(color = CathodeColors.GlassRaised, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(toast.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                toast.body?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            toast.action?.let { TextButton(onClick = onAct) { Text(it) } }
            IconButton(onClick = onDismiss) { GlyphIcon(Glyph.CLOSE, Modifier.size(18.dp)) }
        }
    }
}

@Composable
private fun Header(
    tv: SavedTv,
    status: StickStatus?,
    apps: List<AppEntry>,
    guest: Boolean,
    onSettings: () -> Unit,
    onPower: () -> Unit,
    onLeave: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 44.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(status?.name ?: tv.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val playing = status?.currentApp?.let { current -> apps.firstOrNull { it.packageName == current }?.label }
            val line = when {
                status == null -> "Connected"
                !status.screenOn -> "Standby"
                playing != null -> playing
                else -> "Home"
            } + if (guest) " · guest" else ""
            Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onLeave) { Text("Switch TV") }
        PressKey("TV settings", onPress = onSettings, size = 48.dp, color = Color.Transparent) { GlyphIcon(Glyph.SETTINGS) }
        if (!guest) {
            PressKey("Power", onPress = onPower, size = 48.dp, color = Color.Transparent) {
                GlyphIcon(Glyph.POWER, color = if (status?.screenOn == false) CathodeColors.IvoryDim else CathodeColors.Phosphor)
            }
        }
    }
}

@Composable
private fun Pad(
    controller: RemoteController,
    prefs: RemotePrefs,
    guest: Boolean,
    phoneAssistant: String?,
    onKeyboard: () -> Unit,
    onVoice: () -> Unit,
    onPhoneAssistant: () -> Unit,
) {
    fun press(key: RemoteKey) = controller.send(Command.Key(key))
    var mode by remember { mutableStateOf(prefs.padMode) }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val modes = PadMode.entries.filter { it != PadMode.TOUCHPAD || !guest }
            modes.forEachIndexed { index, entry ->
                SegmentedButton(
                    selected = mode == entry,
                    onClick = {
                        mode = entry
                        prefs.padMode = entry
                    },
                    shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                    icon = {},
                ) { Text(entry.title) }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when (mode) {
                PadMode.BUTTONS -> Ring(::press)
                PadMode.TOUCHPAD -> Touchpad(controller::send, Modifier.fillMaxSize())
                PadMode.SWIPE -> SwipePad(controller::send, Modifier.fillMaxSize())
            }
        }
        KeyRow(
            Triple("Back", Glyph.BACK, RemoteKey.BACK),
            Triple("Home", Glyph.HOME, RemoteKey.HOME),
            Triple("Recent apps", Glyph.RECENTS, RemoteKey.RECENTS),
            onPress = ::press,
        )
        KeyRow(
            Triple("Volume down", Glyph.VOLUME_DOWN, RemoteKey.VOLUME_DOWN),
            Triple("Mute", Glyph.MUTE, RemoteKey.MUTE),
            Triple("Volume up", Glyph.VOLUME_UP, RemoteKey.VOLUME_UP),
            repeat = true,
            onPress = ::press,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            PressKey("Keyboard", onKeyboard, size = 56.dp) { GlyphIcon(Glyph.KEYBOARD) }
            PressKey("Play or pause", { press(RemoteKey.PLAY_PAUSE) }, size = 64.dp) { GlyphIcon(Glyph.PLAY_PAUSE) }
            PressKey("Ask the TV", onVoice, size = 56.dp, color = CathodeColors.DeepPhosphor) { GlyphIcon(Glyph.MIC) }
            if (phoneAssistant != null) {
                PressKey("Open $phoneAssistant on the TV", onPhoneAssistant, size = 56.dp) { GlyphIcon(Glyph.SPARK) }
            }
        }
    }
}

@Composable
private fun Ring(press: (RemoteKey) -> Unit) {
    Box(Modifier.size(264.dp).background(CathodeColors.Glass, CircleShape)) {
        PressKey("Up", { press(RemoteKey.DPAD_UP) }, Modifier.align(Alignment.TopCenter), repeat = true, color = Color.Transparent) { GlyphIcon(Glyph.UP, Modifier.size(32.dp)) }
        PressKey("Down", { press(RemoteKey.DPAD_DOWN) }, Modifier.align(Alignment.BottomCenter), repeat = true, color = Color.Transparent) { GlyphIcon(Glyph.DOWN, Modifier.size(32.dp)) }
        PressKey("Left", { press(RemoteKey.DPAD_LEFT) }, Modifier.align(Alignment.CenterStart), repeat = true, color = Color.Transparent) { GlyphIcon(Glyph.LEFT, Modifier.size(32.dp)) }
        PressKey("Right", { press(RemoteKey.DPAD_RIGHT) }, Modifier.align(Alignment.CenterEnd), repeat = true, color = Color.Transparent) { GlyphIcon(Glyph.RIGHT, Modifier.size(32.dp)) }
        PressKey(
            "OK",
            { press(RemoteKey.OK) },
            Modifier.align(Alignment.Center).border(2.dp, CathodeColors.Phosphor, CircleShape),
            size = 96.dp,
            color = CathodeColors.GlassRaised,
        ) { Text("OK", style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
private fun KeyRow(vararg keys: Triple<String, Glyph, RemoteKey>, repeat: Boolean = false, onPress: (RemoteKey) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        for ((name, glyph, key) in keys) {
            PressKey(name, { onPress(key) }, repeat = repeat && key != RemoteKey.MUTE, size = 64.dp) { GlyphIcon(glyph) }
        }
    }
}

/**
 * A remote button. It fires on touch-down so the TV reacts as the finger lands, and [repeat] keeps
 * firing while it is held, the way a held arrow keeps scrolling.
 */
@Composable
internal fun PressKey(
    name: String,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    repeat: Boolean = false,
    size: Dp = 84.dp,
    color: Color = CathodeColors.Glass,
    content: @Composable BoxScope.() -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val press by rememberUpdatedState(onPress)
    var held by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(if (held) CathodeColors.DeepPhosphor else color)
            .semantics {
                role = Role.Button
                contentDescription = name
                onClick {
                    press()
                    true
                }
            }
            .pointerInput(repeat) {
                awaitEachGesture {
                    awaitFirstDown()
                    held = true
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    press()
                    var wait = HOLD_DELAY_MS
                    while (true) {
                        val released = withTimeoutOrNull(wait) {
                            waitForUpOrCancellation()
                            true
                        } ?: false
                        if (released) break
                        if (!repeat) {
                            waitForUpOrCancellation()
                            break
                        }
                        press()
                        wait = REPEAT_MS
                    }
                    held = false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides CathodeColors.Ivory) { content() }
    }
}

/** The TV's apps, TV-made ones first as on the TV's own Home; the phone's other apps are one switch away. */
@Composable
private fun Apps(controller: RemoteController, apps: List<AppEntry>, guest: Boolean) {
    if (apps.isEmpty()) {
        Text("No apps yet.", modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val onTv = remember(apps) { apps.filter { it.category != AppCategory.OTHER } }
    var everything by rememberSaveable { mutableStateOf(false) }
    val shown = if (everything || onTv.isEmpty()) apps else onTv
    LazyVerticalGrid(
        columns = GridCells.Adaptive(84.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize().alpha(if (guest) 0.4f else 1f),
    ) {
        if (onTv.isNotEmpty() && onTv.size < apps.size) {
            item(key = "filter", span = { GridItemSpan(maxLineSpan) }) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !everything, onClick = { everything = false }, label = { Text("TV apps") })
                    FilterChip(selected = everything, onClick = { everything = true }, label = { Text("Everything on the TV phone") })
                }
            }
        }
        items(shown, key = { it.packageName }) { app ->
            val icon by produceState<ImageBitmap?>(null, app.packageName) {
                value = controller.icon(app.packageName)?.let { png ->
                    withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(png, 0, png.size)?.asImageBitmap() }
                }
            }
            Column(
                Modifier.clip(RoundedCornerShape(12.dp)).clickable { controller.send(Command.Launch(app.packageName)) }.padding(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(56.dp).background(CathodeColors.Glass, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                    icon?.let { Image(it, null, Modifier.size(44.dp)) }
                }
                Spacer(Modifier.height(6.dp))
                Text(app.label, style = MaterialTheme.typography.labelSmall, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Keyboard(controller: RemoteController, hint: String?, secret: Boolean, ready: Boolean, guest: Boolean) {
    var typed by remember(ready, hint) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(ready) { if (ready && !guest) focus.requestFocus() }
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            when {
                guest -> "Guest remotes cannot type."
                ready -> "Typing into ${hint?.takeIf { it.isNotBlank() } ?: "the selected field"} on the TV"
                else -> "Select a text field on the TV, then type here."
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = typed,
            onValueChange = { next ->
                typingCommands(typed, next).forEach(controller::send)
                typed = next
            },
            enabled = !guest,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            singleLine = true,
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = {
                controller.send(Command.Edit(EditAction.ENTER))
                typed = ""
            }),
        )
        if (!guest) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                PressKey("Backspace", {
                    controller.send(Command.Edit(EditAction.BACKSPACE))
                    typed = typed.dropLast(1)
                }, repeat = true, size = 64.dp) { GlyphIcon(Glyph.BACKSPACE) }
                PressKey("Clear", {
                    controller.send(Command.Edit(EditAction.CLEAR))
                    typed = ""
                }, size = 64.dp) { GlyphIcon(Glyph.CLOSE) }
                PressKey("Enter", {
                    controller.send(Command.Edit(EditAction.ENTER))
                    typed = ""
                }, size = 64.dp) { GlyphIcon(Glyph.ENTER) }
            }
        }
    }
}

private const val HOLD_DELAY_MS = 380L

/** The TV waits for the assistant to appear before it answers. */
private const val ASSISTANT_OPEN_MS = 15_000L
private const val REPEAT_MS = 110L
