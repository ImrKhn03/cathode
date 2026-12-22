package io.github.imrkhn03.cathode.adapters

import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.protocol.AppCategory
import io.github.imrkhn03.cathode.protocol.AppEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

const val LAYOUT_VERSION = 1
const val MAX_TAB_TITLE_LENGTH = 24

enum class BuiltInTab(val id: String, val title: String) {
    HOME("home", "Home"),
    STREAMING("streaming", "Streaming"),
    LIVE("live", "Live"),
    MUSIC("music", "Music"),
    GAMES("games", "Games"),
    ALL_APPS("all", "All apps"),
    STORE("store", "Store"),
}

@Serializable
data class Tab(val id: String, val title: String, val custom: Boolean = false)

@Serializable
data class TabPage(val tab: Tab, val apps: List<AppEntry>)

@Serializable
data class CustomTab(val id: String, val title: String)

class LayoutFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * What the user changed on top of automatic sorting. [customTabs] and [pinned] are kept in the
 * order they are shown. [moved] maps a package to the id of the tab it was moved to.
 */
@Serializable
data class UserLayout(
    val version: Int = LAYOUT_VERSION,
    val customTabs: List<CustomTab> = emptyList(),
    val moved: Map<String, String> = emptyMap(),
    val pinned: List<String> = emptyList(),
    val hidden: Set<String> = emptySet(),
) {
    /** Custom tabs sit after Games and before All apps. */
    fun tabs(): List<Tab> =
        LEADING_TABS.map { it.asTab() } +
            customTabs.map { Tab(it.id, it.title, custom = true) } +
            TRAILING_TABS.map { it.asTab() }

    fun move(packageName: String, tabId: String): UserLayout = copy(moved = moved + (packageName to tabId)).validated()

    fun resetTab(packageName: String): UserLayout = copy(moved = moved - packageName)

    fun pin(packageName: String): UserLayout = if (packageName in pinned) this else copy(pinned = pinned + packageName)

    fun unpin(packageName: String): UserLayout = copy(pinned = pinned - packageName)

    fun hide(packageName: String): UserLayout = copy(hidden = hidden + packageName)

    fun unhide(packageName: String): UserLayout = copy(hidden = hidden - packageName)

    fun addTab(title: String): UserLayout {
        val taken = tabs().map { it.id }.toSet()
        val base = "tab-" + slug(title).ifEmpty { "new" }
        val id = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in taken }
        return copy(customTabs = customTabs + CustomTab(id, title.trim())).validated()
    }

    fun removeTab(tabId: String): UserLayout = copy(
        customTabs = customTabs.filterNot { it.id == tabId },
        moved = moved.filterValues { it != tabId },
    )

    /** [tabIds] must name every custom tab exactly once. */
    fun reorderTabs(tabIds: List<String>): UserLayout {
        val byId = customTabs.associateBy { it.id }
        if (tabIds.size != byId.size || tabIds.toSet() != byId.keys) {
            throw LayoutFormatException("The new order must list every custom tab once")
        }
        return copy(customTabs = tabIds.map(byId::getValue))
    }

    /** Throws [LayoutFormatException] when the layout contradicts itself. */
    fun validated(): UserLayout {
        if (version !in 1..LAYOUT_VERSION) throw LayoutFormatException("Layout version $version is not supported")
        val builtInIds = BuiltInTab.entries.map { it.id }.toSet()
        val seen = HashSet<String>()
        for (tab in customTabs) {
            if (tab.id.isBlank()) throw LayoutFormatException("A custom tab has no id")
            if (tab.id in builtInIds) throw LayoutFormatException("\"${tab.id}\" is the id of a built-in tab")
            if (!seen.add(tab.id)) throw LayoutFormatException("Two custom tabs share the id \"${tab.id}\"")
            if (tab.title.isBlank()) throw LayoutFormatException("Tab ${tab.id} has no title")
            if (tab.title.length > MAX_TAB_TITLE_LENGTH) {
                throw LayoutFormatException("A tab title can be at most $MAX_TAB_TITLE_LENGTH characters")
            }
        }
        val targets = MOVE_TARGETS + seen
        moved.entries.firstOrNull { it.value !in targets }?.let {
            throw LayoutFormatException("${it.key} cannot be moved to \"${it.value}\"")
        }
        if (pinned.toSet().size != pinned.size) throw LayoutFormatException("An app is pinned twice")
        return this
    }
}

private val LEADING_TABS = listOf(BuiltInTab.HOME, BuiltInTab.STREAMING, BuiltInTab.LIVE, BuiltInTab.MUSIC, BuiltInTab.GAMES)
private val TRAILING_TABS = listOf(BuiltInTab.ALL_APPS, BuiltInTab.STORE)
private val MOVE_TARGETS = setOf(
    BuiltInTab.STREAMING.id,
    BuiltInTab.LIVE.id,
    BuiltInTab.MUSIC.id,
    BuiltInTab.GAMES.id,
    BuiltInTab.ALL_APPS.id,
)

object UserLayouts {
    private val json = Json { ignoreUnknownKeys = true }

    /** Throws [LayoutFormatException] when the text is not a usable layout. */
    fun parse(text: String): UserLayout = decode { json.decodeFromString(UserLayout.serializer(), text) }

    fun parse(element: JsonElement): UserLayout = decode { json.decodeFromJsonElement(UserLayout.serializer(), element) }

    fun encode(layout: UserLayout): String = json.encodeToString(UserLayout.serializer(), layout)

    private inline fun decode(read: () -> UserLayout): UserLayout {
        val layout = try {
            read()
        } catch (e: SerializationException) {
            throw LayoutFormatException("Unreadable layout", e)
        } catch (e: IllegalArgumentException) {
            throw LayoutFormatException("Unreadable layout", e)
        }
        return layout.validated()
    }
}

/** Keeps the user's layout on disk. A stored layout that cannot be read starts over as the default. */
class UserLayoutStore(private val store: BlobStore) {
    private val lock = Any()
    private val state = MutableStateFlow(load())

    val layout: StateFlow<UserLayout> get() = state

    /** Throws [LayoutFormatException] and keeps the current layout when [layout] is not valid. */
    fun set(layout: UserLayout) = synchronized(lock) {
        store.write(UserLayouts.encode(layout.validated()).encodeToByteArray())
        state.value = layout
    }

    private fun load(): UserLayout {
        val bytes = store.read() ?: return UserLayout()
        return try {
            UserLayouts.parse(bytes.decodeToString())
        } catch (_: LayoutFormatException) {
            UserLayout()
        }
    }
}

/**
 * The tab an app's tile sits in. A move by hand wins. Otherwise the category the app declares
 * decides, then the catalogue for apps that declare none, and anything left is only in All apps.
 */
fun tabOf(app: AppEntry, catalogue: Catalogue, layout: UserLayout): String =
    layout.moved[app.packageName] ?: tabForCategory(
        if (app.category != AppCategory.OTHER) app.category else catalogue.find(app.packageName)?.category ?: AppCategory.OTHER,
    ).id

/** Every tab in order with its tiles. Hidden apps appear nowhere, and Home holds the pinned apps. */
fun arrangeTabs(apps: List<AppEntry>, catalogue: Catalogue, layout: UserLayout): List<TabPage> {
    val visible = apps.filterNot { it.packageName in layout.hidden }.sortedWith(TILE_ORDER)
    val byPackage = visible.associateBy { it.packageName }
    val byTab = visible.groupBy { tabOf(it, catalogue, layout) }
    return layout.tabs().map { tab ->
        TabPage(
            tab = tab,
            apps = when (tab.id) {
                BuiltInTab.HOME.id -> layout.pinned.mapNotNull(byPackage::get)
                BuiltInTab.ALL_APPS.id -> visible
                BuiltInTab.STORE.id -> emptyList()
                else -> byTab[tab.id].orEmpty()
            },
        )
    }
}

private val TILE_ORDER = compareBy<AppEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.label }.thenBy { it.packageName }

private fun BuiltInTab.asTab(): Tab = Tab(id, title)

private fun tabForCategory(category: AppCategory): BuiltInTab = when (category) {
    AppCategory.STREAMING -> BuiltInTab.STREAMING
    AppCategory.MUSIC -> BuiltInTab.MUSIC
    AppCategory.GAMES -> BuiltInTab.GAMES
    AppCategory.CALLS, AppCategory.OTHER -> BuiltInTab.ALL_APPS
}

internal fun slug(text: String): String =
    text.lowercase().map { if (it.isLetterOrDigit()) it else '-' }.joinToString("").split('-').filter { it.isNotEmpty() }.joinToString("-")
