package io.github.imrkhn03.cathode.social

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistTest {
    @Test
    fun `an entry carries its attributes, its display name and the address on the next line`() {
        val parsed = parsePlaylist(
            """
            #EXTM3U
            #EXTINF:-1 tvg-id="bbc1.uk" tvg-name="BBC 1" tvg-logo="https://logos.example/bbc1.png" group-title="News" tvg-chno="101",BBC One HD
            https://streams.example/bbc1/index.m3u8
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                PlaylistEntry(
                    name = "BBC One HD",
                    url = "https://streams.example/bbc1/index.m3u8",
                    tvgId = "bbc1.uk",
                    tvgName = "BBC 1",
                    logo = "https://logos.example/bbc1.png",
                    group = "News",
                    chno = 101,
                ),
            ),
            parsed.entries,
        )
        assertEquals(0, parsed.skipped)
    }

    @Test
    fun `a byte order mark, windows line endings, blank lines and comments are passed over`() {
        val text = "\uFEFF#EXTM3U\r\n\r\n# a note\r\n#EXTINF:-1,One\r\n\r\n#EXTVLCOPT:network-caching=1000\r\nhttp://streams.example/one\r\n   \r\n#EXTINF:0,Two\r\nrtmp://streams.example/two\r\n"
        val parsed = parsePlaylist(text)
        assertEquals(listOf("One" to "http://streams.example/one", "Two" to "rtmp://streams.example/two"), parsed.entries.map { it.name to it.url })
        assertEquals(0, parsed.skipped)
    }

    @Test
    fun `a comma inside a quoted attribute does not cut the name short`() {
        val entry = parsePlaylist("#EXTINF:-1 group-title=\"News, UK\" tvg-id=sky,Sky News, Live\nhttp://streams.example/sky").entries.single()
        assertEquals("News, UK", entry.group)
        assertEquals("sky", entry.tvgId)
        assertEquals("Sky News, Live", entry.name)
    }

    @Test
    fun `a missing display name falls back to the tvg name, then to the file in the address`() {
        val entries = parsePlaylist(
            """
            #EXTINF:-1 tvg-name="Named By Tag",
            http://streams.example/a
            #EXTINF:-1 group-title="Sport, Live"
            http://streams.example/live/arena.m3u8?token=abc
            http://streams.example/plain/radio.ts
            """.trimIndent(),
        ).entries
        assertEquals(listOf("Named By Tag", "arena", "radio"), entries.map { it.name })
        assertEquals("Sport, Live", entries[1].group)
    }

    @Test
    fun `an entry with no address is skipped and the next one is still read`() {
        val parsed = parsePlaylist(
            """
            #EXTINF:-1,Lost
            #EXTINF:-1,Kept
            http://streams.example/kept
            #EXTINF:-1,Cut Off
            """.trimIndent(),
        )
        assertEquals(listOf("Kept"), parsed.entries.map { it.name })
        assertEquals(2, parsed.skipped)
    }

    @Test
    fun `addresses the TV cannot play are skipped`() {
        val parsed = parsePlaylist(
            """
            #EXTINF:-1,Local File
            file:///sdcard/secret.mp4
            #EXTINF:-1,Relative
            videos/movie.mp4
            #EXTINF:-1,Script
            javascript:alert(1)
            #EXTINF:-1,Two Words
            http://streams.example/a b
            #EXTINF:-1,Good
            udp://239.0.0.1:1234
            """.trimIndent(),
        )
        assertEquals(listOf("Good"), parsed.entries.map { it.name })
        assertEquals(4, parsed.skipped)
    }

    @Test
    fun `a channel number that is not a whole number from 1 to 9999 is ignored`() {
        val entries = parsePlaylist(
            listOf("5.1", "0", "abc", "10000", "42").mapIndexed { index, chno ->
                "#EXTINF:-1 tvg-chno=\"$chno\",C$index\nhttp://streams.example/$index"
            }.joinToString("\n"),
        ).entries
        assertEquals(listOf(null, null, null, null, 42), entries.map { it.chno })
    }

    @Test
    fun `the same address twice is one channel`() {
        val parsed = parsePlaylist("#EXTINF:-1,First\nhttp://streams.example/x\n#EXTINF:-1,Again\nhttp://streams.example/x")
        assertEquals(listOf("First"), parsed.entries.map { it.name })
        assertEquals(1, parsed.skipped)
    }

    @Test
    fun `a quote that is never closed still yields the channel`() {
        val entry = parsePlaylist("#EXTINF:-1 tvg-id=\"ok\" tvg-name=\"Broken,Channel Nine\nhttp://streams.example/nine").entries.single()
        assertEquals("Channel Nine", entry.name)
        assertEquals("ok", entry.tvgId)
        assertNull(entry.tvgName)
    }

    @Test
    fun `text that is not a playlist yields no channels`() {
        assertTrue(parsePlaylist("").entries.isEmpty())
        assertTrue(parsePlaylist("<html><body>404 Not Found</body></html>").entries.isEmpty())
        assertTrue(parsePlaylist("#EXTM3U\n#EXTINF:\n#EXTINF").entries.isEmpty())
    }
}
