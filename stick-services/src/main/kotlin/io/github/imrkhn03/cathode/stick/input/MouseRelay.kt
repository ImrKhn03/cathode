package io.github.imrkhn03.cathode.stick.input

import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.Cursor
import io.github.imrkhn03.cathode.stick.core.MouseAct
import io.github.imrkhn03.cathode.stick.core.MousePress
import io.github.imrkhn03.cathode.stick.core.ShellRequest
import io.github.imrkhn03.cathode.stick.core.latestMoves
import io.github.imrkhn03.cathode.stick.core.mousePress
import io.github.imrkhn03.cathode.stick.core.mouseScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Passes a paired mouse on to the TV. Android keeps a mouse's pointer on the phone's own panel, so its
 * movement, buttons and wheel arrive at the black guard there and nothing shows on the monitor. With the
 * shell running they are played on the TV's display as real mouse events, so hovering, the wheel and
 * dragging work as they do on a computer; without it the left button and the wheel are imitated with
 * finger strokes. The right button is Back and the middle one Home, as on an Android TV box. Main thread
 * only.
 */
internal class MouseRelay(private val runtime: StickRuntime, private val scope: CoroutineScope) {
    private var lastX = Float.NaN
    private var lastY = Float.NaN
    private var pressedAt: Cursor? = null
    private var pressedButtons = 0
    private var held = false
    private var refused = false
    private var played: Boolean? = null
    private val outbox = Channel<ShellRequest.Mouse>(Channel.UNLIMITED)
    private val real get() = !refused && runtime.shell.client.connected.value

    init {
        scope.launch { deliver() }
    }
    private var wheelX = 0f
    private var wheelY = 0f
    private var wheeling: Job? = null

    /** False for anything that is not a mouse, a finger on the panel for one, which the guard ignores. */
    fun relay(event: MotionEvent, panel: View): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_MOUSE)) return false
        follow(event, panel)
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_ENTER -> if (real) post(MouseAct.HOVER)
            MotionEvent.ACTION_DOWN -> {
                pressedAt = runtime.pointer.at
                pressedButtons = event.buttonState
                held = real && pressedButtons and OTHER_BUTTONS == 0
                if (held) post(MouseAct.PRESS)
            }
            MotionEvent.ACTION_MOVE -> if (held) post(MouseAct.DRAG)
            MotionEvent.ACTION_UP -> release(event.eventTime - event.downTime)
            MotionEvent.ACTION_CANCEL -> {
                pressedAt = null
                letGo()
            }
            MotionEvent.ACTION_SCROLL -> {
                val right = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
                val up = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if (real) post(MouseAct.SCROLL, right, up) else wheel(right, up)
            }
        }
        return true
    }

    private fun post(act: MouseAct, across: Float = 0f, up: Float = 0f) {
        val (x, y) = runtime.pointer.pixels() ?: return
        outbox.trySend(ShellRequest.Mouse(runtime.displays.targetDisplayId(), act, x, y, across, up))
    }

    private fun letGo() {
        if (held) post(MouseAct.RELEASE)
        held = false
    }

    private suspend fun deliver() {
        for (first in outbox) {
            val queued = buildList {
                add(first)
                while (true) add(outbox.tryReceive().getOrNull() ?: break)
            }
            for (request in latestMoves(queued)) {
                val reply = runtime.shell.client.send(request) ?: continue
                if (reply.ok == played) continue
                played = reply.ok
                refused = !reply.ok
                Log.i(TAG, if (reply.ok) "Mouse: the shell plays real mouse events" else "Mouse: the shell cannot play mouse events (${reply.detail}); using finger strokes")
            }
        }
    }

    private fun follow(event: MotionEvent, panel: View) {
        val aspect = aspect()
        if (aspect != null && panel.width > 0 && panel.height > 0 && !lastX.isNaN()) {
            val scale = mouseScale(panel.width, panel.height, aspect)
            val dx = (event.rawX - lastX) * scale
            val dy = (event.rawY - lastY) * scale
            if (dx != 0f || dy != 0f) runtime.pointer.move(dx, dy, fromMouse = true)
        }
        lastX = event.rawX
        lastY = event.rawY
    }

    private fun release(heldMs: Long) {
        val from = pressedAt ?: return
        pressedAt = null
        val aspect = aspect() ?: return
        val pointer = runtime.pointer
        when {
            pressedButtons and MotionEvent.BUTTON_SECONDARY != 0 -> key(RemoteKey.BACK)
            pressedButtons and MotionEvent.BUTTON_TERTIARY != 0 -> key(RemoteKey.HOME)
            held -> letGo()
            else -> {
                val press = mousePress(heldMs, from, pointer.at, aspect)
                val sent = when (press) {
                    MousePress.CLICK -> pointer.click(long = false)
                    MousePress.LONG_PRESS -> pointer.click(long = true)
                    MousePress.DRAG -> pointer.dragFrom(from, heldMs.coerceIn(MIN_DRAG_MS, MAX_DRAG_MS))
                }
                Log.d(TAG, "Mouse: $press at ${pointer.at}, sent $sent")
            }
        }
    }

    private fun key(key: RemoteKey) {
        Log.d(TAG, "Mouse: $key")
        scope.launch { runtime.device.key(key, long = false) }
    }

    /** A new gesture cancels the one in flight, so notches that arrive during a scroll go out together after it. */
    private fun wheel(right: Float, up: Float) {
        wheelX -= right * WHEEL_STEP
        wheelY += up * WHEEL_STEP
        if (wheeling?.isActive == true) return
        wheeling = scope.launch {
            while (wheelX != 0f || wheelY != 0f) {
                val dx = wheelX
                val dy = wheelY
                wheelX = 0f
                wheelY = 0f
                runtime.pointer.wheel(dx, dy)
                delay(WHEEL_GAP_MS)
            }
        }
    }

    private fun aspect(): Float? {
        val size = runtime.displays.targetSize()
        return if (size.width == 0 || size.height == 0) null else size.width.toFloat() / size.height
    }

    private companion object {
        const val TAG = "Cathode"
        const val OTHER_BUTTONS = MotionEvent.BUTTON_SECONDARY or MotionEvent.BUTTON_TERTIARY
        const val WHEEL_STEP = 0.06f
        const val WHEEL_GAP_MS = 300L
        const val MIN_DRAG_MS = 120L
        const val MAX_DRAG_MS = 1_500L
    }
}
