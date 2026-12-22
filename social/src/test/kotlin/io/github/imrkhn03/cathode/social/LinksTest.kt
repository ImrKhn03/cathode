package io.github.imrkhn03.cathode.social

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {
    private fun key(text: String): String = checkNotNull(WebLink.parse(text)).key

    @Test
    fun `only http and https links with a host are accepted`() {
        assertEquals("https://videos.example/watch/1", WebLink.parse("  https://videos.example/watch/1 ")?.url)
        for (text in listOf("", "videos.example/watch", "file:///sdcard/a.mp4", "javascript:alert(1)", "intent://x#Intent;end", "https://", "https://a b.example/", "https://x.example/" + "a".repeat(2100))) {
            assertNull(text.take(30), WebLink.parse(text))
        }
    }

    @Test
    fun `every form of a youtube address for one video shares a key`() {
        val forms = listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://youtube.com/watch?list=PL1&v=dQw4w9WgXcQ&t=10s",
            "https://youtu.be/dQw4w9WgXcQ",
            "https://m.youtube.com/shorts/dQw4w9WgXcQ",
            "https://www.youtube.com/live/dQw4w9WgXcQ?feature=share",
        )
        assertEquals(setOf("youtube:dQw4w9WgXcQ"), forms.map(::key).toSet())
        assertNotEquals(key("https://youtu.be/dQw4w9WgXcQ"), key("https://youtu.be/aaaaaaaaaaa"))
    }

    @Test
    fun `other links match when only the scheme, host case, trailing slash or fragment differ`() {
        assertEquals(key("https://videos.example/clip?id=7"), key("http://Videos.Example/clip/?id=7#t=3"))
        assertNotEquals(key("https://videos.example/clip?id=7"), key("https://videos.example/clip?id=8"))
        assertNotEquals(key("https://videos.example/Clip"), key("https://videos.example/clip"))
    }

    @Test
    fun `youtube links are recognised by host`() {
        assertTrue(checkNotNull(WebLink.parse("https://www.youtube.com/@news/live")).youTube)
        assertFalse(checkNotNull(WebLink.parse("https://youtube.com.evil.example/watch?v=dQw4w9WgXcQ")).youTube)
    }
}
