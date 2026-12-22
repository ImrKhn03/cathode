package io.github.imrkhn03.cathode.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchlistTest {
    private val store = MemoryStore()
    private val watchlists = Watchlists(store)

    private fun titles(profileId: String = "main") = watchlists.list(profileId).map { it.title.title }

    @Test
    fun `the newest addition is first`() {
        watchlists.add("main", MATRIX, nowMs = 1)
        watchlists.add("main", DUNE, nowMs = 2)

        assertEquals(listOf("Dune", "The Matrix"), titles())
        assertEquals(2, watchlists.list("main").first().addedAtMs)
    }

    @Test
    fun `a title is listed once however often it is added`() {
        assertTrue(watchlists.add("main", MATRIX, nowMs = 1))
        watchlists.add("main", DUNE, nowMs = 2)

        assertFalse(watchlists.add("main", MATRIX.copy(title = "Matrix, The"), nowMs = 3))

        assertEquals(listOf("Dune", "The Matrix"), titles())
    }

    @Test
    fun `a film and a show with the same number are different titles`() {
        watchlists.add("main", MATRIX, nowMs = 1)

        assertTrue(watchlists.add("main", STRANGER_THINGS.copy(id = TitleId(TitleKind.SHOW, 603)), nowMs = 2))
    }

    @Test
    fun `removing takes the title off and says whether it was there`() {
        watchlists.add("main", MATRIX, nowMs = 1)

        assertTrue(watchlists.remove("main", MATRIX.id))
        assertFalse(watchlists.remove("main", MATRIX.id))
        assertTrue(titles().isEmpty())
    }

    @Test
    fun `a title can be moved to any place`() {
        listOf(MATRIX, DUNE, STRANGER_THINGS).forEach { watchlists.add("main", it, nowMs = 1) }
        assertEquals(listOf("Stranger Things", "Dune", "The Matrix"), titles())

        watchlists.move("main", MATRIX.id, toIndex = 0)
        assertEquals(listOf("The Matrix", "Stranger Things", "Dune"), titles())

        watchlists.move("main", MATRIX.id, toIndex = 1)
        assertEquals(listOf("Stranger Things", "The Matrix", "Dune"), titles())

        watchlists.move("main", STRANGER_THINGS.id, toIndex = 99)
        assertEquals(listOf("The Matrix", "Dune", "Stranger Things"), titles())
    }

    @Test
    fun `moving an unknown title or to a negative place changes nothing`() {
        watchlists.add("main", MATRIX, nowMs = 1)
        watchlists.add("main", DUNE, nowMs = 2)

        watchlists.move("main", STRANGER_THINGS.id, toIndex = 0)
        watchlists.move("main", MATRIX.id, toIndex = -1)

        assertEquals(listOf("Dune", "The Matrix"), titles())
    }

    @Test
    fun `each profile has its own list`() {
        watchlists.add("main", MATRIX, nowMs = 1)
        watchlists.add("zoya", DUNE, nowMs = 2)

        assertEquals(listOf("The Matrix"), titles("main"))
        assertEquals(listOf("Dune"), titles("zoya"))
    }

    @Test
    fun `the list survives a restart`() {
        watchlists.add("main", MATRIX, nowMs = 1)
        watchlists.add("main", DUNE, nowMs = 2)

        assertEquals(watchlists.list("main"), Watchlists(store).list("main"))
    }

    @Test
    fun `a guest's list is usable but never reaches the store`() {
        watchlists.add(GUEST_PROFILE_ID, MATRIX, nowMs = 1)

        assertEquals(listOf("The Matrix"), titles(GUEST_PROFILE_ID))
        assertNull(store.read())
        assertTrue(Watchlists(store).list(GUEST_PROFILE_ID).isEmpty())
    }

    @Test
    fun `a guest's list stays out of the store when someone else saves`() {
        watchlists.add(GUEST_PROFILE_ID, MATRIX, nowMs = 1)
        watchlists.add("main", DUNE, nowMs = 2)

        assertFalse(store.text()!!.contains("Matrix"))
        assertEquals(listOf("The Matrix"), titles(GUEST_PROFILE_ID))
    }

    @Test
    fun `a damaged store starts empty instead of failing`() {
        store.write("{not json".encodeToByteArray())

        assertTrue(Watchlists(store).list("main").isEmpty())
    }
}
