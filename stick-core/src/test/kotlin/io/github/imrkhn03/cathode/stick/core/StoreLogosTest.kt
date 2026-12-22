package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StoreLogosTest {
    @Test
    fun `a package name becomes its store page`() {
        assertEquals(
            "https://play.google.com/store/apps/details?id=com.netflix.mediaclient&hl=en&gl=US",
            storePageUrl("com.netflix.mediaclient"),
        )
    }

    @Test
    fun `anything that is not a package name has no store page`() {
        assertNull(storePageUrl("netflix"))
        assertNull(storePageUrl("com.netflix&id=evil"))
        assertNull(storePageUrl("../etc"))
    }

    @Test
    fun `the icon is the page's og image asked for at the wanted size`() {
        val page = """<head><meta property="og:image" content="https://play-lh.googleusercontent.com/AbC-12_x=s0-br30"></head>"""
        assertEquals("https://play-lh.googleusercontent.com/AbC-12_x=s256", storeIconUrl(page, 256))
    }

    @Test
    fun `an image without a size suffix still gets one`() {
        val page = """<meta property="og:image" content="https://play-lh.googleusercontent.com/AbC">"""
        assertEquals("https://play-lh.googleusercontent.com/AbC=s128", storeIconUrl(page, 128))
    }

    @Test
    fun `an image on any other host is refused`() {
        val page = """<meta property="og:image" content="https://evil.example/play-lh.googleusercontent.com/x">"""
        assertNull(storeIconUrl(page, 256))
    }

    @Test
    fun `an image over plain http is refused`() {
        val page = """<meta property="og:image" content="http://play-lh.googleusercontent.com/AbC">"""
        assertNull(storeIconUrl(page, 256))
    }

    @Test
    fun `a host that only starts with the icon host is refused`() {
        val page = """<meta property="og:image" content="https://play-lh.googleusercontent.com.evil.example/AbC">"""
        assertNull(storeIconUrl(page, 256))
    }

    @Test
    fun `a page with no og image has no icon`() {
        assertNull(storeIconUrl("<html><title>Not found</title></html>", 256))
    }
}
