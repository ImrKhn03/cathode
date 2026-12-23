package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchingTest {
    @Test
    fun `every common shape of a YouTube video link opens that video on the TV page`() {
        val expected = "https://www.youtube.com/tv#/watch?v=dQw4w9WgXcQ"
        listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://youtube.com/watch?v=dQw4w9WgXcQ&t=42s",
            "https://m.youtube.com/watch?feature=share&v=dQw4w9WgXcQ",
            "https://youtu.be/dQw4w9WgXcQ?si=abc",
            "https://www.youtube.com/shorts/dQw4w9WgXcQ",
            "https://www.youtube.com/live/dQw4w9WgXcQ",
            "https://music.youtube.com/watch?v=dQw4w9WgXcQ",
            "  http://www.youtube.com/watch?v=dQw4w9WgXcQ  ",
        ).forEach { assertEquals(it, expected, youTubeTvUrl(it)) }
    }

    @Test
    fun `a playlist stays a playlist`() {
        assertEquals(
            "https://www.youtube.com/tv#/watch?v=dQw4w9WgXcQ&list=PL1234567890",
            youTubeTvUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL1234567890"),
        )
        assertEquals("https://www.youtube.com/tv#/watch?list=PL1234567890", youTubeTvUrl("https://www.youtube.com/playlist?list=PL1234567890"))
    }

    @Test
    fun `a YouTube search link opens the same search on the TV page`() {
        assertEquals(
            "https://www.youtube.com/tv#/search?q=lofi%20hip%20hop",
            youTubeTvUrl("https://www.youtube.com/results?search_query=lofi+hip%20hop"),
        )
        assertNull(youTubeTvUrl("https://www.youtube.com/results"))
        assertNull(youTubeTvUrl("https://www.youtube.com/results?search_query="))
    }

    @Test
    fun `words to search YouTube for survive the trip to the TV page, whatever they hold`() {
        assertEquals(
            "https://www.youtube.com/tv#/search?q=tom%20%26%20jerry%20%231%3F",
            youTubeTvUrl(youTubeSearchLink("tom & jerry #1?")),
        )
        assertEquals(
            "https://www.youtube.com/tv#/search?q=%E0%A4%97%E0%A4%BE%E0%A4%A8%E0%A4%BE",
            youTubeTvUrl(youTubeSearchLink("गाना")),
        )
    }

    @Test
    fun `the TV page's search screen is told apart from its other screens`() {
        assertTrue(youTubeTvSearching("https://www.youtube.com/tv#/search"))
        assertTrue(youTubeTvSearching("https://www.youtube.com/tv#/search?q=lofi"))
        assertFalse(youTubeTvSearching("https://www.youtube.com/tv#/watch?v=dQw4w9WgXcQ"))
        assertFalse(youTubeTvSearching("https://www.youtube.com/tv"))
        assertFalse(youTubeTvSearching("https://example.com/tv#/search"))
    }

    @Test
    fun `links that are not a YouTube video are left alone`() {
        listOf(
            "https://www.youtube.com/",
            "https://www.youtube.com/@channel",
            "https://www.youtube.com/watch",
            "https://youtu.be/",
            "https://notyoutube.com/watch?v=dQw4w9WgXcQ",
            "https://www.youtube.com.evil.example/watch?v=dQw4w9WgXcQ",
            "javascript:alert(1)",
            "https://www.youtube.com/watch?v=<script>",
            "not a link",
        ).forEach { assertNull(it, youTubeTvUrl(it)) }
    }

    @Test
    fun `leaving part way through remembers the place, newest first`() {
        val first = resumeBookAfter(emptyList(), "a", positionMs = 60_000, durationMs = 600_000, nowMs = 1)
        val second = resumeBookAfter(first, "b", positionMs = 30_000, durationMs = null, nowMs = 2)
        assertEquals(listOf(ResumeEntry("b", 30_000, 2), ResumeEntry("a", 60_000, 1)), second)
        val again = resumeBookAfter(second, "a", positionMs = 90_000, durationMs = 600_000, nowMs = 3)
        assertEquals(listOf(ResumeEntry("a", 90_000, 3), ResumeEntry("b", 30_000, 2)), again)
    }

    @Test
    fun `finishing or barely starting a title forgets it`() {
        val book = listOf(ResumeEntry("a", 60_000, 1))
        assertEquals(emptyList<ResumeEntry>(), resumeBookAfter(book, "a", positionMs = 595_000, durationMs = 600_000, nowMs = 2))
        assertEquals(emptyList<ResumeEntry>(), resumeBookAfter(book, "a", positionMs = 1_000, durationMs = 600_000, nowMs = 2))
    }

    @Test
    fun `the oldest place is dropped once the book is full`() {
        val full = (1..3).fold(emptyList<ResumeEntry>()) { book, n ->
            resumeBookAfter(book, "t$n", positionMs = 60_000, durationMs = null, nowMs = n.toLong(), max = 3)
        }
        val after = resumeBookAfter(full, "t4", positionMs = 60_000, durationMs = null, nowMs = 4, max = 3)
        assertEquals(listOf("t4", "t3", "t2"), after.map { it.key })
    }

    @Test
    fun `the book survives being written and read back, including keys with tabs in them`() {
        val book = listOf(ResumeEntry("https://nas.local/a b.mkv", 61_000, 5), ResumeEntry("odd\tkey", 7_000, 4))
        assertEquals(book, decodeResumeBook(encodeResumeBook(book)))
    }

    @Test
    fun `damaged lines are skipped`() {
        val text = "61000\t5\tgood\nnope\n-1\t2\tnegative\n12\tx\tbad-time\n7000\t4\t"
        assertEquals(listOf(ResumeEntry("good", 61_000, 5)), decodeResumeBook(text))
        assertEquals(emptyList<ResumeEntry>(), decodeResumeBook(""))
    }

    @Test
    fun `a video's picture comes from YouTube's picture server and odd ids get none`() {
        assertEquals("https://i.ytimg.com/vi/aqz-KE-bpKQ/hqdefault.jpg", youTubeThumbnailUrl("aqz-KE-bpKQ"))
        assertNull(youTubeThumbnailUrl("../../etc/passwd"))
        assertNull(youTubeThumbnailUrl(""))
    }

    @Test
    fun `the video a TV page address is showing`() {
        assertEquals("aqz-KE-bpKQ", youTubeTvVideoId("https://www.youtube.com/tv#/watch?v=aqz-KE-bpKQ&list=PL1"))
        assertNull(youTubeTvVideoId("https://www.youtube.com/tv#/browse"))
        assertNull(youTubeTvVideoId("https://evil.example/tv#/watch?v=aqz-KE-bpKQ"))
    }

    @Test
    fun `a video another app sends to the phone's YouTube app is caught for the TV page`() {
        val video = "http://www.youtube.com/watch?v=dQw4w9WgXcQ"
        assertEquals(video, youTubeLinkToCatch(YOUTUBE_PACKAGE, video))
        val search = "https://www.youtube.com/results?search_query=lofi+hip+hop"
        assertEquals(search, youTubeLinkToCatch(YOUTUBE_PACKAGE, search))
    }

    @Test
    fun `the phone's YouTube app opens as usual when the TV page has nothing to show for it`() {
        assertNull(youTubeLinkToCatch(YOUTUBE_PACKAGE, null))
        assertNull(youTubeLinkToCatch(YOUTUBE_PACKAGE, "https://www.youtube.com/@somechannel"))
        assertNull(youTubeLinkToCatch(YOUTUBE_PACKAGE, "https://accounts.google.com/signin"))
    }

    @Test
    fun `a YouTube link opened in any other app is left alone`() {
        assertNull(youTubeLinkToCatch("io.github.imrkhn03.cathode", "https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(youTubeLinkToCatch("com.android.chrome", "https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
    }
}
