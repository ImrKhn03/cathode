package io.github.imrkhn03.cathode.adapters

import io.github.imrkhn03.cathode.protocol.RemoteKey
import kotlinx.serialization.Serializable

data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val isEmpty: Boolean get() = right <= left || bottom <= top
}

data class UiNode(
    val text: String? = null,
    val contentDescription: String? = null,
    val viewId: String? = null,
    val className: String? = null,
    val clickable: Boolean = false,
    val bounds: Bounds,
    val children: List<UiNode> = emptyList(),
)

data class UiSnapshot(val packageName: String, val root: UiNode)

/** [path] holds the child index taken at each step down from the root. */
data class NodeRef(val path: List<Int>, val node: UiNode)

sealed interface AutoAction {
    val target: NodeRef

    data class Click(val ruleId: String, val kind: AutoPress, override val target: NodeRef) : AutoAction

    data class PickProfile(val profile: String, override val target: NodeRef) : AutoAction
}

/**
 * One app's automation choices. [ruleToggles] holds only the rules the user switched by hand,
 * keyed by rule id, with [PROFILE_RULE_ID] for the profile pick. [profileName] replaces the
 * adapter's own profile name.
 */
@Serializable
data class AutomationSettings(
    val ruleToggles: Map<String, Boolean> = emptyMap(),
    val profileName: String? = null,
)

data class AutomationState(val lastFiredMs: Map<String, Long> = emptyMap())

data class AutomationStep(val actions: List<AutoAction>, val state: AutomationState)

/**
 * The presses to make for this screen, and the state to pass in with the next screen. A rule that
 * has just fired stays quiet for its cooldown, so a button that does not go away is not pressed
 * in a loop. [nowMs] should come from a clock that never runs backwards.
 */
fun automate(
    snapshot: UiSnapshot,
    adapter: AppAdapter,
    settings: AutomationSettings,
    state: AutomationState,
    nowMs: Long,
): AutomationStep {
    if (!adapter.handles(snapshot.packageName)) return AutomationStep(emptyList(), state)
    val onScreen = snapshot.root.walk().filterNot { it.ref.node.bounds.isEmpty }.toList()

    fun ready(ruleId: String, enabledByDefault: Boolean, cooldownMs: Long): Boolean {
        if (!(settings.ruleToggles[ruleId] ?: enabledByDefault)) return false
        val last = state.lastFiredMs[stateKey(adapter, ruleId)] ?: return true
        return nowMs - last >= cooldownMs
    }

    val profileAction: Pair<String, AutoAction>? = adapter.selectors.profile?.let { pick ->
        val name = settings.profileName ?: pick.name ?: return@let null
        if (!ready(PROFILE_RULE_ID, enabledByDefault = true, pick.cooldownMs)) return@let null
        if (onScreen.none { seen -> pick.screen.any { it.matches(seen.ref.node) } }) return@let null
        onScreen.firstNotNullOfOrNull { seen ->
            seen.clickTarget.takeIf { sameWords(name, seen.ref.node.text) || sameWords(name, seen.ref.node.contentDescription) }
        }?.let { PROFILE_RULE_ID to AutoAction.PickProfile(name, it) }
    }

    val ruleActions: List<Pair<String, AutoAction>> = adapter.selectors.rules.mapNotNull { rule ->
        if (!ready(rule.id, rule.enabledByDefault, rule.cooldownMs)) return@mapNotNull null
        if (rule.whenVisible.isNotEmpty() && onScreen.none { seen -> rule.whenVisible.any { it.matches(seen.ref.node) } }) {
            return@mapNotNull null
        }
        rule.press.firstNotNullOfOrNull { match ->
            onScreen.firstNotNullOfOrNull { seen -> seen.clickTarget.takeIf { match.matches(seen.ref.node) } }
        }?.let { rule.id to AutoAction.Click(rule.id, rule.kind, it) }
    }

    val fired = (listOfNotNull(profileAction) + ruleActions).distinctBy { it.second.target.path }
    return AutomationStep(
        actions = fired.map { it.second },
        state = AutomationState(state.lastFiredMs + fired.map { stateKey(adapter, it.first) to nowMs }),
    )
}

sealed interface KeyResolution {
    data object PassThrough : KeyResolution

    data class Perform(val gesture: Gesture) : KeyResolution
}

/**
 * What a key press does in this app. An explicit remap wins. In a vertical feed, down and up
 * become the swipes that bring the next and the previous item.
 */
fun resolveKey(key: RemoteKey, adapter: AppAdapter?): KeyResolution {
    if (adapter == null) return KeyResolution.PassThrough
    val gesture = adapter.keyRemaps.firstOrNull { it.key == key }?.gesture
        ?: when {
            !adapter.display.verticalFeed -> null
            key == RemoteKey.DPAD_DOWN -> Gesture.Swipe(SwipeDirection.UP)
            key == RemoteKey.DPAD_UP -> Gesture.Swipe(SwipeDirection.DOWN)
            else -> null
        }
    return gesture?.let(KeyResolution::Perform) ?: KeyResolution.PassThrough
}

private data class SeenNode(val ref: NodeRef, val clickTarget: NodeRef?)

private fun UiNode.walk(path: List<Int> = emptyList(), clickableAbove: NodeRef? = null): Sequence<SeenNode> = sequence {
    val self = NodeRef(path, this@walk)
    val clickTarget = if (clickable && !bounds.isEmpty) self else clickableAbove
    yield(SeenNode(self, clickTarget))
    children.forEachIndexed { index, child -> yieldAll(child.walk(path + index, clickTarget)) }
}

private fun stateKey(adapter: AppAdapter, ruleId: String): String = "${adapter.packageName}/$ruleId"

internal fun NodeMatch.matches(node: UiNode): Boolean =
    (viewId == null || viewId == node.viewId) &&
        (className == null || className == node.className) &&
        (contentDescription == null || sameWords(contentDescription, node.contentDescription)) &&
        (text == null || sameWords(text, node.text)) &&
        (textContains == null || node.text?.let { plainWords(textContains) in plainWords(it) } == true)

private fun sameWords(expected: String, actual: String?): Boolean = actual != null && plainWords(expected) == plainWords(actual)

private val SPACES = Regex("\\s+")

private fun plainWords(text: String): String =
    text.trim().lowercase().replace(SPACES, " ").replace('\u2019', '\'').replace('\u2018', '\'')
