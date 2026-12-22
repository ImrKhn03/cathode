package io.github.imrkhn03.cathode.social

import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.pairing.allows
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveFeatureTest {
    private val playlist = """
        #EXTM3U
        #EXTINF:-1 tvg-chno="5" group-title="News" tvg-logo="https://logos.example/news.png",News
        http://provider.example/user/secret-password/news.ts
        #EXTINF:-1,Films
        http://provider.example/user/secret-password/films.ts
        #EXTINF:-1,Sport
        http://provider.example/user/secret-password/sport.ts
    """.trimIndent()

    private class Live {
        val tuned = mutableListOf<Int>()
        var working = true
        val store = MemoryStore()
        val feature = LiveFeature(
            ChannelGuide(store) { channel ->
                if (working) tuned += channel.number
                working
            },
        )

        suspend fun loaded(text: String): Live = apply { feature.ask(OWNER, "import") { put("text", text) } }
    }

    private fun TestScope.listen(live: Live): List<FeatureEvent> {
        val events = mutableListOf<FeatureEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { live.feature.events.collect { events += it } }
        return events
    }

    @Test
    fun `a guest can tune and read the guide and cannot change it`() {
        val feature = Live().feature
        val actions = listOf("import", "channels", "favourites", "tune", "up", "down", "last", "favourite", "mapYouTube", "unmapYouTube")
        val reachable = actions.filter { DeviceRole.GUEST.allows(checkNotNull(feature.permission(it))) }
        assertEquals(listOf("channels", "favourites", "tune", "up", "down", "last"), reachable)
        assertEquals(listOf(Permission.READ, Permission.READ) + List(4) { Permission.NAVIGATE }, reachable.map { feature.permission(it) })
        assertEquals(setOf(Permission.MANAGE), (actions - reachable.toSet()).map { feature.permission(it) }.toSet())
        assertNull(feature.permission("record"))
    }

    @Test
    fun `importing a playlist numbers its channels and reports what was read`() = runTest {
        val live = Live()
        val reply = live.feature.ask(OWNER, "import") { put("text", playlist + "\n#EXTINF:-1,No Address") }
        assertEquals(3 to 1, reply.getValue("imported").jsonPrimitive.int to reply.getValue("skipped").jsonPrimitive.int)
        val channels = live.feature.ask(GUS, "channels")
        assertEquals(listOf("1" to "Films", "2" to "Sport", "5" to "News"), channels.texts("list", "number").zip(channels.texts("list", "name")))
    }

    @Test
    fun `stream addresses never reach a remote`() = runTest {
        val live = Live().loaded(playlist)
        val events = listen(live)
        val replies = listOf(
            live.feature.ask(GUS, "channels"),
            live.feature.ask(GUS, "tune") { put("number", 5) },
            live.feature.ask(GUS, "favourites"),
        )
        assertTrue(events.isNotEmpty())
        assertFalse((replies.map { it.toString() } + events.map { it.data.toString() }).any { "secret-password" in it })
        assertEquals("https://logos.example/news.png", replies[1].text("logo"))
        assertTrue(live.store.bytes!!.decodeToString().contains("secret-password"))
    }

    @Test
    fun `a typed number tunes that channel and every remote hears about it`() = runTest {
        val live = Live().loaded(playlist)
        val events = listen(live)
        val reply = live.feature.ask(GUS, "tune") { put("number", 5) }
        assertEquals("News", reply.text("name"))
        assertEquals("News", reply.text("group"))
        assertEquals(listOf(5), live.tuned)
        val heard = events.last()
        assertNull(heard.to)
        assertEquals("live.state", heard.data.text("type"))
        assertEquals("News", heard.data.jsonObject.getValue("current").text("name"))
    }

    @Test
    fun `a number with no channel, or one that is not a channel number, is refused`() = runTest {
        val live = Live().loaded(playlist)
        assertEquals(ErrorCode.NOT_FOUND, live.feature.refusal(GUS, "tune") { put("number", 4) })
        assertEquals(ErrorCode.BAD_REQUEST, live.feature.refusal(GUS, "tune") { put("number", 0) })
        assertEquals(ErrorCode.BAD_REQUEST, live.feature.refusal(GUS, "tune") { put("number", "5") })
        assertEquals(ErrorCode.BAD_REQUEST, live.feature.refusal(GUS, "tune"))
        assertTrue(live.tuned.isEmpty())
    }

    @Test
    fun `up and down wrap around the guide and last goes back`() = runTest {
        val live = Live().loaded(playlist)
        live.feature.ask(GUS, "tune") { put("number", 5) }
        assertEquals("Films", live.feature.ask(GUS, "up").text("name"))
        assertEquals("News", live.feature.ask(GUS, "down").text("name"))
        assertEquals("Films", live.feature.ask(GUS, "last").text("name"))
        assertEquals(listOf(5, 1, 5, 1), live.tuned)
    }

    @Test
    fun `with no channels or no earlier channel there is nowhere to go`() = runTest {
        val empty = Live()
        assertEquals(ErrorCode.NOT_FOUND, empty.feature.refusal(GUS, "up"))
        assertEquals(ErrorCode.NOT_FOUND, empty.feature.refusal(GUS, "down"))
        val live = Live().loaded(playlist)
        live.feature.ask(GUS, "tune") { put("number", 1) }
        assertEquals(ErrorCode.NOT_FOUND, live.feature.refusal(GUS, "last"))
    }

    @Test
    fun `a stream that will not start is reported and the channel stays`() = runTest {
        val live = Live().loaded(playlist)
        live.feature.ask(GUS, "tune") { put("number", 1) }
        live.working = false
        assertEquals(ErrorCode.UNAVAILABLE, live.feature.refusal(GUS, "tune") { put("number", 2) })
        assertEquals("Films", live.feature.ask(GUS, "channels").getValue("current").text("name"))
    }

    @Test
    fun `favourites are marked in the guide and listed on their own`() = runTest {
        val live = Live().loaded(playlist)
        val marked = live.feature.ask(OWNER, "favourite") {
            put("number", 2)
            put("on", true)
        }
        assertEquals("true", marked.text("favourite"))
        assertEquals(listOf("Sport"), live.feature.ask(GUS, "favourites").texts("list", "name"))
        assertEquals(listOf("false", "true", "false"), live.feature.ask(GUS, "channels").texts("list", "favourite"))
        live.feature.ask(OWNER, "favourite") {
            put("number", 2)
            put("on", false)
        }
        assertTrue(live.feature.ask(GUS, "favourites").texts("list", "name").isEmpty())
        assertEquals(ErrorCode.NOT_FOUND, live.feature.refusal(OWNER, "favourite") { put("number", 9); put("on", true) })
    }

    @Test
    fun `a youtube live stream takes the number the user gives it`() = runTest {
        val live = Live().loaded(playlist)
        val mapped = live.feature.ask(OWNER, "mapYouTube") {
            put("number", 1)
            put("name", "Rolling News")
            put("url", "https://www.youtube.com/watch?v=aaaaaaaaaaa")
        }
        assertEquals("youtube", mapped.text("source"))
        val channels = live.feature.ask(GUS, "channels")
        assertEquals(listOf("Rolling News", "Films", "Sport", "News"), channels.texts("list", "name"))
        assertEquals(listOf("1", "2", "3", "5"), channels.texts("list", "number"))
        assertEquals(ErrorCode.BAD_REQUEST, live.feature.refusal(OWNER, "mapYouTube") { put("number", 7); put("name", "Other"); put("url", "https://videos.example/live") })
        live.feature.ask(OWNER, "unmapYouTube") { put("number", 1) }
        assertEquals(ErrorCode.NOT_FOUND, live.feature.refusal(OWNER, "unmapYouTube") { put("number", 1) })
        assertEquals(listOf("Films", "Sport", "News"), live.feature.ask(GUS, "channels").texts("list", "name"))
    }

    @Test
    fun `text that is not a playlist is refused and the guide is kept`() = runTest {
        val live = Live().loaded(playlist)
        assertEquals(ErrorCode.BAD_REQUEST, live.feature.refusal(OWNER, "import") { put("text", "<html>Subscription expired</html>") })
        assertEquals(ErrorCode.BAD_REQUEST, live.feature.refusal(OWNER, "import"))
        assertEquals(3, live.feature.ask(GUS, "channels").getValue("channels").jsonPrimitive.int)
    }
}
