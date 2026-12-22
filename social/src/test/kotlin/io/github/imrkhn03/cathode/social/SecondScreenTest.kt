package io.github.imrkhn03.cathode.social

import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.pairing.allows
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecondScreenTest {
    private val song = parseLrc(
        """
        [ti:Night Drive]
        [ar:The Lamps]
        [00:05.00]First line
        [00:10.50]Second line
        [01:02.250]Third line
        """.trimIndent(),
    )

    @Test
    fun `lyrics lines carry their times in milliseconds whether written as hundredths or thousandths`() {
        assertEquals(
            listOf(LyricLine(5_000, "First line"), LyricLine(10_500, "Second line"), LyricLine(62_250, "Third line")),
            song.lines,
        )
        assertEquals("Night Drive", song.title)
        assertEquals("The Lamps", song.artist)
    }

    @Test
    fun `a line is current from its own time until the next line starts`() {
        assertEquals("First line", song.lineAt(5_000)?.text)
        assertEquals("First line", song.lineAt(10_499)?.text)
        assertEquals("Second line", song.lineAt(10_500)?.text)
        assertEquals("Third line", song.lineAt(600_000)?.text)
    }

    @Test
    fun `nothing is current before the first line`() {
        assertNull(song.lineAt(4_999))
        assertEquals(-1, song.indexAt(0))
    }

    @Test
    fun `a line sung more than once appears at each of its times, in time order`() {
        val lyrics = parseLrc("[00:30.00][00:10.00]Chorus\n[00:20.00]Verse")
        assertEquals(listOf(10_000L to "Chorus", 20_000L to "Verse", 30_000L to "Chorus"), lyrics.lines.map { it.timeMs to it.text })
    }

    @Test
    fun `a positive offset shows every line earlier and never before the start`() {
        val lyrics = parseLrc("[offset:+1500]\n[00:01.00]Early\n[00:10.00]Later")
        assertEquals(listOf(0L, 8_500L), lyrics.lines.map { it.timeMs })
        assertEquals(listOf(11_000L), parseLrc("[offset:-1000]\n[00:10.00]Later").lines.map { it.timeMs })
    }

    @Test
    fun `a byte order mark, windows line endings, untimed text and word timings are not lyrics`() {
        val lyrics = parseLrc("\uFEFF[00:01.00]<00:01.00>Hello <00:01.50>there\r\n\r\nby someone\r\n[by:editor]\r\n[00:03]\r\n")
        assertEquals(listOf(LyricLine(1_000, "Hello there"), LyricLine(3_000, "")), lyrics.lines)
        assertTrue(parseLrc("no timestamps here").lines.isEmpty())
    }

    @Test
    fun `a question for the assistant carries the title, the episode and how far in the viewer is`() {
        val watching = Watching("Severance", season = 1, episode = 4, episodeTitle = "The You You Are", positionMs = 750_000, durationMs = 2_700_000)
        val prompt = ShowQuestion("Who is Ms. Casey?", watching).prompt()
        assertTrue(prompt, prompt.startsWith("The viewer is watching \"Severance\", season 1, episode 4 (\"The You You Are\"), and is 12:30 in of 45:00."))
        assertTrue(prompt, prompt.contains("reveal nothing that comes later"))
        assertTrue(prompt, prompt.endsWith("Question: Who is Ms. Casey?"))
    }

    @Test
    fun `a film past the hour gives its position in hours and a song names its artist`() {
        assertTrue(ShowQuestion("Who is that?", Watching("Heat", positionMs = 3_725_000)).prompt().contains("is 1:02:05 in."))
        assertTrue(ShowQuestion("What year?", Watching("Night Drive", artist = "The Lamps")).prompt().contains("\"Night Drive\" by The Lamps, and is 0:00 in."))
    }

    private class Sources {
        var creditCalls = 0
        var scoreCalls = 0
        val asked = mutableListOf<ShowQuestion>()
        val all = SecondScreenSources(
            credits = {
                creditCalls++
                Credits(cast = listOf(Credit("Adam Scott", "Mark")), crew = listOf(Credit("Ben Stiller", "Director")))
            },
            trivia = { listOf("Shot in New Jersey") },
            lyrics = { "[00:05.00]First\n[00:10.00]Second" },
            scorecard = {
                scoreCalls++
                Scorecard("Half time", listOf(ScoreLine("Home", "1"), ScoreLine("Away", "0")))
            },
        )
        val assistant = ShowAssistant {
            asked += it
            "A wellness counsellor."
        }
    }

    @Test
    fun `the remote is given cast, crew, trivia, the scorecard and the lyric line for the current position`() = runTest {
        val sources = Sources()
        val feature = SecondFeature({ Watching("Severance", season = 1, episode = 4, positionMs = 7_000) }, sources.all, sources.assistant)
        val content = feature.ask(GUS, "content")
        assertEquals("Severance", content.getValue("watching").text("title"))
        assertEquals(listOf("Adam Scott"), content.getValue("credits").texts("cast", "name"))
        assertEquals(listOf("Director"), content.getValue("credits").texts("crew", "role"))
        assertEquals(listOf("Shot in New Jersey"), content.getValue("trivia").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(0, content.getValue("lyrics").jsonObject.getValue("current").jsonPrimitive.int)
        assertEquals(listOf("First", "Second"), content.getValue("lyrics").texts("lines", "text"))
        assertEquals("Half time", content.getValue("scorecard").text("status"))
    }

    @Test
    fun `credits are fetched once per title while the live scorecard is fetched every time`() = runTest {
        val sources = Sources()
        var now = Watching("Severance", season = 1, episode = 4, positionMs = 1_000)
        val feature = SecondFeature({ now }, sources.all, sources.assistant)
        feature.ask(GUS, "content")
        now = now.copy(positionMs = 60_000)
        feature.ask(GUS, "content")
        assertEquals(1, sources.creditCalls)
        assertEquals(2, sources.scoreCalls)
        now = now.copy(episode = 5)
        feature.ask(GUS, "content")
        assertEquals(2, sources.creditCalls)
    }

    @Test
    fun `asking about the show tells the assistant where the viewer is and answers the asker`() = runTest {
        val sources = Sources()
        val feature = SecondFeature({ Watching("Severance", season = 1, episode = 4, positionMs = 750_000) }, sources.all, sources.assistant)
        val reply = feature.ask(GUS, "ask") { put("question", "  Who is Ms. Casey?  ") }
        assertEquals("A wellness counsellor.", reply.text("answer"))
        assertEquals(ShowQuestion("Who is Ms. Casey?", Watching("Severance", season = 1, episode = 4, positionMs = 750_000)), sources.asked.single())
    }

    @Test
    fun `with nothing playing there is nothing to show or ask about`() = runTest {
        val sources = Sources()
        val feature = SecondFeature({ null }, sources.all, sources.assistant)
        assertEquals(ErrorCode.NOT_FOUND, feature.refusal(GUS, "content"))
        assertEquals(ErrorCode.NOT_FOUND, feature.refusal(GUS, "ask") { put("question", "Who?") })
        assertTrue(sources.asked.isEmpty())
    }

    @Test
    fun `an empty or oversized question is refused before it reaches the assistant`() = runTest {
        val sources = Sources()
        val feature = SecondFeature({ Watching("Heat") }, sources.all, sources.assistant)
        assertEquals(ErrorCode.BAD_REQUEST, feature.refusal(GUS, "ask") { put("question", "   ") })
        assertEquals(ErrorCode.BAD_REQUEST, feature.refusal(GUS, "ask") { put("question", "x".repeat(501)) })
        assertEquals(ErrorCode.BAD_REQUEST, feature.refusal(GUS, "ask") { put("question", 7) })
        assertTrue(sources.asked.isEmpty())
    }

    @Test
    fun `a guest may read the second screen and ask about the show`() {
        val feature = SecondFeature({ null }, SecondScreenSources(), { "" })
        assertEquals(Permission.READ, feature.permission("content"))
        assertEquals(Permission.READ, feature.permission("ask"))
        assertTrue(DeviceRole.GUEST.allows(Permission.READ))
        assertNull(feature.permission("erase"))
    }
}
