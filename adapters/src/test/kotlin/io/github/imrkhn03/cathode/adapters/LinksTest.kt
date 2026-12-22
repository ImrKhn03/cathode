package io.github.imrkhn03.cathode.adapters

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinksTest {
    private val adapter = AppAdapter(
        packageName = "com.example.app",
        name = "Example",
        links = AppLinks(
            search = IntentSpec(uri = "https://example.com/results?search_query={query}", targetPackage = "com.example.app"),
            openTitle = IntentSpec(uri = "example:track:{id}", action = "com.example.PLAY"),
        ),
    )

    @Test
    fun `a search fills the query into the template`() {
        assertEquals(
            LaunchIntent(VIEW_ACTION, "https://example.com/results?search_query=dark", "com.example.app"),
            adapter.searchIntent("dark"),
        )
    }

    @Test
    fun `spaces and reserved characters in a query are url-encoded`() {
        assertEquals(
            "https://example.com/results?search_query=tom%20%26%20jerry%3F%20a%2Fb%20%2B1%23x",
            adapter.searchIntent("tom & jerry? a/b +1#x")?.uri,
        )
    }

    @Test
    fun `text outside ascii is encoded as utf-8`() {
        assertEquals("https://example.com/results?search_query=%E0%A4%B6%E0%A5%8B%E0%A4%B2%E0%A5%87", adapter.searchIntent("शोले")?.uri)
    }

    @Test
    fun `letters, digits and unreserved marks pass through unchanged`() {
        assertEquals("example:track:4aAwy-AB_9.v~mq", adapter.openTitleIntent("4aAwy-AB_9.v~mq")?.uri)
    }

    @Test
    fun `opening a title keeps the link's own action and leaves the target open`() {
        assertEquals(LaunchIntent("com.example.PLAY", "example:track:42", null), adapter.openTitleIntent("42"))
    }

    @Test
    fun `an id cannot smuggle extra parameters into the link`() {
        assertEquals("example:track:1%26autoplay%3D1", adapter.openTitleIntent("1&autoplay=1")?.uri)
    }

    @Test
    fun `an adapter without links has no intents`() {
        val bare = AppAdapter(packageName = "com.example.app", name = "Example")
        assertNull(bare.searchIntent("dark"))
        assertNull(bare.openTitleIntent("42"))
    }
}
