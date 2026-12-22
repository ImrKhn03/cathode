package io.github.imrkhn03.cathode.stick.voice

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.graphics.scale
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.input.CathodeAccessibilityService
import io.github.imrkhn03.cathode.voice.AgentDevice
import io.github.imrkhn03.cathode.voice.Bounds
import io.github.imrkhn03.cathode.voice.Direction
import io.github.imrkhn03.cathode.voice.LocatedNode
import io.github.imrkhn03.cathode.voice.ScreenSnapshot
import io.github.imrkhn03.cathode.voice.UiNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** The app on the TV as the assistant sees and works it, through the accessibility service. Nothing is kept. */
internal class StickAgentDevice(private val runtime: StickRuntime) : AgentDevice {
    private val service: CathodeAccessibilityService? get() = CathodeAccessibilityService.instance

    private val displayId: Int get() = runtime.displays.targetDisplayId()

    val ready: Boolean get() = service != null

    override suspend fun screen(): ScreenSnapshot {
        val service = service ?: return ScreenSnapshot("", UiNode())
        val root = withContext(Dispatchers.Default) { service.appRoot(displayId) }
        val tree = withContext(Dispatchers.Default) { root?.let { Walk().node(it, 0) } } ?: UiNode()
        val picture = service.screenshot(displayId)?.let { withContext(Dispatchers.Default) { jpeg(it) } }
        return ScreenSnapshot(root?.packageName?.toString().orEmpty(), tree, picture)
    }

    override suspend fun click(target: LocatedNode): Boolean = withContext(Dispatchers.Default) {
        val node = locate(target) ?: return@withContext false
        val clickable = generateSequence(node) { it.parent }.firstOrNull { it.isClickable }
        if (clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return@withContext true
        val box = target.node.bounds
        service?.tap(displayId, (box.left + box.right) / 2f, (box.top + box.bottom) / 2f, long = false) ?: false
    }

    override suspend fun type(target: LocatedNode, text: String, submit: Boolean): Boolean = withContext(Dispatchers.Default) {
        val node = locate(target) ?: return@withContext false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return@withContext false
        !submit || submit(node)
    }

    override suspend fun scroll(target: LocatedNode?, direction: Direction): Boolean = withContext(Dispatchers.Default) {
        val node = target?.let { locate(it) } ?: firstScrollable() ?: return@withContext false
        val forward = direction == Direction.DOWN || direction == Direction.RIGHT
        node.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }

    override suspend fun back(): Boolean = withContext(Dispatchers.Main) { service?.press(RemoteKey.BACK) ?: false }

    /** Presses the first thing on screen whose words contain any of [labels], such as a Skip intro button. */
    suspend fun pressLabelled(labels: List<String>): String? = withContext(Dispatchers.Default) {
        val root = service?.appRoot(displayId) ?: return@withContext null
        val wanted = labels.map { it.lowercase() }
        val hit = everyNode(root).firstOrNull { node ->
            val words = listOfNotNull(node.text, node.contentDescription).joinToString(" ").lowercase()
            words.isNotBlank() && wanted.any { it in words } && node.isVisibleToUser
        } ?: return@withContext null
        val clickable = generateSequence(hit) { it.parent }.firstOrNull { it.isClickable } ?: return@withContext null
        if (clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) (hit.text ?: hit.contentDescription).toString() else null
    }

    /** The words on screen in reading order, for answering "what's this?" without a picture. */
    suspend fun visibleText(limit: Int = 60): List<String> = withContext(Dispatchers.Default) {
        val root = service?.appRoot(displayId) ?: return@withContext emptyList()
        everyNode(root)
            .filter { it.isVisibleToUser }
            .mapNotNull { (it.text ?: it.contentDescription)?.toString()?.trim()?.takeIf(String::isNotEmpty) }
            .distinct()
            .take(limit)
            .toList()
    }

    private fun submit(node: AccessibilityNodeInfo): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    /** The node at [target]'s path, but only while it is still the node the assistant saw there. */
    private fun locate(target: LocatedNode): AccessibilityNodeInfo? {
        var node = service?.appRoot(displayId) ?: return null
        for (index in target.path) node = node.getChild(index) ?: return null
        val same = node.className?.toString() == target.node.className &&
            (target.node.text == null || node.text?.toString() == target.node.text)
        return node.takeIf { same }
    }

    private fun firstScrollable(): AccessibilityNodeInfo? =
        service?.appRoot(displayId)?.let { root -> everyNode(root).firstOrNull { it.isScrollable } }

    private fun everyNode(root: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        val queue = ArrayDeque(listOf(root))
        var seen = 0
        while (queue.isNotEmpty() && seen < MAX_NODES) {
            val node = queue.removeFirst()
            seen++
            yield(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
        }
    }

    /** Keeps every child in place, so a path of child positions leads back to the same node. */
    private class Walk {
        private var count = 0

        fun node(info: AccessibilityNodeInfo, depth: Int): UiNode {
            count++
            val box = Rect().also(info::getBoundsInScreen)
            val children = if (depth >= MAX_DEPTH) {
                emptyList()
            } else {
                buildList {
                    for (i in 0 until info.childCount) {
                        if (count >= MAX_NODES) break
                        add(info.getChild(i)?.let { node(it, depth + 1) } ?: UiNode())
                    }
                }
            }
            return UiNode(
                text = info.text?.toString()?.take(MAX_TEXT),
                contentDescription = info.contentDescription?.toString()?.take(MAX_TEXT),
                viewId = info.viewIdResourceName,
                className = info.className?.toString(),
                clickable = info.isClickable,
                editable = info.isEditable,
                scrollable = info.isScrollable,
                checkable = info.isCheckable,
                bounds = Bounds(box.left, box.top, box.right, box.bottom),
                children = children,
            )
        }
    }

    private fun jpeg(picture: Bitmap): String {
        val small = if (picture.width > MAX_WIDTH) picture.scale(MAX_WIDTH, picture.height * MAX_WIDTH / picture.width) else picture
        val bytes = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()
        if (small !== picture) small.recycle()
        picture.recycle()
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private companion object {
        const val MAX_NODES = 600
        const val MAX_DEPTH = 40
        const val MAX_TEXT = 200
        const val MAX_WIDTH = 960
        const val JPEG_QUALITY = 70
    }
}
