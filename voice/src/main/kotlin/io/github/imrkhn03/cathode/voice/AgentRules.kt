package io.github.imrkhn03.cathode.voice

import kotlinx.serialization.Serializable
import java.text.Normalizer

@Serializable
data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** One element of an app's screen, as the accessibility service reports it. */
@Serializable
data class UiNode(
    val text: String? = null,
    val contentDescription: String? = null,
    val viewId: String? = null,
    val className: String? = null,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checkable: Boolean = false,
    val bounds: Bounds = Bounds(0, 0, 0, 0),
    val children: List<UiNode> = emptyList(),
)

/** [screenshotJpegBase64] is left out on screens the app protects from capture. */
@Serializable
data class ScreenSnapshot(val packageName: String, val root: UiNode, val screenshotJpegBase64: String? = null)

/** [path] holds the child index taken at each level on the way down from the root. */
data class LocatedNode(val path: List<Int>, val node: UiNode)

sealed interface AgentAction {
    data class Click(val target: LocatedNode) : AgentAction
    data class Type(val target: LocatedNode, val text: String, val submit: Boolean) : AgentAction
    data class Scroll(val target: LocatedNode?, val direction: Direction) : AgentAction
    data object Back : AgentAction
}

sealed interface Verdict {
    data object Allowed : Verdict
    data class Blocked(val reason: String) : Verdict
    data class NeedsConfirmation(val question: String) : Verdict
}

/**
 * What agent mode may touch. [allowedSettings] are phrases a setting's label must contain before the
 * agent may change it. [settingsPackages] are apps where every press counts as changing a setting.
 */
data class AgentPolicy(
    val allowedSettings: Set<String> = setOf(
        "subtitles", "subtitle", "captions", "caption", "audio language", "audio track", "playback speed", "video quality",
    ),
    val settingsPackages: Set<String> = setOf("com.android.settings", "com.android.tv.settings"),
    val maxSteps: Int = 20,
)

/**
 * The rules agent mode cannot talk its way past. They are checked against the screen as it is, for
 * every step of a live run and of a replayed macro.
 */
fun AgentPolicy.judge(action: AgentAction, screen: ScreenSnapshot): Verdict = when (action) {
    AgentAction.Back -> Verdict.Allowed
    is AgentAction.Scroll -> when {
        action.target != null && action.target.node.isSlider() -> settingVerdict(action.target, screen) ?: Verdict.Allowed
        else -> Verdict.Allowed
    }
    is AgentAction.Click -> pressVerdict(action.target, screen, confirms = action.target.node.labels().any(::isAffirmative))
    is AgentAction.Type -> pressVerdict(action.target, screen, confirms = action.submit)
}

private fun AgentPolicy.pressVerdict(target: LocatedNode, screen: ScreenSnapshot, confirms: Boolean): Verdict {
    val labels = target.node.labels().toList()
    val name = target.node.displayName()
    return when {
        labels.any(::looksLikePurchase) -> Verdict.Blocked("\"$name\" looks like a purchase or payment, which agent mode never presses.")
        confirms && screen.visibleText().any(::looksLikePurchase) ->
            Verdict.Blocked("\"$name\" would confirm what looks like a purchase or payment on this screen.")
        else -> settingVerdict(target, screen) ?: when {
            labels.any(::looksDestructive) -> Verdict.NeedsConfirmation("Press \"$name\"? It looks like it signs out or deletes something.")
            confirms && screen.visibleText().any(::looksDestructive) ->
                Verdict.NeedsConfirmation("Press \"$name\"? This screen is asking about signing out or deleting something.")
            else -> Verdict.Allowed
        }
    }
}

private fun AgentPolicy.settingVerdict(target: LocatedNode, screen: ScreenSnapshot): Verdict.Blocked? {
    val inSettings = screen.packageName in settingsPackages || "settings" in screen.packageName.lowercase().split('.')
    val control = target.node.subtree().any {
        it.isSwitch() || it.isSlider() || (it.checkable && screen.visibleText().any(::mentionsSettings))
    }
    if (!inSettings && !control) return null
    val row = if (target.node.text.isNullOrBlank()) screen.parentOf(target)?.labels().orEmpty() else emptySequence()
    val named = (target.node.labels() + row).map(::spoken)
    val allowed = allowedSettings.any { phrase -> named.any { it.contains(spoken(phrase)) } }
    return if (allowed) null else Verdict.Blocked("\"${target.node.displayName()}\" is a setting that agent mode is not allowed to change.")
}

internal fun UiNode.subtree(): Sequence<UiNode> = sequenceOf(this) + children.asSequence().flatMap { it.subtree() }

internal fun UiNode.labels(): Sequence<String> =
    subtree().flatMap { sequenceOf(it.text, it.contentDescription, it.viewId?.substringAfterLast('/')) }.filterNotNull()

internal fun UiNode.displayName(): String =
    subtree().firstNotNullOfOrNull { node -> node.text?.takeIf { it.isNotBlank() } ?: node.contentDescription?.takeIf { it.isNotBlank() } }
        ?: viewId?.substringAfterLast('/')
        ?: className?.substringAfterLast('.')
        ?: "this"

internal fun ScreenSnapshot.visibleText(): Sequence<String> =
    root.subtree().flatMap { sequenceOf(it.text, it.contentDescription) }.filterNotNull()

internal fun ScreenSnapshot.located(): Sequence<LocatedNode> = locate(root, emptyList())

internal fun ScreenSnapshot.parentOf(target: LocatedNode): UiNode? =
    if (target.path.isEmpty()) null else target.path.dropLast(1).fold(root) { node, index -> node.children[index] }

private fun locate(node: UiNode, path: List<Int>): Sequence<LocatedNode> =
    sequenceOf(LocatedNode(path, node)) + node.children.asSequence().flatMapIndexed { i, child -> locate(child, path + i) }

private fun UiNode.isSwitch() = SWITCH_CLASSES.any { className.orEmpty().endsWith(it) }

private fun UiNode.isSlider() = SLIDER_CLASSES.any { className.orEmpty().endsWith(it) }

private fun looksLikePurchase(label: String): Boolean = spoken(label).hasAny(PURCHASE_WORDS) || PRICE.containsMatchIn(plain(label))

private fun looksDestructive(label: String): Boolean = spoken(label).hasAny(DESTRUCTIVE_PHRASES)

private fun isAffirmative(label: String): Boolean = spoken(label).hasAny(AFFIRMATIVE_WORDS)

private fun mentionsSettings(label: String): Boolean = spoken(label).hasAny(SETTINGS_WORDS)

private fun String.hasAny(phrases: Set<String>) = phrases.any { contains(" $it ") }

private fun plain(label: String): String =
    Normalizer.normalize(label, Normalizer.Form.NFKC).replace(INVISIBLE, "").lowercase()

/** The label as lower-case words with a space either side of each, so whole words and phrases can be found. */
private fun spoken(label: String): String =
    Normalizer.normalize(label, Normalizer.Form.NFKC)
        .replace(INVISIBLE, "")
        .replace(CAMEL_HUMP, " ")
        .lowercase()
        .split(NOT_A_WORD)
        .filter { it.isNotEmpty() }
        .joinToString(" ", prefix = " ", postfix = " ")

private fun phrases(vararg phrases: String): Set<String> = phrases.map { spoken(it).trim() }.toSet()

private val INVISIBLE = Regex("\\p{Cf}")
private val CAMEL_HUMP = Regex("(?<=[a-z])(?=[A-Z])")
private val NOT_A_WORD = Regex("[^\\p{L}\\p{M}\\p{Nd}]+")

private val PRICE = Regex(
    "[₹$€£¥]\\s*\\d" +
        "|\\d\\s*[₹$€£¥]" +
        "|(?<![a-z])(?:rs|inr|usd|eur|gbp|aed)\\.?\\s*\\d" +
        "|\\d[\\d,.]*\\s*(?:rs|inr|usd|eur|gbp|aed|rupees?|dollars?)(?![a-z])" +
        "|\\d\\s*/-" +
        "|\\d[\\d,.]*\\s*(?:/|per|a)\\s*(?:mo|month|yr|year|week|day)(?![a-z])",
)

private val PURCHASE_WORDS = phrases(
    "buy", "buys", "buying", "pay", "pays", "paying", "paid", "payment", "payments", "purchase", "purchases",
    "purchasing", "subscribe", "subscribing", "subscription", "subscriptions", "checkout", "order", "orders",
    "ordering", "rent", "rental", "cart", "upgrade", "donate", "billing",
    "खरीदें", "ख़रीदें", "खरीदे", "भुगतान", "सदस्यता", "ऑर्डर", "किराए",
)

private val DESTRUCTIVE_PHRASES = phrases(
    "sign out", "signout", "log out", "logout", "delete", "deleting", "remove", "erase", "uninstall", "deactivate",
    "unlink", "reset", "forget", "clear all", "clear history", "clear data", "clear cache", "clear downloads",
    "clear storage", "clear watch",
    "साइन आउट", "लॉग आउट", "हटाएं", "हटाएँ", "मिटाएं", "मिटाएँ", "डिलीट",
)

private val AFFIRMATIVE_WORDS = phrases(
    "ok", "okay", "yes", "confirm", "continue", "proceed", "accept", "agree", "allow", "done", "submit",
    "haan", "theek", "हाँ", "हां", "ठीक", "पुष्टि",
)

private val SETTINGS_WORDS = phrases("settings", "preferences", "सेटिंग", "सेटिंग्स")

private val SWITCH_CLASSES = setOf("Switch", "SwitchCompat", "SwitchMaterial", "MaterialSwitch", "CheckBox", "RadioButton")
private val SLIDER_CLASSES = setOf("SeekBar", "Slider")
