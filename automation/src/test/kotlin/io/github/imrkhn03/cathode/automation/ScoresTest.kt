package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.protocol.Command
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class ScoresTest {
    private val policy = PollPolicy(idleMs = 5 * MINUTE, liveMs = 30 * SECOND, maxMs = 30 * MINUTE, lateStartMs = 15 * MINUTE)

    private fun match(
        home: String,
        away: String,
        status: MatchStatus,
        startsAtMs: Long = START,
        id: String = "$home-$away",
    ) = Match(id = id, competition = "League", home = home, away = away, status = status, startsAtMs = startsAtMs)

    private class Rig(scope: TestScope, policy: PollPolicy, teams: List<String>) {
        var feed: List<Match> = emptyList()
        var down = false
        var polls = 0
        val started = mutableListOf<String>()
        val settings = tickerSettings(MemoryStore()).also { it.set(TickerSettings(teams = teams)) }
        val toasts = ToastQueue(scope.wallClock(), scope.backgroundScope, playing = { false })
        val watcher = ScoreWatcher(
            source = {
                polls++
                if (down) error("offline")
                feed
            },
            settings = settings.value,
            toasts = toasts,
            clock = scope.wallClock(),
            policy = policy,
            onMatchStarted = { started += it.id },
        )
    }

    @Test
    fun `a feed is read with its scores, status, start and where to watch`() {
        val feed = """
            {"matches":[
              {"id":"m1","competition":"IPL","home":"Mumbai","away":"Chennai","homeScore":"182/4","status":"LIVE",
               "start":"2026-12-21T19:30:00+05:30","detail":"18.2 ov","watch":"https://example.com/live/m1","app":"in.startv.hotstar"},
              {"home":"Arsenal","away":"Chelsea","homeScore":2,"awayScore":1,"status":"finished","start":1798000000000}
            ]}
        """.trimIndent()
        assertEquals(
            listOf(
                Match(
                    id = "m1",
                    competition = "IPL",
                    home = "Mumbai",
                    away = "Chennai",
                    homeScore = "182/4",
                    awayScore = null,
                    status = MatchStatus.LIVE,
                    startsAtMs = at("2026-12-21T14:00:00Z"),
                    detail = "18.2 ov",
                    watchUri = "https://example.com/live/m1",
                    watchApp = "in.startv.hotstar",
                ),
                Match(
                    id = "|Arsenal|Chelsea|1798000000000",
                    competition = "",
                    home = "Arsenal",
                    away = "Chelsea",
                    homeScore = "2",
                    awayScore = "1",
                    status = MatchStatus.FINISHED,
                    startsAtMs = 1798000000000,
                ),
            ),
            parseScoreFeed(feed),
        )
    }

    @Test
    fun `a bare list of matches is a feed too`() {
        val matches = parseScoreFeed("""[{"home":"A","away":"B","status":"scheduled","start":"2026-12-21T10:00:00Z"}]""")
        assertEquals(listOf(MatchStatus.SCHEDULED to START), matches.map { it.status to it.startsAtMs })
    }

    @Test
    fun `entries that are not matches are left out and the rest are kept`() {
        val feed = """
            [
              {"home":"A","away":"B","status":"live","start":"2026-12-21T10:00:00Z"},
              {"home":"A","status":"live","start":"2026-12-21T10:00:00Z"},
              {"home":"A","away":"B","status":"extra time maybe","start":"2026-12-21T10:00:00Z"},
              {"home":"A","away":"B","status":"live","start":"next Tuesday"},
              {"home":{"name":"A"},"away":"B","status":"live","start":"2026-12-21T10:00:00Z"},
              "noise", 42, null
            ]
        """.trimIndent()
        assertEquals(1, parseScoreFeed(feed).size)
    }

    @Test
    fun `only web links and package names are taken as ways to watch`() {
        fun watching(watch: String, app: String) = parseScoreFeed(
            """[{"home":"A","away":"B","status":"live","start":1,"watch":"$watch","app":"$app"}]""",
        ).single()
        val unsafe = watching("intent://x#Intent;end", "not a package")
        assertNull(unsafe.watchUri)
        assertNull(unsafe.watchApp)
        assertNull(unsafe.switchCommand())
        assertNull(watching("file:///sdcard/x", "x").watchUri)
        assertEquals("com.jio.jioplay.tv", watching("javascript:alert(1)", "com.jio.jioplay.tv").watchApp)
    }

    @Test
    fun `something that is not a feed is an error, not an empty day`() {
        assertThrows(FeedException::class.java) { parseScoreFeed("<html>502 Bad Gateway</html>") }
        assertThrows(FeedException::class.java) { parseScoreFeed("""{"error":"quota"}""") }
        assertThrows(FeedException::class.java) { parseScoreFeed("7") }
    }

    @Test
    fun `the feed is fetched from the address the user set`() = runTest {
        val asked = mutableListOf<String>()
        var url: String? = "https://scores.example/feed.json"
        val source = JsonFeedScoreSource(url = { url }) { address ->
            asked += address
            """[{"home":"A","away":"B","status":"live","start":1}]"""
        }
        assertEquals(listOf("A"), source.matches().map { it.home })
        assertEquals(listOf("https://scores.example/feed.json"), asked)
        url = null
        assertEquals(emptyList<Match>(), source.matches())
        assertEquals(1, asked.size)
    }

    @Test
    fun `switching to a match opens its link, or else its app`() {
        val linked = match("A", "B", MatchStatus.LIVE).copy(watchUri = "https://example.com/m", watchApp = "com.example.tv")
        assertEquals(Command.Open("https://example.com/m", title = "A v B"), linked.switchCommand())
        assertEquals(Command.Launch("com.example.tv"), linked.copy(watchUri = null).switchCommand())
    }

    @Test
    fun `team settings are tidied and bad ones refused`() {
        val settings = TickerSettings(feedUrl = "  https://scores.example/f.json ", teams = listOf(" Arsenal ", "arsenal", "", "Mumbai"))
        assertEquals(TickerSettings("https://scores.example/f.json", listOf("Arsenal", "Mumbai")), settings.validated())
        assertThrows(IllegalArgumentException::class.java) { TickerSettings(feedUrl = "file:///etc/hosts").validated() }
        assertEquals(listOf("Mumbai"), settings.validated().unfollowing("ARSENAL").teams)
        assertEquals(listOf("Arsenal", "Mumbai"), settings.validated().following("mumbai").validated().teams)
    }

    @Test
    fun `followed matches come live first, then upcoming by start, then the most recent results`() {
        val all = listOf(
            match("Arsenal", "Old", MatchStatus.FINISHED, START - 48 * HOUR),
            match("Arsenal", "Recent", MatchStatus.FINISHED, START - 2 * HOUR),
            match("Arsenal", "Later", MatchStatus.SCHEDULED, START + 48 * HOUR),
            match("Soon", "ARSENAL", MatchStatus.SCHEDULED, START + HOUR),
            match("Arsenal", "Now", MatchStatus.LIVE),
            match("Arsenal", "Rain", MatchStatus.POSTPONED),
            match("Other", "Teams", MatchStatus.LIVE),
        )
        assertEquals(
            listOf("Now", "Soon", "Later", "Recent", "Old", "Rain"),
            followedMatches(all, listOf("arsenal")).map { if (it.home == "Arsenal") it.away else it.home },
        )
    }

    @Test
    fun `the ticker line shows the score and the minute of a live match`() {
        val live = match("Arsenal", "Chelsea", MatchStatus.LIVE).copy(homeScore = "2", awayScore = "1", detail = "67'")
        assertEquals("Arsenal 2 – 1 Chelsea · 67'", tickerLine(live, ZoneOffset.UTC, START))
        val cricket = match("Mumbai", "Chennai", MatchStatus.LIVE).copy(homeScore = "182/4", detail = "18.2 ov")
        assertEquals("Mumbai 182/4 – Chennai · 18.2 ov", tickerLine(cricket, ZoneOffset.UTC, START))
    }

    @Test
    fun `the ticker line shows when an upcoming match starts in the viewer's time`() {
        val india = ZoneId.of("Asia/Kolkata")
        val tonight = match("Mumbai", "Chennai", MatchStatus.SCHEDULED, at("2026-12-21T14:00:00Z"))
        assertEquals("Mumbai v Chennai · 19:30", tickerLine(tonight, india, START))
        val saturday = tonight.copy(startsAtMs = at("2026-12-26T14:00:00Z"))
        assertEquals("Mumbai v Chennai · Sat 19:30", tickerLine(saturday, india, START))
    }

    @Test
    fun `the ticker line marks results and postponements`() {
        val done = match("Arsenal", "Chelsea", MatchStatus.FINISHED).copy(homeScore = "2", awayScore = "1")
        assertEquals("Arsenal 2 – 1 Chelsea · Final", tickerLine(done, ZoneOffset.UTC, START))
        assertEquals("Arsenal v Chelsea · Postponed", tickerLine(match("Arsenal", "Chelsea", MatchStatus.POSTPONED), ZoneOffset.UTC, START))
    }

    @Test
    fun `polling is slow on a quiet day and fast while a followed match is live`() {
        assertEquals(5 * MINUTE, nextPollDelayMs(policy, failures = 0, followedLive = false))
        assertEquals(30 * SECOND, nextPollDelayMs(policy, failures = 0, followedLive = true))
    }

    @Test
    fun `the next poll lands on a followed kick-off that is close`() {
        assertEquals(2 * MINUTE, nextPollDelayMs(policy, 0, followedLive = false, nextFollowedStartInMs = 2 * MINUTE))
        assertEquals(5 * MINUTE, nextPollDelayMs(policy, 0, followedLive = false, nextFollowedStartInMs = 3 * HOUR))
        assertEquals(30 * SECOND, nextPollDelayMs(policy, 0, followedLive = false, nextFollowedStartInMs = 5 * SECOND))
        assertEquals(30 * SECOND, nextPollDelayMs(policy, 0, followedLive = false, nextFollowedStartInMs = -4 * MINUTE))
    }

    @Test
    fun `each failure in a row doubles the wait up to the longest one`() {
        assertEquals(
            listOf(10 * MINUTE, 20 * MINUTE, 30 * MINUTE, 30 * MINUTE),
            (1..4).map { nextPollDelayMs(policy, failures = it, followedLive = false) },
        )
        assertEquals(
            listOf(1 * MINUTE, 2 * MINUTE, 4 * MINUTE, 8 * MINUTE, 16 * MINUTE, 30 * MINUTE, 30 * MINUTE),
            (1..7).map { nextPollDelayMs(policy, failures = it, followedLive = true) },
        )
        assertEquals(30 * MINUTE, nextPollDelayMs(policy, failures = 500, followedLive = true))
    }

    @Test
    fun `a followed team's match starting raises a toast that switches to it, once`() = runTest {
        val rig = Rig(this, policy, teams = listOf("Mumbai"))
        val game = match("Mumbai", "Chennai", MatchStatus.SCHEDULED, START + HOUR).copy(watchApp = "in.startv.hotstar")
        rig.feed = listOf(game, match("Delhi", "Pune", MatchStatus.LIVE))
        rig.watcher.poll()
        assertNull(rig.toasts.current.value)
        rig.feed = listOf(game.copy(status = MatchStatus.LIVE))
        rig.watcher.poll()
        val toast = rig.toasts.current.value!!
        assertEquals("Mumbai v Chennai has started", toast.title)
        assertEquals("League", toast.body)
        assertEquals(ToastAction("Switch to it", Command.Launch("in.startv.hotstar")), toast.action)
        assertEquals(listOf("Mumbai-Chennai"), rig.started)
        rig.toasts.dismiss()
        advance(HOUR)
        rig.watcher.poll()
        assertNull(rig.toasts.current.value)
        assertEquals(1, rig.started.size)
    }

    @Test
    fun `a match nobody follows starts without a word`() = runTest {
        val rig = Rig(this, policy, teams = listOf("Mumbai"))
        rig.feed = listOf(match("Delhi", "Pune", MatchStatus.LIVE))
        assertEquals(5 * MINUTE, rig.watcher.poll())
        assertNull(rig.toasts.current.value)
        assertEquals(rig.feed, rig.watcher.matches.value)
    }

    @Test
    fun `the watcher polls faster while a followed match is live and slows when it ends`() = runTest {
        val rig = Rig(this, policy, teams = listOf("Mumbai"))
        val game = match("Mumbai", "Chennai", MatchStatus.LIVE)
        rig.feed = listOf(game)
        assertEquals(30 * SECOND, rig.watcher.poll())
        rig.feed = listOf(game.copy(status = MatchStatus.FINISHED))
        assertEquals(5 * MINUTE, rig.watcher.poll())
    }

    @Test
    fun `the watcher backs off while the feed is down, keeps the last scores and recovers`() = runTest {
        val rig = Rig(this, policy, teams = listOf("Mumbai"))
        val game = match("Mumbai", "Chennai", MatchStatus.LIVE)
        rig.feed = listOf(game)
        rig.watcher.poll()
        rig.down = true
        assertEquals(listOf(MINUTE, 2 * MINUTE, 4 * MINUTE), (1..3).map { rig.watcher.poll() })
        assertEquals(listOf(game), rig.watcher.matches.value)
        rig.down = false
        assertEquals(30 * SECOND, rig.watcher.poll())
    }

    @Test
    fun `a kick-off that is long overdue no longer earns fast polling`() = runTest {
        val rig = Rig(this, policy, teams = listOf("Mumbai"))
        rig.feed = listOf(match("Mumbai", "Chennai", MatchStatus.SCHEDULED, START + 2 * MINUTE))
        assertEquals(2 * MINUTE, rig.watcher.poll())
        advance(5 * MINUTE)
        assertEquals(30 * SECOND, rig.watcher.poll())
        advance(15 * MINUTE)
        assertEquals(5 * MINUTE, rig.watcher.poll())
    }

    @Test
    fun `the watcher keeps its own time and asks again at once when the followed teams change`() = runTest {
        val rig = Rig(this, policy, teams = emptyList())
        rig.feed = listOf(match("Mumbai", "Chennai", MatchStatus.LIVE))
        backgroundScope.launch { rig.watcher.run() }
        advance(10 * MINUTE)
        assertEquals("one at the start and one every five minutes", 3, rig.polls)
        advance(MINUTE)
        rig.settings.update { it.following("Chennai") }
        runCurrent()
        assertEquals(4, rig.polls)
        assertEquals("Mumbai v Chennai has started", rig.toasts.current.value?.title)
        advance(90 * SECOND)
        assertEquals("live matches are asked about every thirty seconds", 7, rig.polls)
    }
}
