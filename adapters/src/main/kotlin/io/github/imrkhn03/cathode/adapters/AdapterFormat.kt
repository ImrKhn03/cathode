package io.github.imrkhn03.cathode.adapters

import io.github.imrkhn03.cathode.protocol.AppCategory
import io.github.imrkhn03.cathode.protocol.RemoteKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

const val ADAPTER_FORMAT_VERSION = 1
const val VIEW_ACTION = "android.intent.action.VIEW"
const val DEFAULT_SEEK_STEP_MS = 10_000L
const val DEFAULT_COOLDOWN_MS = 5_000L
const val MIN_COOLDOWN_MS = 1_000L
const val PROFILE_RULE_ID = "profile"

@Serializable
data class AdapterBundle(
    val version: Int,
    val adapters: List<AppAdapter> = emptyList(),
    val collections: List<StoreCollection> = emptyList(),
)

@Serializable
data class AppAdapter(
    val packageName: String,
    val name: String,
    val alternativePackages: List<String> = emptyList(),
    val category: AppCategory = AppCategory.OTHER,
    val brandColor: String? = null,
    val voiceAliases: List<String> = emptyList(),
    val display: DisplayPrefs = DisplayPrefs(),
    val links: AppLinks = AppLinks(),
    val media: MediaNotes? = null,
    val selectors: Selectors = Selectors(),
    val keyRemaps: List<KeyRemap> = emptyList(),
    val store: StoreListing? = null,
) {
    val packages: List<String> get() = listOf(packageName) + alternativePackages

    fun handles(packageName: String): Boolean = packageName in packages
}

@Serializable
enum class PreferredScale { DESK, COUCH }

@Serializable
enum class Orientation { LANDSCAPE, PORTRAIT }

@Serializable
enum class InputMode { DPAD, CURSOR }

@Serializable
data class DisplayPrefs(
    val scale: PreferredScale? = null,
    val orientation: Orientation = Orientation.LANDSCAPE,
    val inputMode: InputMode = InputMode.DPAD,
    val verticalFeed: Boolean = false,
    val webRoute: String? = null,
)

/** [uri] is a template. `{query}` and `{id}` are replaced with URL-encoded values. */
@Serializable
data class IntentSpec(
    val uri: String,
    val action: String = VIEW_ACTION,
    val targetPackage: String? = null,
    val verified: Boolean = false,
)

@Serializable
data class AppLinks(
    val search: IntentSpec? = null,
    val openTitle: IntentSpec? = null,
)

@Serializable
data class MediaNotes(
    val sessionPackage: String,
    val seekStepMs: Long = DEFAULT_SEEK_STEP_MS,
)

@Serializable
enum class AutoPress { SKIP_INTRO, SKIP_RECAP, NEXT_EPISODE, STILL_WATCHING, CUSTOM }

/** Every field that is set must match. Text comparisons ignore case, spacing and quote style. */
@Serializable
data class NodeMatch(
    val viewId: String? = null,
    val contentDescription: String? = null,
    val text: String? = null,
    val textContains: String? = null,
    val className: String? = null,
)

/**
 * Presses the first node that fits one of [press]. With [whenVisible] set, only while one of those
 * is also on screen, which keeps a prompt's button apart from the same words used as a heading.
 */
@Serializable
data class SelectorRule(
    val id: String,
    val kind: AutoPress,
    val press: List<NodeMatch>,
    val whenVisible: List<NodeMatch> = emptyList(),
    val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    val enabledByDefault: Boolean = true,
    val label: String? = null,
)

/** [screen] recognises the profile chooser. [name] is the profile to pick there. */
@Serializable
data class ProfilePick(
    val screen: List<NodeMatch>,
    val name: String? = null,
    val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
)

@Serializable
data class Selectors(
    val rules: List<SelectorRule> = emptyList(),
    val profile: ProfilePick? = null,
)

@Serializable
enum class SwipeDirection { UP, DOWN, LEFT, RIGHT }

@Serializable
sealed interface Gesture {
    @Serializable
    @SerialName("swipe")
    data class Swipe(val direction: SwipeDirection) : Gesture

    @Serializable
    @SerialName("longPress")
    data object LongPress : Gesture
}

@Serializable
data class KeyRemap(val key: RemoteKey, val gesture: Gesture)

@Serializable
enum class CompatibilityBadge { DPAD_READY, WORKS_WITH_CURSOR, NEEDS_CONTROLLER }

@Serializable
sealed interface InstallRoute {
    @Serializable
    @SerialName("play")
    data class PlayStore(val packageName: String) : InstallRoute

    @Serializable
    @SerialName("apk")
    data class DirectApk(
        val apkUrl: String,
        val releasePage: String? = null,
        val verified: Boolean = false,
    ) : InstallRoute
}

/** [versionCode], [versionName] and [changes] describe the release an APK route installs. */
@Serializable
data class StoreListing(
    val description: String,
    val badge: CompatibilityBadge,
    val install: InstallRoute,
    val versionCode: Long? = null,
    val versionName: String? = null,
    val changes: String? = null,
)

@Serializable
data class StoreCollection(
    val id: String,
    val title: String,
    val apps: List<String>,
)

enum class AdapterLevel(val number: Int) {
    LAUNCH_AND_POINT(1),
    DEEP_LINKS_AND_MEDIA(2),
    FEELS_NATIVE(3),
}

val AppAdapter.level: AdapterLevel
    get() = when {
        selectors.rules.isNotEmpty() || selectors.profile != null || keyRemaps.isNotEmpty() -> AdapterLevel.FEELS_NATIVE
        links.search != null || links.openTitle != null || media != null -> AdapterLevel.DEEP_LINKS_AND_MEDIA
        else -> AdapterLevel.LAUNCH_AND_POINT
    }
