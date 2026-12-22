package io.github.imrkhn03.cathode.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZoneOffset

class ViewingHistoryTest {
    private val store = MemoryStore()
    private val history = ViewingHistory(store, ZoneOffset.UTC)

    private fun resumable(profileId: String = "main") = history.continueWatching(profileId).map { it.title }

    private fun watch(profileId: String, app: String, fromMs: Long, minutes: Int) {
        for (minute in 0..minutes) {
            history.observe(profileId, playing("Film", positionMs = minute * MINUTE, app = app), fromMs + minute * MINUTE)
        }
        history.observe(profileId, null, fromMs + minutes * MINUTE)
    }

    @Test
    fun `a title left part way is offered again where it stopped`() {
        history.observe("main", playing("Dune", positionMs = 40 * MINUTE, durationMs = 155 * MINUTE), MONDAY)

        assertEquals(
            listOf(ContinueWatching("com.netflix.mediaclient", "Dune", 40 * MINUTE, 155 * MINUTE, MONDAY)),
            history.continueWatching("main"),
        )
    }

    @Test
    fun `a title is finished at 95 percent and leaves the row`() {
        history.observe("main", playing("Dune", positionMs = 50 * MINUTE), MONDAY)
        history.observe("main", playing("Heat", positionMs = 95 * MINUTE - 1), MONDAY + 1)
        assertEquals(listOf("Heat", "Dune"), resumable())

        history.observe("main", playing("Heat", positionMs = 95 * MINUTE), MONDAY + 2)

        assertEquals(listOf("Dune"), resumable())
    }

    @Test
    fun `under a minute of a title is not worth resuming`() {
        history.observe("main", playing("Dune", positionMs = MINUTE - 1), MONDAY)
        assertTrue(resumable().isEmpty())

        history.observe("main", playing("Dune", positionMs = MINUTE), MONDAY + 1)
        assertEquals(listOf("Dune"), resumable())
    }

    @Test
    fun `starting a title over does not lose the place until it has played a minute`() {
        history.observe("main", playing("Dune", positionMs = 40 * MINUTE), MONDAY)

        history.observe("main", playing("Dune", positionMs = 5_000), MONDAY + MINUTE)

        assertEquals(40 * MINUTE, history.continueWatching("main").single().positionMs)
    }

    @Test
    fun `songs, clips and live streams are not listed`() {
        history.observe("main", playing("A song", positionMs = 2 * MINUTE, durationMs = 5 * MINUTE - 1), MONDAY)
        history.observe("main", playing("Live news", positionMs = 30 * MINUTE, durationMs = null), MONDAY + 1)
        history.observe("main", playing(null, positionMs = 30 * MINUTE), MONDAY + 2)
        history.observe("main", playing("  ", positionMs = 30 * MINUTE), MONDAY + 3)

        assertTrue(resumable().isEmpty())
    }

    @Test
    fun `the most recently watched is first and each title is listed once`() {
        history.observe("main", playing("Dune", positionMs = 10 * MINUTE), MONDAY)
        history.observe("main", playing("Heat", positionMs = 10 * MINUTE), MONDAY + MINUTE)
        history.observe("main", playing("Dune", positionMs = 20 * MINUTE), MONDAY + 2 * MINUTE)

        assertEquals(listOf("Dune", "Heat"), resumable())
        assertEquals(20 * MINUTE, history.continueWatching("main").first().positionMs)
    }

    @Test
    fun `the same title in two apps is two entries`() {
        history.observe("main", playing("Dune", positionMs = 10 * MINUTE, app = "com.netflix.mediaclient"), MONDAY)
        history.observe("main", playing("Dune", positionMs = 30 * MINUTE, app = "in.startv.hotstar"), MONDAY + 1)

        assertEquals(listOf("in.startv.hotstar", "com.netflix.mediaclient"), history.continueWatching("main").map { it.app })
    }

    @Test
    fun `the row keeps the thirty most recent titles`() {
        for (n in 1..35) history.observe("main", playing("Film $n", positionMs = 10 * MINUTE), MONDAY + n)

        assertEquals(30, resumable().size)
        assertEquals("Film 35", resumable().first())
        assertEquals("Film 6", resumable().last())
    }

    @Test
    fun `each profile has its own history and it survives a restart`() {
        history.observe("main", playing("Dune", positionMs = 10 * MINUTE), MONDAY)
        history.observe("zoya", playing("Bluey", positionMs = 6 * MINUTE, durationMs = 7 * MINUTE), MONDAY + 1)

        val reloaded = ViewingHistory(store, ZoneOffset.UTC)

        assertEquals(listOf("Dune"), reloaded.continueWatching("main").map { it.title })
        assertEquals(listOf("Bluey"), reloaded.continueWatching("zoya").map { it.title })
    }

    @Test
    fun `a guest's viewing is never written`() {
        history.observe(GUEST_PROFILE_ID, playing("Dune", positionMs = 10 * MINUTE), MONDAY)
        history.observe(GUEST_PROFILE_ID, playing("Dune", positionMs = 11 * MINUTE), MONDAY + MINUTE)

        assertEquals(listOf("Dune"), resumable(GUEST_PROFILE_ID))
        assertNull(store.read())
    }

    @Test
    fun `hours are counted per app and per profile for the week`() {
        watch("main", "com.netflix.mediaclient", fromMs = MONDAY + 20 * HOUR, minutes = 90)
        watch("main", "com.google.android.youtube", fromMs = MONDAY + 30 * HOUR, minutes = 30)
        watch("zoya", "com.netflix.mediaclient", fromMs = MONDAY + 40 * HOUR, minutes = 45)

        assertEquals(
            listOf(
                WeekStats(
                    weekStart = "2026-12-14",
                    profiles = listOf(
                        ProfileHours("main", 2.0, listOf(AppHours("com.netflix.mediaclient", 1.5), AppHours("com.google.android.youtube", 0.5))),
                        ProfileHours("zoya", 0.75, listOf(AppHours("com.netflix.mediaclient", 0.75))),
                    ),
                ),
            ),
            history.weeklyStats(),
        )
    }

    @Test
    fun `weeks are listed newest first and only as many as asked for`() {
        watch("main", "com.netflix.mediaclient", fromMs = MONDAY - 14 * 24 * HOUR, minutes = 60)
        watch("main", "com.netflix.mediaclient", fromMs = MONDAY - 7 * 24 * HOUR, minutes = 60)
        watch("main", "com.netflix.mediaclient", fromMs = MONDAY, minutes = 60)

        assertEquals(listOf("2026-12-14", "2026-12-07", "2026-11-30"), history.weeklyStats().map { it.weekStart })
        assertEquals(listOf("2026-12-14", "2026-12-07"), history.weeklyStats(weeks = 2).map { it.weekStart })
    }

    @Test
    fun `time spent paused does not count`() {
        history.observe("main", playing("Dune", positionMs = 10 * MINUTE), MONDAY)
        history.observe("main", playing("Dune", positionMs = 12 * MINUTE, playing = false), MONDAY + 2 * MINUTE)
        history.observe("main", playing("Dune", positionMs = 12 * MINUTE, playing = false), MONDAY + 4 * MINUTE)
        history.observe("main", playing("Dune", positionMs = 12 * MINUTE), MONDAY + 60 * MINUTE)
        history.observe("main", null, MONDAY + 61 * MINUTE)

        assertEquals(3 * MINUTE, history.all.value.getValue("main").weeks.getValue("2026-12-14").getValue("com.netflix.mediaclient"))
    }

    @Test
    fun `a silence up to five minutes counts in full and a longer one only as far as the position moved`() {
        val previous = Observation("main", playing("Dune", positionMs = 0), MONDAY)

        assertEquals(5 * MINUTE, watchedMs(previous, playing("Dune", positionMs = 5 * MINUTE), MONDAY + 5 * MINUTE))
        assertEquals(30 * MINUTE, watchedMs(previous, playing("Dune", positionMs = 30 * MINUTE), MONDAY + 8 * HOUR))
        assertEquals(0, watchedMs(previous, playing("Heat", positionMs = 30 * MINUTE), MONDAY + 8 * HOUR))
        assertEquals(0, watchedMs(previous, null, MONDAY + 8 * HOUR))
        assertEquals(0, watchedMs(previous, playing("Dune", positionMs = 0), MONDAY + 8 * HOUR))
    }

    @Test
    fun `a skip forward cannot count for more than the time that passed`() {
        val previous = Observation("main", playing("Dune", positionMs = 0), MONDAY)

        assertEquals(10 * MINUTE, watchedMs(previous, playing("Dune", positionMs = 90 * MINUTE), MONDAY + 10 * MINUTE))
    }

    @Test
    fun `double speed covers the film in half the watching time`() {
        val previous = Observation("main", playing("Dune", positionMs = 0, speed = 2f), MONDAY)

        assertEquals(30 * MINUTE, watchedMs(previous, playing("Dune", positionMs = 60 * MINUTE), MONDAY + 8 * HOUR))
    }

    @Test
    fun `viewing that runs past monday midnight is split between the two weeks`() {
        history.observe("main", playing("Dune", positionMs = 0), MONDAY - 20 * MINUTE)
        history.observe("main", playing("Dune", positionMs = 50 * MINUTE), MONDAY + 30 * MINUTE)

        val weeks = history.all.value.getValue("main").weeks
        assertEquals(30 * MINUTE, weeks.getValue("2026-12-14").getValue("com.netflix.mediaclient"))
        assertEquals(20 * MINUTE, weeks.getValue("2026-12-07").getValue("com.netflix.mediaclient"))
    }

    @Test
    fun `time is credited to whoever was watching when it passed`() {
        history.observe("main", playing("Dune", positionMs = 10 * MINUTE), MONDAY)
        history.observe("zoya", playing("Dune", positionMs = 12 * MINUTE), MONDAY + 2 * MINUTE)
        history.observe("zoya", null, MONDAY + 3 * MINUTE)

        val stats = history.weeklyStats().single().profiles.associate { it.profileId to it.totalHours }
        assertEquals(mapOf("main" to 0.03, "zoya" to 0.02), stats)
    }

    @Test
    fun `a week starts on monday in the tv's own time zone`() {
        val kolkata = ZoneId.of("Asia/Kolkata")

        assertEquals("2026-12-14", weekStart(MONDAY, ZoneOffset.UTC).toString())
        assertEquals("2026-12-07", weekStart(MONDAY - 1, ZoneOffset.UTC).toString())
        assertEquals("2026-12-14", weekStart(MONDAY - 5 * HOUR, kolkata).toString())
        assertEquals("2026-12-14", weekStart(MONDAY + 6 * 24 * HOUR, ZoneOffset.UTC).toString())
    }

    @Test
    fun `forgetting a profile removes its history`() {
        history.observe("zoya", playing("Bluey", positionMs = 10 * MINUTE), MONDAY)

        history.forget("zoya")

        assertTrue(history.continueWatching("zoya").isEmpty())
        assertTrue(ViewingHistory(store, ZoneOffset.UTC).continueWatching("zoya").isEmpty())
    }
}
