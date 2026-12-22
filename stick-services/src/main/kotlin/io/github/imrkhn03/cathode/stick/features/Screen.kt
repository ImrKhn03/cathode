package io.github.imrkhn03.cathode.stick.features

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import io.github.imrkhn03.cathode.adapters.Bounds as AdapterBounds
import io.github.imrkhn03.cathode.adapters.UiNode as AdapterNode
import io.github.imrkhn03.cathode.adapters.UiSnapshot
import io.github.imrkhn03.cathode.stick.core.Box
import io.github.imrkhn03.cathode.stick.input.CathodeAccessibilityService
import io.github.imrkhn03.cathode.voice.Bounds as AgentBounds
import io.github.imrkhn03.cathode.voice.ScreenSnapshot
import io.github.imrkhn03.cathode.voice.UiNode as AgentNode

/** One element of the window on screen, with the live handle needed to act on exactly that element. */
internal class SeenNode(
    val info: AccessibilityNodeInfo,
    val text: String?,
    val description: String?,
    val viewId: String?,
    val className: String?,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checkable: Boolean,
    val box: Box,
    val children: List<SeenNode>,
) {
    val labelled: Boolean get() = !viewId.isNullOrBlank() || !description.isNullOrBlank() || !text.isNullOrBlank()

    fun subtree(): Sequence<SeenNode> = sequenceOf(this) + children.asSequence().flatMap { it.subtree() }

    fun forAdapters(): AdapterNode = AdapterNode(
        text = text,
        contentDescription = description,
        viewId = viewId,
        className = className,
        clickable = clickable,
        bounds = AdapterBounds(box.left, box.top, box.right, box.bottom),
        children = children.map { it.forAdapters() },
    )

    fun forAgent(): AgentNode = AgentNode(
        text = text,
        contentDescription = description,
        viewId = viewId,
        className = className,
        clickable = clickable,
        editable = editable,
        scrollable = scrollable,
        checkable = checkable,
        bounds = AgentBounds(box.left, box.top, box.right, box.bottom),
        children = children.map { it.forAgent() },
    )
}

internal class SeenScreen(val packageName: String, val root: SeenNode) {
    fun at(path: List<Int>): SeenNode? = path.fold<Int, SeenNode?>(root) { node, index -> node?.children?.getOrNull(index) }

    fun all(): Sequence<SeenNode> = root.subtree()

    fun forAdapters(): UiSnapshot = UiSnapshot(packageName, root.forAdapters())

    fun forAgent(jpegBase64: String?): ScreenSnapshot = ScreenSnapshot(packageName, root.forAgent(), jpegBase64)

    fun texts(limit: Int): List<String> =
        all().flatMap { sequenceOf(it.text, it.description) }
            .filterNotNull()
            .map { it.trim().take(MAX_TEXT) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(limit)
            .toList()

    /** What a touch at this point lands on: the smallest pressable element under it. */
    fun pressedAt(x: Int, y: Int): SeenNode? =
        all().filter { it.clickable && it.box.contains(x, y) }.minByOrNull { it.box.area }

    fun mainScrollable(): SeenNode? = all().filter { it.scrollable }.maxByOrNull { it.box.area }

    private companion object {
        const val MAX_TEXT = 160
    }
}

/** Reads the active window through the accessibility service. Safe to call from any thread. */
internal object ScreenReader {
    private const val MAX_NODES = 1_500
    private const val MAX_DEPTH = 60

    fun read(): SeenScreen? {
        val root = CathodeAccessibilityService.instance?.activeRoot() ?: return null
        val packageName = root.packageName?.toString() ?: return null
        val budget = intArrayOf(MAX_NODES)
        return SeenScreen(packageName, see(root, budget, 0))
    }

    fun focused(): AccessibilityNodeInfo? =
        CathodeAccessibilityService.instance?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)

    private fun see(info: AccessibilityNodeInfo, budget: IntArray, depth: Int): SeenNode {
        budget[0]--
        val rect = Rect().also(info::getBoundsInScreen)
        val children = buildList {
            if (depth < MAX_DEPTH) {
                for (index in 0 until info.childCount) {
                    if (budget[0] <= 0) break
                    val child = info.getChild(index) ?: continue
                    if (child.isVisibleToUser) add(see(child, budget, depth + 1))
                }
            }
        }
        return SeenNode(
            info = info,
            text = info.text?.toString().takeUnless { info.isPassword },
            description = info.contentDescription?.toString(),
            viewId = info.viewIdResourceName,
            className = info.className?.toString(),
            clickable = info.isClickable,
            editable = info.isEditable,
            scrollable = info.isScrollable,
            checkable = info.isCheckable,
            box = Box(rect.left, rect.top, rect.right, rect.bottom),
            children = children,
        )
    }
}
