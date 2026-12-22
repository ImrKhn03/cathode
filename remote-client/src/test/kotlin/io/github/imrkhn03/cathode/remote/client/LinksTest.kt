package io.github.imrkhn03.cathode.remote.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinksTest {
    @Test
    fun `a shared link is found inside the text around it`() {
        assertEquals(
            "https://youtu.be/dQw4w9WgXcQ?t=42",
            extractLink("Watch this: https://youtu.be/dQw4w9WgXcQ?t=42 it is great"),
        )
    }

    @Test
    fun `the full stop that ends a sentence is not part of the link`() {
        assertEquals("https://example.com/a", extractLink("See https://example.com/a."))
        assertEquals("https://example.com/a", extractLink("(https://example.com/a)"))
    }

    @Test
    fun `the first of several links is the one sent`() {
        assertEquals("http://one.example/x", extractLink("http://one.example/x and https://two.example/y"))
    }

    @Test
    fun `text without a web link has nothing to send`() {
        assertNull(extractLink("just some words"))
        assertNull(extractLink(""))
        assertNull(extractLink(null))
    }

    @Test
    fun `only web links are accepted`() {
        assertNull(webLink("file:///sdcard/video.mp4"))
        assertNull(webLink("content://media/external/video/1"))
        assertNull(webLink("javascript:alert(1)"))
        assertNull(webLink("https://"))
        assertNull(webLink("https://exa mple.com"))
        assertEquals("HTTPS://Example.com/Path", webLink(" HTTPS://Example.com/Path "))
    }

    @Test
    fun `a link longer than the TV accepts is refused`() {
        assertNull(webLink("https://example.com/" + "a".repeat(2048)))
    }

    @Test
    fun `a typed address without a scheme is taken to be https`() {
        assertEquals("https://youtu.be/abc", typedLink("youtu.be/abc"))
        assertEquals("https://example.com", typedLink("  example.com "))
        assertEquals("http://example.com/x", typedLink("http://example.com/x"))
    }

    @Test
    fun `typed words that are not an address are refused`() {
        assertNull(typedLink("stranger things"))
        assertNull(typedLink("localhost"))
        assertNull(typedLink(""))
    }
}
