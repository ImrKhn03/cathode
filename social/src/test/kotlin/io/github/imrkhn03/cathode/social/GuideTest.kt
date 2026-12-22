package io.github.imrkhn03.cathode.social

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideTest {
    private fun entry(name: String, chno: Int? = null) = PlaylistEntry(name, "http://streams.example/$name", chno = chno)

    private fun numbers(channels: List<Channel>): List<Pair<Int, String>> = channels.map { it.number to it.name }

    private val news = YouTubeChannel(2, "News Live", "https://www.youtube.com/watch?v=aaaaaaaaaaa")
    private val three = GuideState(playlist = listOf(entry("one"), entry("two"), entry("three")))

    private class Tuner(var working: Boolean = true) : ChannelTuner {
        val tuned = mutableListOf<String>()

        override suspend fun tune(channel: Channel): Boolean {
            if (working) tuned += channel.name
            return working
        }
    }

    @Test
    fun `channels without numbers are numbered in playlist order`() {
        assertEquals(listOf(1 to "one", 2 to "two", 3 to "three"), numbers(three.channels))
    }

    @Test
    fun `a playlist's own numbers are kept and the others take the lowest free numbers`() {
        val channels = numberChannels(listOf(entry("bbc", 101), entry("a"), entry("b", 2), entry("c")))
        assertEquals(listOf(1 to "a", 2 to "b", 3 to "c", 101 to "bbc"), numbers(channels))
    }

    @Test
    fun `a number claimed twice stays with the first channel and the second is numbered in order`() {
        val channels = numberChannels(listOf(entry("first", 7), entry("second", 7), entry("third")))
        assertEquals(listOf(1 to "second", 2 to "third", 7 to "first"), numbers(channels))
    }

    @Test
    fun `a youtube stream keeps the number the user gave it and playlist channels move aside`() {
        val channels = numberChannels(listOf(entry("one"), entry("claims two", 2), entry("three")), listOf(news))
        assertEquals(listOf(1 to "one", 2 to "News Live", 3 to "claims two", 4 to "three"), numbers(channels))
        assertEquals(ChannelSource.YOUTUBE, channels[1].source)
    }

    @Test
    fun `channel up wraps from the last to the first and channel down from the first to the last`() {
        val onLast = three.tuned(three.channels.last())
        val onFirst = three.tuned(three.channels.first())
        assertEquals("one", onLast.up()?.name)
        assertEquals("three", onFirst.down()?.name)
        assertEquals("two", onFirst.up()?.name)
        assertEquals("two", onLast.down()?.name)
    }

    @Test
    fun `with nothing tuned up starts at the first channel and down at the last`() {
        assertEquals("one", three.up()?.name)
        assertEquals("three", three.down()?.name)
        assertNull(GuideState().up())
        assertNull(GuideState().down())
    }

    @Test
    fun `last channel swaps between the two most recent and ignores tuning the same channel again`() {
        val (one, two, last) = three.channels
        val watched = three.tuned(one).tuned(last).tuned(last)
        assertEquals(one, watched.previousChannel)
        val back = watched.tuned(one)
        assertEquals(last, back.previousChannel)
        assertNull(three.tuned(two).previousChannel)
    }

    @Test
    fun `favourites follow the channel when a new playlist renumbers it`() {
        val liked = three.favourite(three.channels[2], on = true)
        val reordered = liked.copy(playlist = listOf(entry("three"), entry("zero"), entry("one")))
        assertEquals(listOf(1 to "three"), numbers(reordered.favouriteChannels))
        assertTrue(liked.favourite(three.channels[2], on = false).favouriteChannels.isEmpty())
    }

    @Test
    fun `mapping a youtube stream to a taken youtube number replaces the stream that was there`() {
        val other = YouTubeChannel(2, "Sport Live", "https://www.youtube.com/watch?v=bbbbbbbbbbb")
        assertEquals(listOf(other), GuideState().withYouTube(news).withYouTube(other).youTube)
        assertEquals(listOf(news.copy(number = 9)), GuideState().withYouTube(news).withYouTube(news.copy(number = 9)).youTube)
    }

    @Test
    fun `the guide comes back after a restart`() = runTest {
        val store = MemoryStore()
        val guide = ChannelGuide(store, Tuner())
        guide.importPlaylist("#EXTINF:-1,One\nhttp://streams.example/one\n#EXTINF:-1,Two\nhttp://streams.example/two")
        guide.mapYouTube(5, "News Live", "https://youtu.be/aaaaaaaaaaa")
        guide.setFavourite(2, on = true)
        guide.tune(1)
        guide.tune(5)

        val restarted = ChannelGuide(store, Tuner()).state.value
        assertEquals(listOf(1 to "One", 2 to "Two", 5 to "News Live"), numbers(restarted.channels))
        assertEquals(listOf("Two"), restarted.favouriteChannels.map { it.name })
        assertEquals("News Live", restarted.currentChannel?.name)
        assertEquals("One", restarted.previousChannel?.name)
    }

    @Test
    fun `stored state that cannot be read starts an empty guide`() {
        val guide = ChannelGuide(MemoryStore("{not json".encodeToByteArray()), Tuner())
        assertEquals(GuideState(), guide.state.value)
    }

    @Test
    fun `tuning walks the tuner through the channels`() = runTest {
        val tuner = Tuner()
        val guide = ChannelGuide(MemoryStore(), tuner)
        guide.importPlaylist("http://streams.example/a.ts\nhttp://streams.example/b.ts\nhttp://streams.example/c.ts")
        guide.tune(2)
        guide.up()
        guide.up()
        guide.down()
        guide.last()
        assertEquals(listOf("b", "c", "a", "c", "a"), tuner.tuned)
    }

    @Test
    fun `a stream that will not start leaves the channel where it was`() = runTest {
        val tuner = Tuner()
        val guide = ChannelGuide(MemoryStore(), tuner)
        guide.importPlaylist("http://streams.example/a.ts\nhttp://streams.example/b.ts")
        guide.tune(1)
        tuner.working = false
        assertEquals(TuneResult.TunerFailed, guide.tune(2))
        assertEquals("a", guide.state.value.currentChannel?.name)
        assertEquals(TuneResult.NoSuchChannel, guide.tune(40))
        assertEquals(TuneResult.NoSuchChannel, guide.last())
    }

    @Test
    fun `a playlist with no channels leaves the guide as it was`() = runTest {
        val guide = ChannelGuide(MemoryStore(), Tuner())
        guide.importPlaylist("http://streams.example/a.ts")
        assertTrue(guide.importPlaylist("<html>login required</html>").entries.isEmpty())
        assertEquals(listOf(1 to "a"), numbers(guide.state.value.channels))
    }

    @Test
    fun `only youtube links with a real channel number can be mapped`() = runTest {
        val guide = ChannelGuide(MemoryStore(), Tuner())
        assertNull(guide.mapYouTube(3, "Not YouTube", "https://vimeo.example/live"))
        assertNull(guide.mapYouTube(0, "No Number", "https://www.youtube.com/@news/live"))
        assertEquals(3, guide.mapYouTube(3, "News", "https://www.youtube.com/@news/live")?.number)
        assertTrue(guide.unmapYouTube(3))
        assertTrue(guide.state.value.channels.isEmpty())
    }
}
