package io.github.imrkhn03.cathode.library

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTest {
    @Test
    fun `timed lines are read in time order, with every tag on a line counted`() {
        val lines = parseLrc(
            """
            [ti:Song]
            [ar:Someone]
            [00:12.50]Second line
            [00:05.00][01:00.00]Chorus
            [00:20.123]Third
            """.trimIndent(),
        )
        assertEquals(
            listOf(LyricLine(5_000, "Chorus"), LyricLine(12_500, "Second line"), LyricLine(20_123, "Third"), LyricLine(60_000, "Chorus")),
            lines,
        )
    }

    @Test
    fun `an offset tag moves every line, positive meaning earlier`() {
        val lines = parseLrc("[offset:+500]\n[00:10.00]Hi\n")
        assertEquals(listOf(LyricLine(9_500, "Hi")), lines)
    }

    @Test
    fun `untimed text and broken tags are skipped`() {
        assertEquals(listOf(LyricLine(1_000, "ok")), parseLrc("plain words\n[xx:yy]nope\n[00:01.00]ok"))
    }

    @Test
    fun `the current line is the last one that has started`() {
        val lines = listOf(LyricLine(1_000, "a"), LyricLine(2_000, "b"), LyricLine(3_000, "c"))
        assertEquals(-1, lineAt(lines, 999))
        assertEquals(0, lineAt(lines, 1_000))
        assertEquals(1, lineAt(lines, 2_999))
        assertEquals(2, lineAt(lines, 60_000))
        assertEquals(-1, lineAt(emptyList(), 5_000))
    }

    private val requests = mutableListOf<HttpRequestData>()

    private fun lrcLib(vararg replies: Pair<HttpStatusCode, String>): LrcLib {
        var next = 0
        val engine = MockEngine { request ->
            requests += request
            val (status, body) = replies[minOf(next++, replies.size - 1)]
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        return LrcLib(HttpClient(engine))
    }

    @Test
    fun `the exact match is asked for by track, artist and length`() = runTest {
        val lyrics = lrcLib(HttpStatusCode.OK to """{"id":1,"syncedLyrics":"[00:01.00]La la","plainLyrics":"La la"}""")
            .synced(track = "Song", artist = "Someone", durationSec = 215)
        assertEquals(listOf(LyricLine(1_000, "La la")), lyrics)
        val url = requests.single().url
        assertEquals("/api/get", url.encodedPath)
        assertEquals("Song", url.parameters["track_name"])
        assertEquals("Someone", url.parameters["artist_name"])
        assertEquals("215", url.parameters["duration"])
        assertTrue(requests.single().headers[HttpHeaders.UserAgent].orEmpty().startsWith("Cathode"))
    }

    @Test
    fun `without an exact match, the first search result with timed lyrics is used`() = runTest {
        val lyrics = lrcLib(
            HttpStatusCode.NotFound to """{"code":404}""",
            HttpStatusCode.OK to """[{"id":2,"syncedLyrics":null},{"id":3,"syncedLyrics":"[00:02.00]Found"}]""",
        ).synced(track = "Song", artist = "Someone", durationSec = null)
        assertEquals(listOf(LyricLine(2_000, "Found")), lyrics)
        assertEquals("/api/search", requests.last().url.encodedPath)
    }

    @Test
    fun `no timed lyrics anywhere is null, not an error`() = runTest {
        val lyrics = lrcLib(HttpStatusCode.NotFound to "{}", HttpStatusCode.OK to "[]").synced("Song", "Someone", null)
        assertNull(lyrics)
    }

    @Test
    fun `a server error is null too, since lyrics are a nicety`() = runTest {
        assertNull(lrcLib(HttpStatusCode.InternalServerError to "oops").synced("Song", "Someone", 100))
    }
}
