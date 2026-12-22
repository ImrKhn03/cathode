package io.github.imrkhn03.cathode.stick.input

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Display
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import io.github.imrkhn03.cathode.protocol.RemoteKey
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** Turns remote buttons into focus moves and system actions. It never stores what is on screen. */
class CathodeAccessibilityService : AccessibilityService() {
    private val shotTurn = Mutex()
    private var lastShotAt = 0L

    override fun onServiceConnected() {
        instance = this
        connected.value = true
    }

    override fun onDestroy() {
        instance = null
        connected.value = false
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val owner = event.packageName?.toString() ?: return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            foregroundApp.value = owner.takeIf { it != packageName }
        }
        screenChanges.tryEmit(owner)
    }

    override fun onInterrupt() = Unit

    fun press(key: RemoteKey): Boolean = when (key) {
        RemoteKey.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
        RemoteKey.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
        RemoteKey.RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        RemoteKey.DPAD_UP -> move(View.FOCUS_UP)
        RemoteKey.DPAD_DOWN -> move(View.FOCUS_DOWN)
        RemoteKey.DPAD_LEFT -> move(View.FOCUS_LEFT)
        RemoteKey.DPAD_RIGHT -> move(View.FOCUS_RIGHT)
        RemoteKey.OK -> when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> performGlobalAction(GLOBAL_ACTION_DPAD_CENTER)
            else -> focusedNode()?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
        }
        else -> false
    }

    fun lockScreen(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)

    /** A fallback for when the Cathode keyboard is not the active one. */
    fun replaceText(change: (String) -> String): Boolean {
        val field = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable } ?: return false
        val shown = field.text?.toString().orEmpty().takeUnless { field.isShowingHintText } ?: ""
        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, change(shown))
        }
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
    }

    fun tap(displayId: Int, x: Float, y: Float, long: Boolean): Boolean =
        stroke(displayId, x, y, x, y, if (long) LONG_PRESS_MS else TAP_MS)

    fun stroke(displayId: Int, x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> gesture.setDisplayId(displayId)
            displayId != Display.DEFAULT_DISPLAY -> return false
        }
        return dispatchGesture(gesture.build(), null, null)
    }

    /**
     * Null on Android 10 and older and on a protected screen. Android allows about three screenshots a
     * second across the whole app, so a caller waits its turn.
     */
    suspend fun screenshot(displayId: Int): Bitmap? =
        (grab(displayId, wait = true) { it.copy(Bitmap.Config.ARGB_8888, false) } as? Turn.Done)?.value

    /**
     * The screen shrunk to [width] by [height], as ARGB pixels row by row. It never waits: [Grab.Busy] when
     * it is not yet this caller's turn.
     */
    suspend fun smallScreenshot(displayId: Int, width: Int, height: Int): Grab =
        when (val turn = grab(displayId, wait = false) { shrink(it, width, height) }) {
            is Turn.Done -> Grab.Pixels(turn.value)
            Turn.Busy -> Grab.Busy
            Turn.Failed -> Grab.Unavailable
        }

    private suspend fun <T : Any> grab(displayId: Int, wait: Boolean, read: (Bitmap) -> T?): Turn<T> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return Turn.Failed
        if (wait) shotTurn.lock() else if (!shotTurn.tryLock()) return Turn.Busy
        try {
            val gap = lastShotAt + SHOT_INTERVAL_MS - SystemClock.uptimeMillis()
            if (gap > 0) {
                if (!wait) return Turn.Busy
                delay(gap)
            }
            lastShotAt = SystemClock.uptimeMillis()
            val shot = capture(displayId) ?: return Turn.Failed
            return shot.hardwareBuffer.use { buffer ->
                val bitmap = Bitmap.wrapHardwareBuffer(buffer, shot.colorSpace) ?: return@use Turn.Failed
                withContext(Dispatchers.Default) { read(bitmap) }?.let { Turn.Done(it) } ?: Turn.Failed
            }
        } finally {
            shotTurn.unlock()
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun capture(displayId: Int): ScreenshotResult? = suspendCancellableCoroutine { continuation ->
        takeScreenshot(
            displayId,
            ContextCompat.getMainExecutor(this),
            object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) =
                    continuation.resume(result) { _, value, _ -> value.hardwareBuffer.close() }

                override fun onFailure(errorCode: Int) = continuation.resume(null)
            },
        )
    }

    private fun shrink(screen: Bitmap, width: Int, height: Int): IntArray? {
        val full = screen.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        val small = Bitmap.createScaledBitmap(full, width, height, true)
        full.recycle()
        return IntArray(width * height).also { small.getPixels(it, 0, width, 0, 0, width, height) }.also { small.recycle() }
    }

    fun activeRoot(): AccessibilityNodeInfo? = rootInActiveWindow

    /** The app in front on [displayId]; the TV's own overlays sit above it and are passed over. */
    fun appRoot(displayId: Int): AccessibilityNodeInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return rootInActiveWindow
        return windowsOnAllDisplays.get(displayId).orEmpty()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .maxByOrNull { it.layer }
            ?.root
    }

    private fun move(direction: Int): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return performGlobalAction(dpadAction(direction))
        val next = focusedNode()?.focusSearch(direction) ?: return false
        return next.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun dpadAction(direction: Int): Int = when (direction) {
        View.FOCUS_UP -> GLOBAL_ACTION_DPAD_UP
        View.FOCUS_DOWN -> GLOBAL_ACTION_DPAD_DOWN
        View.FOCUS_LEFT -> GLOBAL_ACTION_DPAD_LEFT
        else -> GLOBAL_ACTION_DPAD_RIGHT
    }

    private fun focusedNode(): AccessibilityNodeInfo? =
        findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: rootInActiveWindow

    companion object {
        private const val TAP_MS = 60L
        private const val LONG_PRESS_MS = 700L

        @Volatile
        var instance: CathodeAccessibilityService? = null
            private set

        val connected = MutableStateFlow(false)
        val foregroundApp = MutableStateFlow<String?>(null)

        /** The package whose screen just changed. Emitted often, so collectors should sample it. */
        val screenChanges = MutableSharedFlow<String>(extraBufferCapacity = 1)
    }
}

/** What a small screenshot gave. */
sealed interface Grab {
    class Pixels(val argb: IntArray) : Grab

    /** Too soon after the last screenshot, or another caller is taking one. */
    data object Busy : Grab

    /** Android cannot capture this screen, for example because it is protected. */
    data object Unavailable : Grab
}

private sealed interface Turn<out T : Any> {
    class Done<T : Any>(val value: T) : Turn<T>

    data object Busy : Turn<Nothing>

    data object Failed : Turn<Nothing>
}

/** Android's limit on screenshots for accessibility services. */
private const val SHOT_INTERVAL_MS = 340L
