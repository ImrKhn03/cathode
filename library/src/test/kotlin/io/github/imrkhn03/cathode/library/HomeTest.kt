package io.github.imrkhn03.cathode.library

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeTest {
    private val store = MemoryStore()
    private val layouts = HomeLayouts(store)

    private fun resume(title: String) = ContinueWatching("com.netflix.mediaclient", title, 10 * MINUTE, 100 * MINUTE, MONDAY)

    private fun listed(title: TitleSummary) = WatchlistItem(title, MONDAY)

    @Test
    fun `home starts with the nine rows in their usual order`() {
        assertEquals(
            listOf(
                "Continue watching",
                "Favourite apps",
                "Watchlist",
                "Trending on your services",
                "Live now",
                "Music and podcasts",
                "Games",
                "From your phone",
                "Smart home",
            ),
            layouts.layout("main").visible().map { it.title },
        )
    }

    @Test
    fun `a row can be moved`() {
        val moved = HomeLayout.DEFAULT.moving(HomeRowKind.GAMES, toIndex = 0).moving(HomeRowKind.CONTINUE_WATCHING, toIndex = 99)

        assertEquals(HomeRowKind.GAMES, moved.rows.first().kind)
        assertEquals(HomeRowKind.CONTINUE_WATCHING, moved.rows.last().kind)
        assertEquals(HomeRowKind.entries.toSet(), moved.rows.map { it.kind }.toSet())
        assertEquals(9, moved.rows.size)
    }

    @Test
    fun `a hidden row is not drawn and comes back in its place`() {
        val hidden = HomeLayout.DEFAULT.hiding(HomeRowKind.SMART_HOME, true).hiding(HomeRowKind.WATCHLIST, true)

        assertEquals(7, hidden.visible().size)
        assertTrue(HomeRowKind.WATCHLIST !in hidden.visible())
        assertEquals(HomeLayout.DEFAULT.visible(), hidden.hiding(HomeRowKind.SMART_HOME, false).hiding(HomeRowKind.WATCHLIST, false).visible())
    }

    @Test
    fun `pinned rows are drawn first, in their own order`() {
        val pinned = HomeLayout.DEFAULT.pinning(HomeRowKind.LIVE_NOW, true).pinning(HomeRowKind.WATCHLIST, true)

        assertEquals(
            listOf(HomeRowKind.WATCHLIST, HomeRowKind.LIVE_NOW, HomeRowKind.CONTINUE_WATCHING, HomeRowKind.FAVOURITE_APPS),
            pinned.visible().take(4),
        )
        assertEquals(HomeLayout.DEFAULT.visible(), pinned.pinning(HomeRowKind.LIVE_NOW, false).pinning(HomeRowKind.WATCHLIST, false).visible())
    }

    @Test
    fun `a pinned row that is hidden is still not drawn`() {
        val layout = HomeLayout.DEFAULT.pinning(HomeRowKind.GAMES, true).hiding(HomeRowKind.GAMES, true)

        assertTrue(HomeRowKind.GAMES !in layout.visible())
    }

    @Test
    fun `a partial or repeated list of rows is completed so every row appears once`() {
        val layout = HomeLayout.of(
            listOf(HomeRow(HomeRowKind.GAMES, pinned = true), HomeRow(HomeRowKind.WATCHLIST), HomeRow(HomeRowKind.GAMES, hidden = true)),
        )

        assertEquals(9, layout.rows.size)
        assertEquals(HomeRowKind.entries.toSet(), layout.rows.map { it.kind }.toSet())
        assertEquals(listOf(HomeRow(HomeRowKind.GAMES, pinned = true), HomeRow(HomeRowKind.WATCHLIST)), layout.rows.take(2))
        assertEquals(HomeRowKind.CONTINUE_WATCHING, layout.rows[2].kind)
    }

    @Test
    fun `a layout round trips through json`() {
        val layout = HomeLayout.DEFAULT.moving(HomeRowKind.GAMES, 0).hiding(HomeRowKind.SMART_HOME, true).pinning(HomeRowKind.LIVE_NOW, true)

        val text = Json.encodeToString(HomeLayout.serializer(), layout)

        assertEquals(layout, Json.decodeFromString(HomeLayout.serializer(), text))
        assertTrue(text.contains("\"GAMES\""))
    }

    @Test
    fun `each profile keeps its own layout across a restart`() {
        val mine = HomeLayout.DEFAULT.moving(HomeRowKind.GAMES, 0)
        layouts.set("main", mine)
        layouts.set("zoya", HomeLayout.DEFAULT.hiding(HomeRowKind.SMART_HOME, true))

        val reloaded = HomeLayouts(store)

        assertEquals(mine, reloaded.layout("main"))
        assertTrue(HomeRowKind.SMART_HOME !in reloaded.layout("zoya").visible())
        assertEquals(HomeLayout.DEFAULT, reloaded.layout("someone-new"))
    }

    @Test
    fun `a guest's layout is never written`() {
        layouts.set(GUEST_PROFILE_ID, HomeLayout.DEFAULT.moving(HomeRowKind.GAMES, 0))

        assertEquals(HomeRowKind.GAMES, layouts.layout(GUEST_PROFILE_ID).rows.first().kind)
        assertNull(store.read())
    }

    @Test
    fun `the hero banner takes turns between continue watching, the watchlist and trending`() {
        val picks = heroPicks(
            continueWatching = listOf(resume("Heat"), resume("Ronin")),
            watchlist = listOf(listed(MATRIX)),
            trending = listOf(DUNE, STRANGER_THINGS),
        )

        assertEquals(
            listOf(
                HeroPick.Resume(resume("Heat")),
                HeroPick.FromWatchlist(MATRIX),
                HeroPick.Trending(DUNE),
                HeroPick.Resume(resume("Ronin")),
                HeroPick.Trending(STRANGER_THINGS),
            ),
            picks,
        )
    }

    @Test
    fun `a title on the watchlist and trending is shown once, and titles without backdrop art are skipped`() {
        val noArt = MATRIX.copy(id = TitleId(TitleKind.FILM, 1), backdropUrl = null)

        val picks = heroPicks(emptyList(), listOf(listed(DUNE), listed(noArt)), listOf(DUNE, noArt, STRANGER_THINGS))

        assertEquals(listOf(HeroPick.FromWatchlist(DUNE), HeroPick.Trending(STRANGER_THINGS)), picks)
    }

    @Test
    fun `the banner holds at most six picks`() {
        val trending = (1..20L).map { DUNE.copy(id = TitleId(TitleKind.FILM, it)) }

        assertEquals(6, heroPicks(emptyList(), emptyList(), trending).size)
        assertTrue(heroPicks(emptyList(), emptyList(), emptyList()).isEmpty())
    }

    @Test
    fun `the banner moves to the next pick every eight seconds and wraps around`() {
        val picks = listOf(HeroPick.Trending(DUNE), HeroPick.Trending(MATRIX), HeroPick.Trending(STRANGER_THINGS))
        val start = 3 * 8_000L * 1_000

        assertEquals(picks[0], heroAt(picks, start))
        assertEquals(picks[0], heroAt(picks, start + 7_999))
        assertEquals(picks[1], heroAt(picks, start + 8_000))
        assertEquals(picks[2], heroAt(picks, start + 16_000))
        assertEquals(picks[0], heroAt(picks, start + 24_000))
        assertNull(heroAt(emptyList(), start))
    }
}
