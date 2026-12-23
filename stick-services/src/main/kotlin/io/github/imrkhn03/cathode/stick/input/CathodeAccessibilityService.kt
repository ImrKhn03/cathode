package io.github.imrkhn03.cathode.stick.input

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.stick.core.Scrollable
import io.github.imrkhn03.cathode.stick.core.pageDrag
import io.github.imrkhn03.cathode.stick.core.pageScroll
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
    private val settle = Handler(Looper.getMainLooper())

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

    /** [displayId] is the screen the TV is shown on. */
    fun press(key: RemoteKey, displayId: Int = Display.DEFAULT_DISPLAY): Boolean = when (key) {
        RemoteKey.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
        RemoteKey.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
        RemoteKey.RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        RemoteKey.DPAD_UP -> upOrDown(View.FOCUS_UP, displayId)
        RemoteKey.DPAD_DOWN -> upOrDown(View.FOCUS_DOWN, displayId)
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

    /**
     * Phone apps scroll under a finger and often leave the rest of a page out of the arrows' reach. When up
     * or down moved the selection nowhere, the page is scrolled that way instead.
     */
    private fun upOrDown(direction: Int, displayId: Int): Boolean {
        val before = selection()
        val sent = move(direction)
        settle.postDelayed({ if (selection() == before) scrollPage(direction == View.FOCUS_DOWN, displayId) }, SETTLE_MS)
        return sent
    }

    private fun selection(): Rect? = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { Rect().also(it::getBoundsInScreen) }

    private fun scrollPage(down: Boolean, displayId: Int) {
        val root = appRoot(displayId)?.takeIf { it.packageName != packageName } ?: return
        val lists = scrollLists(root)
        val list = pageScroll(down, lists.map { it.second })?.let { lists[it].first } ?: return
        val bounds = Rect().also(list::getBoundsInScreen)
        val (from, to) = pageDrag(down, bounds.top, bounds.bottom)
        val dragged = drag(displayId, bounds.exactCenterX(), from, bounds.exactCenterX(), to)
        Log.d(TAG, "Arrows: nothing more to select, dragged the page from $from to $to: $dragged")
    }

    /** The finger rests where it stops before lifting, so the page does not coast on. */
    /** A finger drag that stops before it lifts, so what was dragged stays put instead of coasting on. */
    fun drag(displayId: Int, x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = DRAG_MS): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && displayId != Display.DEFAULT_DISPLAY) return false
        val move = GestureDescription.StrokeDescription(line(x1, y1, x2, y2), 0, durationMs, true)
        val rest = move.continueStroke(line(x2, y2, x2, y2 + 1), 0, REST_MS, false)
        val lift = object : GestureResultCallback() {
            override fun onCompleted(gesture: GestureDescription) {
                dispatchGesture(gestureOn(displayId, rest), null, null)
            }
        }
        return dispatchGesture(gestureOn(displayId, move), lift, null)
    }

    private fun line(x1: Float, y1: Float, x2: Float, y2: Float) = Path().apply {
        moveTo(x1, y1)
        lineTo(x2, y2)
    }

    private fun gestureOn(displayId: Int, stroke: GestureDescription.StrokeDescription): GestureDescription {
        val gesture = GestureDescription.Builder().addStroke(stroke)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) gesture.setDisplayId(displayId)
        return gesture.build()
    }

    private fun scrollLists(root: AccessibilityNodeInfo): List<Pair<AccessibilityNodeInfo, Scrollable>> {
        val found = mutableListOf<Pair<AccessibilityNodeInfo, Scrollable>>()
        val queue = ArrayDeque(listOf(root))
        var seen = 0
        while (queue.isNotEmpty() && seen++ < MAX_NODES) {
            val node = queue.removeFirst()
            if (node.isScrollable && node.isVisibleToUser) {
                val can = node.actionList
                val bounds = Rect().also(node::getBoundsInScreen)
                found += node to Scrollable(
                    area = bounds.width().toLong() * bounds.height(),
                    down = AccessibilityAction.ACTION_SCROLL_DOWN in can,
                    up = AccessibilityAction.ACTION_SCROLL_UP in can,
                    forward = AccessibilityAction.ACTION_SCROLL_FORWARD in can,
                    backward = AccessibilityAction.ACTION_SCROLL_BACKWARD in can,
                    sideways = AccessibilityAction.ACTION_SCROLL_LEFT in can || AccessibilityAction.ACTION_SCROLL_RIGHT in can,
                )
            }
            for (child in 0 until node.childCount) node.getChild(child)?.let(queue::addLast)
        }
        return found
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
        private const val TAG = "Cathode"
        private const val SETTLE_MS = 220L
        private const val DRAG_MS = 180L
        private const val REST_MS = 90L
        private const val MAX_NODES = 600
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
