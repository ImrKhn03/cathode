package io.github.imrkhn03.cathode.remote

import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.protocol.Reply
import io.github.imrkhn03.cathode.remote.client.AboutPlaying
import io.github.imrkhn03.cathode.remote.client.FrameOutcome
import io.github.imrkhn03.cathode.remote.client.PreviewPacer
import io.github.imrkhn03.cathode.remote.client.RemoteController
import io.github.imrkhn03.cathode.remote.client.aboutPlaying
import io.github.imrkhn03.cathode.remote.client.clockText
import io.github.imrkhn03.cathode.remote.client.fitPicture
import io.github.imrkhn03.cathode.remote.client.mirrorCommand
import io.github.imrkhn03.cathode.remote.client.positionAt
import io.github.imrkhn03.cathode.remote.client.touchKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Base64

/** What is on, with the controls a player has, the TV's own picture to touch, and what is known about the film. */
@Composable
internal fun Playing(tv: Tv, guest: Boolean) {
    val controller = tv.controller
    val playing by controller.nowPlaying.collectAsStateWithLifecycle()
    var mirror by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val now = playing
        if (now == null) {
            Column(
                Modifier.fillMaxWidth().padding(top = 56.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(84.dp).clip(RoundedCornerShape(26.dp)).background(CathodeColors.Glass), contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.PLAYING, Modifier.size(38.dp), color = CathodeColors.Phosphor)
                }
                Text("Nothing is playing", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Start something on the TV, or send it a link from More. Its controls appear here.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            NowPlayingCard(controller, now)
            Transport(controller, now)
        }
        if (!guest) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mirror, onClick = { mirror = !mirror }, label = { Text("Touch the TV's screen") })
            }
            if (mirror) Mirror(controller)
        }
        if (now != null) About(tv, now)
    }
}

@Composable
private fun NowPlayingCard(controller: RemoteController, now: NowPlaying) {
    val art by produceState<ImageBitmap?>(null, now.artId) {
        value = now.artId?.let {
            (controller.ask(Command.Artwork) as? Reply.Art)?.let { reply -> decode(reply.jpegBase64) }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(96.dp).clip(RoundedCornerShape(14.dp)).background(CathodeColors.Glass), contentAlignment = Alignment.Center) {
            val shown = art
            if (shown != null) {
                Image(shown, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                GlyphIcon(Glyph.PLAYING, Modifier.size(36.dp), color = CathodeColors.IvoryDim)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(now.title ?: "Playing", style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            listOfNotNull(now.artist, now.album).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Transport(controller: RemoteController, now: NowPlaying) {
    fun press(key: RemoteKey) = controller.send(Command.Key(key))
    val receivedAt = remember(now) { SystemClock.elapsedRealtime() }
    var position by remember(now) { mutableLongStateOf(now.positionMs) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(now) {
        while (isActive) {
            position = now.positionAt(receivedAt, SystemClock.elapsedRealtime())
            delay(CLOCK_TICK_MS)
        }
    }
    val duration = now.durationMs?.takeIf { it > 0 }
    if (duration != null) {
        Column {
            Slider(
                value = dragging ?: (position.toFloat() / duration).coerceIn(0f, 1f),
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { controller.send(Command.Seek((it * duration).toLong())) }
                    dragging = null
                },
                enabled = now.canSeek,
                modifier = Modifier.semantics { contentDescription = "Position" },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(clockText(dragging?.let { (it * duration).toLong() } ?: position), style = MaterialTheme.typography.labelMedium)
                Text(clockText(duration), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        if (now.canSkipPrevious) PressKey("Previous", { press(RemoteKey.PREVIOUS) }, size = 52.dp) { GlyphIcon(Glyph.PREVIOUS) }
        PressKey("Back ten seconds", { controller.send(Command.SeekBy(-SKIP_MS)) }, size = 56.dp, repeat = true) { GlyphIcon(Glyph.REWIND) }
        PressKey("Play or pause", { press(RemoteKey.PLAY_PAUSE) }, size = 76.dp, color = CathodeColors.DeepPhosphor) { GlyphIcon(Glyph.PLAY_PAUSE, Modifier.size(30.dp)) }
        PressKey("Forward ten seconds", { controller.send(Command.SeekBy(SKIP_MS)) }, size = 56.dp, repeat = true) { GlyphIcon(Glyph.FORWARD) }
        if (now.canSkipNext) PressKey("Next", { press(RemoteKey.NEXT) }, size = 52.dp) { GlyphIcon(Glyph.NEXT) }
    }
    if (now.canSeek) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (rate in SPEEDS) {
                FilterChip(
                    selected = now.speed == rate,
                    onClick = { controller.send(Command.Speed(rate)) },
                    label = { Text(if (rate == 1f) "1×" else "$rate×".replace(".0×", "×")) },
                )
            }
        }
    }
}

/**
 * The TV's picture, a few times a second, to touch as if it were the phone's own screen. Apps that forbid
 * screenshots, as most streaming players do while a film plays, come through black.
 */
@Composable
private fun Mirror(controller: RemoteController) {
    val pacer = remember { PreviewPacer() }
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(controller) {
        var last: String? = null
        while (isActive) {
            val asked = SystemClock.elapsedRealtime()
            val frame = controller.ask(Command.Preview(PREVIEW_WIDTH)) as? Reply.Frame
            val outcome = when {
                frame == null -> FrameOutcome.FAILED
                frame.jpegBase64 == last -> FrameOutcome.SAME
                else -> FrameOutcome.CHANGED
            }
            if (outcome == FrameOutcome.CHANGED && frame != null) {
                last = frame.jpegBase64
                decode(frame.jpegBase64)?.let { picture = it }
            }
            failed = outcome == FrameOutcome.FAILED
            delay(pacer.delayAfter(outcome, SystemClock.elapsedRealtime() - asked))
        }
    }
    val shown = picture
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(if (shown != null) shown.width.toFloat() / shown.height else TV_ASPECT)
            .clip(RoundedCornerShape(12.dp))
            .background(CathodeColors.Glass)
            .semantics { contentDescription = "The TV's screen" }
            .pointerInput(shown?.width, shown?.height) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var up = down.position
                    var travel = 0f
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        travel += (change.position - change.previousPosition).getDistance()
                        up = change.position
                        change.consume()
                        if (!change.pressed) break
                    }
                    val frame = shown?.let { fitPicture(size.width.toFloat(), size.height.toFloat(), it.width, it.height) } ?: return@awaitEachGesture
                    val heldMs = SystemClock.uptimeMillis() - down.uptimeMillis
                    val kind = touchKind(travel, heldMs, viewConfiguration.touchSlop, viewConfiguration.longPressTimeoutMillis)
                    mirrorCommand(frame, down.position.x, down.position.y, up.x, up.y, kind, heldMs)?.let {
                        controller.send(it)
                        pacer.touched()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (shown != null) {
            Image(shown, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else {
            Text(if (failed) "The TV is not sending its picture" else "Fetching the picture…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun About(tv: Tv, now: NowPlaying) {
    val scope = rememberCoroutineScope()
    val about by produceState<AboutPlaying?>(null, now.title, now.app) {
        value = tv.read("second", "content")?.let(::aboutPlaying)
    }
    var question by rememberSaveable(now.title) { mutableStateOf("") }
    var answer by rememberSaveable(now.title) { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf(false) }
    val known = about ?: return

    SectionTitle("About this")
    known.episode?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    for (line in known.score) Text(line, style = MaterialTheme.typography.titleMedium)
    if (known.cast.isNotEmpty()) {
        Text(known.cast.take(CAST_SHOWN).joinToString(" · ") { if (it.role.isBlank()) it.name else "${it.name} as ${it.role}" })
    }
    for (fact in known.trivia.take(TRIVIA_SHOWN)) Notice(fact)
    if (known.lyrics.isNotEmpty() && known.lyricNow >= 0) {
        Text(known.lyrics[known.lyricNow.coerceAtMost(known.lyrics.lastIndex)], style = MaterialTheme.typography.titleMedium, color = CathodeColors.Phosphor)
    }

    fun ask() {
        val asked = question.trim()
        if (asked.isEmpty() || asking) return
        asking = true
        scope.launch {
            val reply = tv.call("second", "ask", "question" to asked, timeoutMs = ASK_TIMEOUT_MS)
            answer = ((reply as? JsonObject)?.get("answer") as? JsonPrimitive)?.content
            asking = false
        }
    }
    OutlinedTextField(
        value = question,
        onValueChange = { question = it },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        enabled = !asking,
        placeholder = { Text("Ask about what you are watching") },
        supportingText = { Text("Answers avoid spoilers past where you are") },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { ask() }),
    )
    if (asking) Text("Thinking…", color = MaterialTheme.colorScheme.onSurfaceVariant)
    answer?.let { Notice(it, MaterialTheme.colorScheme.onSurface) }
    Spacer(Modifier.height(8.dp))
}

private suspend fun decode(jpegBase64: String): ImageBitmap? = withContext(Dispatchers.Default) {
    try {
        val bytes = Base64.getDecoder().decode(jpegBase64)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    } catch (_: IllegalArgumentException) {
        null
    }
}

private const val CLOCK_TICK_MS = 500L
private const val SKIP_MS = 10_000L
private const val PREVIEW_WIDTH = 640
private const val TV_ASPECT = 16f / 9f
private const val CAST_SHOWN = 4
private const val TRIVIA_SHOWN = 3
private const val ASK_TIMEOUT_MS = 45_000L
private val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
