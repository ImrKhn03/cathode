package io.github.imrkhn03.cathode.remote

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.remote.client.PointerCoalescer
import io.github.imrkhn03.cathode.remote.client.SwipeStepper
import io.github.imrkhn03.cathode.remote.client.TouchKind
import io.github.imrkhn03.cathode.remote.client.edgeKey
import io.github.imrkhn03.cathode.remote.client.pointerFraction
import io.github.imrkhn03.cathode.remote.client.touchKind
import kotlinx.coroutines.withTimeoutOrNull

@Composable
private fun PadSurface(description: String, hint: String, modifier: Modifier, gestures: Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(28.dp))
            .background(CathodeColors.Glass)
            .border(1.dp, CathodeColors.IvoryFaint, RoundedCornerShape(28.dp))
            .semantics { contentDescription = description }
            .then(gestures),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Text(
            hint,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * A laptop-style touchpad for the TV's cursor. One finger moves it, a tap clicks, a long press holds, and two
 * fingers scroll whatever is under the cursor.
 */
@Composable
internal fun Touchpad(send: (Command) -> Unit, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    val out by rememberUpdatedState(send)
    PadSurface(
        description = "Touchpad",
        hint = "Slide to move the cursor · tap to click · hold to long press · two fingers to scroll",
        modifier = modifier,
        gestures = Modifier.pointerInput(Unit) {
            val moves = PointerCoalescer()
            awaitEachGesture {
                val down = awaitFirstDown()
                var travel = 0f
                var fingers = 1
                var scrolled = Offset.Zero
                while (true) {
                    val event = awaitPointerEvent()
                    val touching = event.changes.filter { it.pressed }
                    if (touching.isEmpty()) break
                    fingers = maxOf(fingers, touching.size)
                    val moved = touching.fold(Offset.Zero) { sum, change -> sum + (change.position - change.previousPosition) } / touching.size.toFloat()
                    travel += moved.getDistance()
                    if (fingers > 1) {
                        scrolled += moved
                    } else {
                        moves.add(pointerFraction(moved.x, size.width.toFloat(), SENSITIVITY), pointerFraction(moved.y, size.width.toFloat(), SENSITIVITY))
                        moves.take(SystemClock.uptimeMillis())?.let(out)
                    }
                    event.changes.forEach { it.consume() }
                }
                moves.flush()?.let(out)
                val heldMs = SystemClock.uptimeMillis() - down.uptimeMillis
                when {
                    fingers > 1 -> if (scrolled.getDistance() > viewConfiguration.touchSlop) {
                        out(Command.Scroll(pointerFraction(scrolled.x, size.width.toFloat()), pointerFraction(scrolled.y, size.width.toFloat())))
                    }
                    else -> when (touchKind(travel, heldMs, viewConfiguration.touchSlop, viewConfiguration.longPressTimeoutMillis)) {
                        TouchKind.TAP -> {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            out(Command.Click())
                        }
                        TouchKind.LONG_PRESS -> {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            out(Command.Click(long = true))
                        }
                        TouchKind.DRAG -> Unit
                    }
                }
            }
        },
    )
}

/**
 * Swipes become arrow keys, one for each stretch the finger covers, and a tap is OK. Resting the finger at an
 * edge keeps that arrow repeating, for long lists.
 */
@Composable
internal fun SwipePad(send: (Command) -> Unit, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    val out by rememberUpdatedState(send)
    PadSurface(
        description = "Swipe pad",
        hint = "Swipe to move · tap for OK · hold for options · rest at an edge to keep going",
        modifier = modifier,
        gestures = Modifier.pointerInput(Unit) {
            val stepper = SwipeStepper(STEP.toPx())
            awaitEachGesture {
                val down = awaitFirstDown()
                stepper.reset()
                var travel = 0f
                var at = down.position
                while (true) {
                    val resting = edgeKey(at.x, at.y, size.width.toFloat(), size.height.toFloat(), EDGE.toPx()).takeIf { travel > viewConfiguration.touchSlop }
                    val event = if (resting == null) awaitPointerEvent() else withTimeoutOrNull(EDGE_REPEAT_MS) { awaitPointerEvent() }
                    if (event == null) {
                        out(Command.Key(resting!!))
                        continue
                    }
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    val moved = change.position - change.previousPosition
                    travel += moved.getDistance()
                    at = change.position
                    stepper.drag(moved.x, moved.y).forEach { key ->
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        out(Command.Key(key))
                    }
                    change.consume()
                }
                val heldMs = SystemClock.uptimeMillis() - down.uptimeMillis
                when (touchKind(travel, heldMs, viewConfiguration.touchSlop, viewConfiguration.longPressTimeoutMillis)) {
                    TouchKind.TAP -> {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        out(Command.Key(RemoteKey.OK))
                    }
                    TouchKind.LONG_PRESS -> {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        out(Command.Key(RemoteKey.OK, long = true))
                    }
                    TouchKind.DRAG -> Unit
                }
            }
        },
    )
}

private const val SENSITIVITY = 1.4f
private const val EDGE_REPEAT_MS = 160L
private val STEP = 56.dp
private val EDGE = 28.dp
