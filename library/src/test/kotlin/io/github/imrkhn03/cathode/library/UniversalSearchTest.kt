package io.github.imrkhn03.cathode.library

import io.github.imrkhn03.cathode.protocol.AppCategory
import io.github.imrkhn03.cathode.protocol.AppEntry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UniversalSearchTest {
    private val netflix = AppEntry("com.netflix.mediaclient", "Netflix", AppCategory.STREAMING)
    private val spotify = AppEntry("com.spotify.music", "Spotify", AppCategory.MUSIC)
    private val network = SettingsPage("network", "Network", keywords = listOf("wifi", "ethernet"))
    private val sound = SettingsPage("sound", "Sound", keywords = listOf("volume", "dialogue boost"))
    private val news = LiveChannel("ndtv", "NDTV 24x7", number = 101)
    private val holiday = LocalMedia("https://stick.local/media/42", "Goa holiday", LocalMediaKind.VIDEO)

    private fun source(name: String, delayMs: Long = 0, answer: suspend (String) -> List<SearchResult>) = object : SearchSource {
        override val name = name
        override suspend fun search(query: String): List<SearchResult> {
            delay(delayMs)
            return answer(query)
        }
    }

    private fun everything(titles: TitleSource = FakeTitles()) = UniversalSearch(
        listOf(
            TitleSearchSource(titles),
            AppSearchSource { listOf(netflix, spotify) },
            SettingsSearchSource(listOf(network, sound)),
            ChannelSearchSource { listOf(news) },
            LocalMediaSearchSource { query -> listOf(holiday).filter { it.title.contains(query, ignoreCase = true) } },
            YouTubeSearchSource(),
        ),
    )

    @Test
    fun `one query reaches titles, people, apps, settings, channels, local media and youtube`() = runTest {
        val titles = FakeTitles()
        titles.people = listOf(PersonSummary(1, "Neil Nitin"), PersonSummary(2, "Keanu Reeves"))
        val search = UniversalSearch(
            listOf(
                TitleSearchSource(titles),
                AppSearchSource { listOf(netflix, spotify) },
                SettingsSearchSource(listOf(network, sound)),
                ChannelSearchSource { listOf(news) },
                LocalMediaSearchSource { listOf(LocalMedia("https://stick.local/media/7", "Nepal trek", LocalMediaKind.PHOTO)) },
                YouTubeSearchSource(),
            ),
        )

        val outcome = search.search("  n  ")

        assertEquals("n", outcome.query)
        assertEquals(
            setOf("title", "person", "app", "setting", "channel", "media", "link"),
            outcome.results.map { it.kindName() }.toSet(),
        )
        assertTrue(outcome.failedSources.isEmpty())
        assertEquals(listOf("n"), titles.searched)
    }

    @Test
    fun `an app whose name starts with the query outranks a title that only contains it`() = runTest {
        val titles = object : TitleSource by FakeTitles() {
            override suspend fun search(query: String) = TitleSearch(
                titles = listOf(MATRIX.copy(title = "The Net"), MATRIX.copy(id = TitleId(TitleKind.FILM, 9), title = "Internet Famous")),
                people = emptyList(),
            )
        }

        val labels = everything(titles).search("net").results.map { it.label }

        assertEquals(listOf("Netflix", "Network", "The Net", "Internet Famous", "Search YouTube for \"net\""), labels)
    }

    @Test
    fun `the exact name comes first whatever kind it is`() = runTest {
        val labels = everything().search("dune").results.map { it.label }

        assertEquals("Dune", labels.first())
    }

    @Test
    fun `settings are found by keyword and channels by number`() = runTest {
        assertEquals(SearchResult.Setting(network), everything().search("wifi").results.first())
        assertEquals(SearchResult.Channel(news), everything().search("101").results.first())
    }

    @Test
    fun `accents and case do not matter`() {
        assertEquals(100, matchScore("pokemon", "Pokémon"))
        assertEquals(80, matchScore("STRANGER", "Stranger Things"))
        assertEquals(60, matchScore("things", "Stranger Things"))
        assertEquals(40, matchScore("range", "Stranger Things"))
        assertEquals(0, matchScore("dune", "Stranger Things"))
        assertEquals(0, matchScore("", "Stranger Things"))
    }

    @Test
    fun `youtube is offered as a search link with the query encoded`() = runTest {
        val link = YouTubeSearchSource().search("lo-fi beats & rain").single() as SearchResult.Link

        assertEquals("https://www.youtube.com/results?search_query=lo-fi+beats+%26+rain", link.uri)
    }

    @Test
    fun `a failing source is named and the others still answer`() = runTest {
        val titles = FakeTitles().apply { failure = TitleFailure.UNAVAILABLE }

        val outcome = everything(titles).search("netflix")

        assertEquals(listOf("titles"), outcome.failedSources)
        assertEquals(SearchResult.App(netflix), outcome.results.first())
    }

    @Test
    fun `a slow source is cut off at the timeout and the others still answer`() = runTest {
        val search = UniversalSearch(
            listOf(
                source("slow", delayMs = 60_000) { listOf(SearchResult.App(spotify)) },
                source("quick", delayMs = 100) { listOf(SearchResult.App(netflix)) },
            ),
            timeoutMs = 2_000,
        )

        val outcome = search.search("netflix")

        assertEquals(listOf(SearchResult.App(netflix)), outcome.results)
        assertEquals(listOf("slow"), outcome.failedSources)
        assertEquals(2_000, currentTime)
    }

    @Test
    fun `sources are asked at the same time, not one after another`() = runTest {
        val search = UniversalSearch(
            listOf(
                source("a", delayMs = 1_000) { listOf(SearchResult.App(netflix)) },
                source("b", delayMs = 1_000) { listOf(SearchResult.App(spotify)) },
                source("c", delayMs = 1_000) { emptyList() },
            ),
        )

        search.search("s")

        assertEquals(1_000, currentTime)
    }

    @Test
    fun `a source that times out inside itself does not sink the search`() = runTest {
        val search = UniversalSearch(
            listOf(
                source("own-timeout") { withTimeout(10) { delay(1_000) }; emptyList() },
                source("apps") { listOf(SearchResult.App(netflix)) },
            ),
        )

        val outcome = search.search("netflix")

        assertEquals(listOf("own-timeout"), outcome.failedSources)
        assertEquals(listOf(SearchResult.App(netflix)), outcome.results)
    }

    @Test
    fun `cancelling the search stops it`() = runTest {
        val search = UniversalSearch(listOf(source("slow", delayMs = 1_000) { emptyList() }))
        val running = async { search.search("x") }
        runCurrent()

        running.cancelAndJoin()

        assertTrue(running.isCancelled)
    }

    @Test
    fun `an empty query asks nobody`() = runTest {
        val titles = FakeTitles()

        val outcome = everything(titles).search("   ")

        assertTrue(outcome.results.isEmpty())
        assertTrue(titles.searched.isEmpty())
    }

    @Test
    fun `the same result from two sources is listed once and the list is capped`() = runTest {
        val many = (1..80).map { SearchResult.Channel(LiveChannel("c$it", "News $it")) }
        val search = UniversalSearch(
            listOf(source("a") { many + SearchResult.App(netflix) }, source("b") { listOf(SearchResult.App(netflix)) }),
            limit = 10,
        )

        val results = search.search("news").results

        assertEquals(10, results.size)
        assertEquals(1, UniversalSearch(listOf(source("a") { listOf(SearchResult.App(netflix)) }, source("b") { listOf(SearchResult.App(netflix)) })).search("net").results.size)
    }

    private fun SearchResult.kindName(): String = when (this) {
        is SearchResult.Title -> "title"
        is SearchResult.Person -> "person"
        is SearchResult.App -> "app"
        is SearchResult.Setting -> "setting"
        is SearchResult.Channel -> "channel"
        is SearchResult.Media -> "media"
        is SearchResult.Link -> "link"
    }
}
