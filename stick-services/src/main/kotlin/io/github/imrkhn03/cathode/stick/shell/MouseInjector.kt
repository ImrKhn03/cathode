package io.github.imrkhn03.cathode.stick.shell

import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import io.github.imrkhn03.cathode.stick.core.MouseAct
import io.github.imrkhn03.cathode.stick.core.ShellRequest
import io.github.imrkhn03.cathode.stick.core.mouseMotions

/**
 * Plays mouse events on a display through Android's input manager, which only the shell and the system may
 * ask. The app has no public way to do this, so the hidden methods are looked up by name; Android 14 moved
 * the manager to a new class.
 */
internal class MouseInjector {
    private val manager: Any = managerClass().getDeclaredMethod("getInstance").invoke(null)!!
    private val inject = manager.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
    private val setDisplayId = InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
    private val setActionButton = MotionEvent::class.java.getMethod("setActionButton", Int::class.javaPrimitiveType)
    private var pressedAt = 0L

    fun play(request: ShellRequest.Mouse): Boolean {
        val now = SystemClock.uptimeMillis()
        if (request.act == MouseAct.PRESS) pressedAt = now
        val properties = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_MOUSE
            },
        )
        return mouseMotions(request.act).all { motion ->
            val coords = arrayOf(
                MotionEvent.PointerCoords().apply {
                    x = request.x
                    y = request.y
                    pressure = if (motion.buttons != 0) 1f else 0f
                    size = 1f
                    setAxisValue(MotionEvent.AXIS_HSCROLL, request.across)
                    setAxisValue(MotionEvent.AXIS_VSCROLL, request.up)
                },
            )
            val event = MotionEvent.obtain(
                pressedAt, now, motion.action, 1, properties, coords, 0, motion.buttons, 1f, 1f,
                DEVICE_ID, 0, InputDevice.SOURCE_MOUSE, 0,
            )
            setDisplayId.invoke(event, request.displayId)
            if (motion.actionButton != 0) setActionButton.invoke(event, motion.actionButton)
            val accepted = inject.invoke(manager, event, WITHOUT_WAITING) as Boolean
            event.recycle()
            accepted
        }
    }

    private fun managerClass(): Class<*> = try {
        Class.forName("android.hardware.input.InputManagerGlobal")
    } catch (_: ClassNotFoundException) {
        Class.forName("android.hardware.input.InputManager")
    }

    private companion object {
        const val DEVICE_ID = 0
        const val WITHOUT_WAITING = 0
    }
}
