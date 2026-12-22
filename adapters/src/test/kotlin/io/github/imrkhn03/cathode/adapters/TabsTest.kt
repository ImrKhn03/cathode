package io.github.imrkhn03.cathode.adapters

import io.github.imrkhn03.cathode.protocol.AppCategory
import io.github.imrkhn03.cathode.protocol.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TabsTest {
    private val catalogue = Catalogue(
        listOf(
            AppAdapter(packageName = "com.example.films", name = "Films", category = AppCategory.STREAMING, alternativePackages = listOf("com.example.films.tv")),
            AppAdapter(packageName = "com.example.radio", name = "Radio", category = AppCategory.MUSIC),
            AppAdapter(packageName = "com.example.arcade", name = "Arcade", category = AppCategory.GAMES),
            AppAdapter(packageName = "com.example.browser", name = "Browser", category = AppCategory.OTHER),
        ),
    )

    private val films = app("com.example.films", "Films")
    private val radio = app("com.example.radio", "Radio")
    private val arcade = app("com.example.arcade", "Arcade")
    private val browser = app("com.example.browser", "Browser")
    private val notes = app("com.example.notes", "Notes")
    private val everything = listOf(films, radio, arcade, browser, notes)

    private fun page(apps: List<AppEntry>, layout: UserLayout, tabId: String): List<String> =
        arrangeTabs(apps, catalogue, layout).single { it.tab.id == tabId }.apps.map { it.label }

    @Test
    fun `the tabs are home, streaming, live, music, games, all apps and store`() {
        assertEquals(
            listOf("Home", "Streaming", "Live", "Music", "Games", "All apps", "Store"),
            arrangeTabs(emptyList(), catalogue, UserLayout()).map { it.tab.title },
        )
    }

    @Test
    fun `an app lands in the tab of the category it declares to android`() {
        assertEquals("streaming", tabOf(app("com.example.unknown.video", "Video", AppCategory.STREAMING), catalogue, UserLayout()))
        assertEquals("music", tabOf(app("com.example.unknown.audio", "Audio", AppCategory.MUSIC), catalogue, UserLayout()))
        assertEquals("games", tabOf(app("com.example.unknown.game", "Game", AppCategory.GAMES), catalogue, UserLayout()))
    }

    @Test
    fun `a declared category wins over the catalogue`() {
        assertEquals("games", tabOf(app("com.example.radio", "Radio", AppCategory.GAMES), catalogue, UserLayout()))
    }

    @Test
    fun `an app that declares nothing is sorted by the catalogue`() {
        assertEquals("streaming", tabOf(films, catalogue, UserLayout()))
        assertEquals("music", tabOf(radio, catalogue, UserLayout()))
        assertEquals("games", tabOf(arcade, catalogue, UserLayout()))
    }

    @Test
    fun `the catalogue also sorts the tv build of an app it knows`() {
        assertEquals("streaming", tabOf(app("com.example.films.tv", "Films TV"), catalogue, UserLayout()))
    }

    @Test
    fun `an app with no category anywhere sits only in all apps`() {
        assertEquals("all", tabOf(notes, catalogue, UserLayout()))
        assertEquals("all", tabOf(browser, catalogue, UserLayout()))
        val pages = arrangeTabs(listOf(notes), catalogue, UserLayout())
        assertEquals(listOf("all"), pages.filter { it.apps.isNotEmpty() }.map { it.tab.id })
    }

    @Test
    fun `all apps lists every app by name whatever its tab`() {
        assertEquals(listOf("Arcade", "Browser", "Films", "Notes", "Radio"), page(everything, UserLayout(), "all"))
    }

    @Test
    fun `tiles in a tab are ordered by name without regard to case`() {
        val apps = listOf(
            app("com.example.b", "beta", AppCategory.MUSIC),
            app("com.example.a", "Alpha", AppCategory.MUSIC),
            app("com.example.c", "Chi", AppCategory.MUSIC),
        )
        assertEquals(listOf("Alpha", "beta", "Chi"), page(apps, UserLayout(), "music"))
    }

    @Test
    fun `the store and live tabs hold no tiles until the user moves one there`() {
        assertEquals(emptyList<String>(), page(everything, UserLayout(), "store"))
        assertEquals(emptyList<String>(), page(everything, UserLayout(), "live"))
        assertEquals(listOf("Films"), page(everything, UserLayout().move("com.example.films", "live"), "live"))
    }

    @Test
    fun `a tile moved by hand sits in the chosen tab and leaves its old one`() {
        val layout = UserLayout().move("com.example.films", "games")
        assertEquals("games", tabOf(films, catalogue, layout))
        assertEquals(listOf("Arcade", "Films"), page(everything, layout, "games"))
        assertEquals(emptyList<String>(), page(everything, layout, "streaming"))
    }

    @Test
    fun `a move by hand wins over the declared category`() {
        val declared = app("com.example.unknown.video", "Video", AppCategory.STREAMING)
        assertEquals("music", tabOf(declared, catalogue, UserLayout().move(declared.packageName, "music")))
    }

    @Test
    fun `undoing a move returns the tile to automatic sorting`() {
        val layout = UserLayout().move("com.example.films", "games").resetTab("com.example.films")
        assertEquals("streaming", tabOf(films, catalogue, layout))
    }

    @Test
    fun `a hidden app appears in no tab, even when pinned`() {
        val layout = UserLayout().pin("com.example.films").hide("com.example.films")
        val pages = arrangeTabs(everything, catalogue, layout)
        assertTrue(pages.none { page -> page.apps.any { it.packageName == "com.example.films" } })
        assertEquals(listOf("Arcade", "Browser", "Notes", "Radio"), page(everything, layout, "all"))
    }

    @Test
    fun `unhiding brings the app back`() {
        val layout = UserLayout().hide("com.example.films").unhide("com.example.films")
        assertEquals(listOf("Films"), page(everything, layout, "streaming"))
    }

    @Test
    fun `home holds the pinned apps in the order they were pinned`() {
        val layout = UserLayout().pin("com.example.radio").pin("com.example.arcade").pin("com.example.films")
        assertEquals(listOf("Radio", "Arcade", "Films"), page(everything, layout, "home"))
    }

    @Test
    fun `a pinned app keeps its place in its own tab`() {
        val layout = UserLayout().pin("com.example.radio")
        assertEquals(listOf("Radio"), page(everything, layout, "music"))
    }

    @Test
    fun `pinning twice does not duplicate and unpinning removes`() {
        val layout = UserLayout().pin("com.example.radio").pin("com.example.radio")
        assertEquals(listOf("com.example.radio"), layout.pinned)
        assertEquals(emptyList<String>(), layout.unpin("com.example.radio").pinned)
    }

    @Test
    fun `a pinned app that is no longer installed is left out of home`() {
        val layout = UserLayout().pin("com.example.gone").pin("com.example.radio")
        assertEquals(listOf("Radio"), page(everything, layout, "home"))
    }

    @Test
    fun `custom tabs sit between games and all apps in the user's order`() {
        val layout = UserLayout().addTab("Kids").addTab("Sports").addTab("Work")
        assertEquals(
            listOf("Home", "Streaming", "Live", "Music", "Games", "Kids", "Sports", "Work", "All apps", "Store"),
            layout.tabs().map { it.title },
        )
        assertEquals(listOf(false, false, false, false, false, true, true, true, false, false), layout.tabs().map { it.custom })
    }

    @Test
    fun `custom tabs can be reordered`() {
        val layout = UserLayout().addTab("Kids").addTab("Sports").addTab("Work")
        val ids = layout.customTabs.associate { it.title to it.id }
        val reordered = layout.reorderTabs(listOf(ids.getValue("Work"), ids.getValue("Kids"), ids.getValue("Sports")))
        assertEquals(listOf("Work", "Kids", "Sports"), reordered.customTabs.map { it.title })
    }

    @Test
    fun `a new order must name every custom tab exactly once`() {
        val layout = UserLayout().addTab("Kids").addTab("Sports")
        val kids = layout.customTabs.first().id
        failsWith<LayoutFormatException> { layout.reorderTabs(listOf(kids)) }
        failsWith<LayoutFormatException> { layout.reorderTabs(listOf(kids, kids)) }
        failsWith<LayoutFormatException> { layout.reorderTabs(listOf(kids, "tab-unknown")) }
    }

    @Test
    fun `an app can be moved into a custom tab`() {
        val withTab = UserLayout().addTab("Kids")
        val kids = withTab.customTabs.single().id
        val layout = withTab.move("com.example.arcade", kids)
        assertEquals(listOf("Arcade"), page(everything, layout, kids))
        assertEquals(emptyList<String>(), page(everything, layout, "games"))
    }

    @Test
    fun `two tabs with the same title get different ids`() {
        val layout = UserLayout().addTab("Kids").addTab("Kids")
        assertEquals(2, layout.customTabs.map { it.id }.toSet().size)
    }

    @Test
    fun `a tab named like a built-in one does not take its id`() {
        val layout = UserLayout().addTab("Home").addTab("Store")
        assertTrue(layout.customTabs.none { tab -> BuiltInTab.entries.any { it.id == tab.id } })
    }

    @Test
    fun `removing a custom tab sends its apps back to automatic sorting`() {
        val withTab = UserLayout().addTab("Kids")
        val kids = withTab.customTabs.single().id
        val layout = withTab.move("com.example.arcade", kids).removeTab(kids)
        assertTrue(layout.customTabs.isEmpty())
        assertEquals("games", tabOf(arcade, catalogue, layout))
    }

    @Test
    fun `a tab needs a title of reasonable length`() {
        failsWith<LayoutFormatException> { UserLayout().addTab("   ") }
        failsWith<LayoutFormatException> { UserLayout().addTab("x".repeat(MAX_TAB_TITLE_LENGTH + 1)) }
    }

    @Test
    fun `an app cannot be moved to home, the store or a tab that does not exist`() {
        for (target in listOf("home", "store", "tab-missing", "")) {
            failsWith<LayoutFormatException> { UserLayout().move("com.example.films", target) }
        }
    }

    @Test
    fun `the layout survives being written and read back`() {
        val withTab = UserLayout().addTab("Kids").addTab("Work")
        val layout = withTab
            .move("com.example.arcade", withTab.customTabs.first().id)
            .move("com.example.films", "live")
            .pin("com.example.radio")
            .pin("com.example.films")
            .hide("com.example.notes")
        assertEquals(layout, UserLayouts.parse(UserLayouts.encode(layout)))
    }

    @Test
    fun `an empty json object is the default layout and unknown keys are ignored`() {
        assertEquals(UserLayout(), UserLayouts.parse("{}"))
        assertEquals(listOf("com.example.radio"), UserLayouts.parse("""{"pinned": ["com.example.radio"], "wallpaper": "aerial"}""").pinned)
    }

    @Test
    fun `layout text that is not a layout is refused`() {
        for (text in listOf("", "nope", "[]", """{"pinned": "radio"}""")) {
            failsWith<LayoutFormatException> { UserLayouts.parse(text) }
        }
    }

    @Test
    fun `a layout that contradicts itself is refused`() {
        val bad = listOf(
            """{"customTabs": [{"id": "home", "title": "Mine"}]}""",
            """{"customTabs": [{"id": "tab-kids", "title": "Kids"}, {"id": "tab-kids", "title": "Kids 2"}]}""",
            """{"customTabs": [{"id": "", "title": "Kids"}]}""",
            """{"customTabs": [{"id": "tab-kids", "title": ""}]}""",
            """{"moved": {"com.example.films": "tab-missing"}}""",
            """{"moved": {"com.example.films": "store"}}""",
            """{"pinned": ["com.example.films", "com.example.films"]}""",
            """{"version": 2}""",
        )
        for (text in bad) failsWith<LayoutFormatException> { UserLayouts.parse(text) }
    }

    @Test
    fun `the layout store keeps a saved layout across restarts`() {
        val disk = MemoryStore()
        val layout = UserLayout().addTab("Kids").pin("com.example.radio")
        UserLayoutStore(disk).set(layout)
        assertEquals(layout, UserLayoutStore(disk).layout.value)
    }

    @Test
    fun `the layout store starts with the default layout`() {
        assertEquals(UserLayout(), UserLayoutStore(MemoryStore()).layout.value)
    }

    @Test
    fun `a stored layout that cannot be read starts over instead of failing`() {
        assertEquals(UserLayout(), UserLayoutStore(MemoryStore("{broken".encodeToByteArray())).layout.value)
    }

    @Test
    fun `the layout store refuses a bad layout and keeps the one it had`() {
        val disk = MemoryStore()
        val store = UserLayoutStore(disk)
        val good = UserLayout().pin("com.example.radio")
        store.set(good)
        failsWith<LayoutFormatException> { store.set(UserLayout(moved = mapOf("com.example.films" to "store"))) }
        assertEquals(good, store.layout.value)
        assertEquals(good, UserLayoutStore(disk).layout.value)
    }
}
