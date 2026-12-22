package io.github.imrkhn03.cathode.stick.core

import io.github.imrkhn03.cathode.protocol.AppCategory
import io.github.imrkhn03.cathode.protocol.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class ShelfTest {
    private fun app(name: String, category: AppCategory = AppCategory.OTHER) = AppEntry(name, name.uppercase(), category)

    private val films = app("films", AppCategory.STREAMING)
    private val tunes = app("tunes", AppCategory.MUSIC)
    private val chess = app("chess", AppCategory.GAMES)
    private val notes = app("notes")
    private val apps = listOf(chess, films, notes, tunes)

    private fun names(list: List<AppEntry>) = list.map { it.packageName }

    @Test
    fun `the app opened last comes first and is listed once`() {
        val prefs = ShelfPrefs().launched("films").launched("notes").launched("films")
        assertEquals(listOf("films", "notes"), prefs.recents)
    }

    @Test
    fun `recents keep only the last twelve apps`() {
        val prefs = (1..15).fold(ShelfPrefs()) { prefs, n -> prefs.launched("app$n") }
        assertEquals(12, prefs.recents.size)
        assertEquals("app15", prefs.recents.first())
        assertEquals("app4", prefs.recents.last())
    }

    @Test
    fun `recent apps skip ones that were uninstalled or hidden`() {
        val prefs = ShelfPrefs(recents = listOf("gone", "notes", "films"), hidden = setOf("notes"))
        assertEquals(listOf("films"), names(recentApps(apps, prefs)))
    }

    @Test
    fun `favourites are streaming then music apps until something is pinned`() {
        assertEquals(listOf("films", "tunes"), names(favouriteApps(apps, ShelfPrefs())))
    }

    @Test
    fun `pinned apps are the favourites, in the order they were pinned`() {
        val prefs = ShelfPrefs().pinToggled("notes").pinToggled("chess")
        assertEquals(listOf("notes", "chess"), names(favouriteApps(apps, prefs)))
        assertEquals(listOf("chess"), names(favouriteApps(apps, prefs.pinToggled("notes"))))
    }

    @Test
    fun `a pinned app moves along the row and stops at the ends`() {
        val prefs = ShelfPrefs(pinned = listOf("a", "b", "c"))
        assertEquals(listOf("b", "a", "c"), prefs.moved("a", 1).pinned)
        assertEquals(listOf("a", "b", "c"), prefs.moved("a", -1).pinned)
        assertEquals(listOf("a", "c", "b"), prefs.moved("c", -1).pinned)
        assertEquals(listOf("a", "b", "c"), prefs.moved("c", 5).pinned)
        assertEquals(prefs, prefs.moved("missing", 1))
    }

    @Test
    fun `hiding an app takes it off every row and unhiding brings it back to the list`() {
        val prefs = ShelfPrefs(recents = listOf("films"), pinned = listOf("films")).hiddenToggled("films")
        assertEquals(emptyList<String>(), prefs.recents)
        assertEquals(emptyList<String>(), prefs.pinned)
        assertEquals(listOf("chess", "notes", "tunes"), names(shownApps(apps, prefs)))
        assertEquals(apps, shownApps(apps, prefs.hiddenToggled("films")))
    }

    @Test
    fun `an uninstalled app is forgotten everywhere`() {
        val prefs = ShelfPrefs(listOf("x", "y"), listOf("x"), setOf("x")).removed("x")
        assertEquals(ShelfPrefs(recents = listOf("y")), prefs)
    }
}
