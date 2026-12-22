package io.github.imrkhn03.cathode.remote

import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.remote.client.CallResult
import io.github.imrkhn03.cathode.remote.client.PadState
import io.github.imrkhn03.cathode.remote.client.stickPosition
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * A game controller on the phone, held sideways. The TV sees it as a real gamepad, so any game that takes
 * one works. It needs the TV's shell helper, which the TV says when it is missing.
 */
@Composable
internal fun Gamepad(tv: Tv, onClose: () -> Unit) {
    val activity = LocalActivity.current
    var slot by rememberSaveable { mutableIntStateOf(1) }
    var state by remember { mutableStateOf(PadState()) }
    var problem by remember { mutableStateOf<String?>(null) }

    BackHandler(onBack = onClose)
    DisposableEffect(activity) {
        val before = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { if (before != null) activity.requestedOrientation = before }
    }
    LaunchedEffect(tv, slot) {
        var sent: PadState? = null
        try {
            while (isActive) {
                val current = state
                if (current != sent || problem != null) {
                    problem = when (val result = tv.controller.call("shell", "gamepad", json("slot" to slot, "state" to current.toJson()))) {
                        is CallResult.Ok -> null
                        is CallResult.Refused -> result.message
                        CallResult.Unreachable -> "The TV did not answer"
                    }
                    sent = current
                }
                delay(if (problem == null) REPORT_MS else RETRY_MS)
            }
        } finally {
            withContext(NonCancellable) { tv.controller.call("shell", "gamepad.close", json("slot" to slot)) }
        }
    }

    fun button(name: String, down: Boolean) {
        state = state.copy(buttons = if (down) state.buttons + name else state.buttons - name)
    }

    Box(Modifier.fillMaxSize().background(CathodeColors.TubeBlack).safeDrawingPadding().padding(horizontal = 20.dp, vertical = 10.dp)) {
        Row(Modifier.align(Alignment.TopCenter), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("Done") }
            for (player in 1..PLAYERS) {
                FilterChip(selected = slot == player, onClick = { slot = player }, label = { Text("P$player") })
            }
        }
        problem?.let {
            Text(
                it,
                Modifier.align(Alignment.TopCenter).padding(top = 60.dp).widthIn(max = 420.dp),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                maxLines = 3,
            )
        }

        Row(Modifier.align(Alignment.TopStart), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Shoulder("L2") { state = state.copy(leftTrigger = if (it) 1f else 0f) }
            Shoulder("L1") { button("L1", it) }
        }
        Row(Modifier.align(Alignment.TopEnd), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Shoulder("R1") { button("R1", it) }
            Shoulder("R2") { state = state.copy(rightTrigger = if (it) 1f else 0f) }
        }

        Row(Modifier.align(Alignment.BottomStart), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.Bottom) {
            Stick("Left stick", onPress = { button("L3", it) }) { x, y -> state = state.copy(leftX = x, leftY = y) }
            Cross(::button)
        }
        Row(Modifier.align(Alignment.BottomEnd), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.Bottom) {
            Stick("Right stick", onPress = { button("R3", it) }) { x, y -> state = state.copy(rightX = x, rightY = y) }
            Diamond(::button)
        }
        Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Pill("Select") { button("SELECT", it) }
            Pill("Home") { button("HOME", it) }
            Pill("Start") { button("START", it) }
        }
    }
}

/** A control that is down for as long as a finger rests on it. */
@Composable
private fun Hold(name: String, onHeld: (Boolean) -> Unit, modifier: Modifier, content: @Composable BoxScope.(held: Boolean) -> Unit) {
    val haptics = LocalHapticFeedback.current
    val held by rememberUpdatedState(onHeld)
    var down by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { if (down) held(false) } }
    Box(
        modifier
            .semantics { contentDescription = name }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    down = true
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    held(true)
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                        if (event.changes.none { it.pressed }) break
                    }
                    down = false
                    held(false)
                }
            },
        contentAlignment = Alignment.Center,
    ) { content(down) }
}

@Composable
private fun Round(
    name: String,
    size: Dp,
    tint: Color,
    modifier: Modifier = Modifier,
    glyph: Glyph? = null,
    onHeld: (Boolean) -> Unit,
) {
    Hold(name, onHeld, modifier.size(size).clip(CircleShape)) { held ->
        val ink = if (held) CathodeColors.TubeBlack else CathodeColors.Ivory
        Box(Modifier.fillMaxSize().background(if (held) tint else CathodeColors.Glass, CircleShape).border(2.dp, tint, CircleShape), contentAlignment = Alignment.Center) {
            if (glyph != null) GlyphIcon(glyph, color = ink) else Text(name, style = MaterialTheme.typography.titleMedium, color = ink)
        }
    }
}

@Composable
private fun Shoulder(label: String, onHeld: (Boolean) -> Unit) {
    Hold(label, onHeld, Modifier.width(84.dp).clip(RoundedCornerShape(16.dp))) { held ->
        Box(Modifier.background(if (held) CathodeColors.Phosphor else CathodeColors.Glass).padding(horizontal = 26.dp, vertical = 14.dp)) {
            Text(label, style = MaterialTheme.typography.titleSmall, color = if (held) CathodeColors.TubeBlack else CathodeColors.Ivory)
        }
    }
}

@Composable
private fun Pill(label: String, onHeld: (Boolean) -> Unit) {
    Hold(label, onHeld, Modifier.clip(RoundedCornerShape(50))) { held ->
        Box(Modifier.background(if (held) CathodeColors.Phosphor else CathodeColors.Glass).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = if (held) CathodeColors.TubeBlack else CathodeColors.IvoryDim)
        }
    }
}

@Composable
private fun Diamond(button: (String, Boolean) -> Unit) {
    Box(Modifier.size(FACE * 3)) {
        Round("Y", FACE, CathodeColors.Amber, Modifier.align(Alignment.TopCenter)) { button("Y", it) }
        Round("X", FACE, CathodeColors.Phosphor, Modifier.align(Alignment.CenterStart)) { button("X", it) }
        Round("B", FACE, CathodeColors.Red, Modifier.align(Alignment.CenterEnd)) { button("B", it) }
        Round("A", FACE, CathodeColors.Ivory, Modifier.align(Alignment.BottomCenter)) { button("A", it) }
    }
}

@Composable
private fun Cross(button: (String, Boolean) -> Unit) {
    Box(Modifier.size(ARROW * 3)) {
        Round("Up", ARROW, CathodeColors.IvoryDim, Modifier.align(Alignment.TopCenter), Glyph.UP) { button("UP", it) }
        Round("Left", ARROW, CathodeColors.IvoryDim, Modifier.align(Alignment.CenterStart), Glyph.LEFT) { button("LEFT", it) }
        Round("Right", ARROW, CathodeColors.IvoryDim, Modifier.align(Alignment.CenterEnd), Glyph.RIGHT) { button("RIGHT", it) }
        Round("Down", ARROW, CathodeColors.IvoryDim, Modifier.align(Alignment.BottomCenter), Glyph.DOWN) { button("DOWN", it) }
    }
}

/** A thumb stick: drag from anywhere inside it. A quick tap without moving clicks the stick in. */
@Composable
private fun Stick(name: String, onPress: (Boolean) -> Unit, onMove: (Float, Float) -> Unit) {
    val move by rememberUpdatedState(onMove)
    val press by rememberUpdatedState(onPress)
    var thumb by remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(Unit) { onDispose { move(0f, 0f) } }
    Box(
        Modifier
            .size(STICK)
            .background(CathodeColors.Glass, CircleShape)
            .border(1.dp, CathodeColors.IvoryFaint, CircleShape)
            .semantics { contentDescription = name }
            .pointerInput(Unit) {
                val radius = size.width / 2f
                val centre = Offset(radius, radius)
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    var travelled = 0f
                    var last = down.position
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                        travelled += (change.position - last).getDistance()
                        last = change.position
                        val (x, y) = stickPosition(last.x - centre.x, last.y - centre.y, radius)
                        thumb = Offset(x, y)
                        move(x, y)
                    }
                    thumb = Offset.Zero
                    move(0f, 0f)
                    if (travelled < viewConfiguration.touchSlop) {
                        press(true)
                        press(false)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .offset { IntOffset((thumb.x * THUMB_TRAVEL.toPx()).roundToInt(), (thumb.y * THUMB_TRAVEL.toPx()).roundToInt()) }
                .size(STICK / 2.4f)
                .background(CathodeColors.GlassRaised, CircleShape)
                .border(2.dp, CathodeColors.Phosphor, CircleShape),
        )
    }
}

private const val PLAYERS = 4
private const val REPORT_MS = 16L
private const val RETRY_MS = 1_500L
private val FACE = 58.dp
private val ARROW = 48.dp
private val STICK = 132.dp
private val THUMB_TRAVEL = 36.dp
