package io.github.imrkhn03.cathode.social

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyQueueTest {
    private fun link(text: String): WebLink = checkNotNull(WebLink.parse(text))

    private fun PartyQueue.with(guest: String, video: String, limit: Int? = null): PartyQueue =
        (add(guest, guest.uppercase(), link("https://videos.example/$video"), video, limit) as AddResult.Added).queue

    private fun PartyQueue.waiting(): List<String> = upcoming.map { it.title }

    private fun playingWith(vararg guests: String): PartyQueue =
        guests.fold(PartyQueue().with(guests.first(), "song")) { queue, guest -> queue.join(guest) }

    @Test
    fun `the first video starts playing and the next ones wait in the order they came`() {
        val queue = PartyQueue().with("a", "one").with("b", "two").with("c", "three")
        assertEquals("one", queue.current?.title)
        assertEquals(listOf("two", "three"), queue.waiting())
    }

    @Test
    fun `a guest who queues several videos takes turns with everyone else`() {
        val queue = PartyQueue()
            .with("a", "a1").with("a", "a2").with("a", "a3")
            .with("b", "b1").with("b", "b2")
            .with("c", "c1")
        assertEquals("a1", queue.current?.title)
        assertEquals(listOf("b1", "c1", "a2", "b2", "a3"), queue.waiting())
    }

    @Test
    fun `the same video is refused while it is playing or waiting, whichever form its link takes`() {
        val queue = PartyQueue()
            .add("a", "A", link("https://www.youtube.com/watch?v=dQw4w9WgXcQ"), "Playing", null).let { (it as AddResult.Added).queue }
            .add("a", "A", link("https://videos.example/clip"), "Waiting", null).let { (it as AddResult.Added).queue }
        val short = queue.add("b", "B", link("https://youtu.be/dQw4w9WgXcQ?t=42"), "Same song", null)
        val slash = queue.add("b", "B", link("http://VIDEOS.example/clip/#top"), "Same clip", null)
        assertEquals("Playing", (short as AddResult.Duplicate).existing.title)
        assertEquals("Waiting", (slash as AddResult.Duplicate).existing.title)
    }

    @Test
    fun `a video that has played can be queued again`() {
        val played = PartyQueue().with("a", "one").advance()
        assertNull(played.current)
        assertEquals("one", played.with("b", "one").current?.title)
    }

    @Test
    fun `a guest at the limit is refused until one of theirs leaves the queue`() {
        val full = PartyQueue().with("b", "playing").with("a", "a1", limit = 2).with("a", "a2", limit = 2)
        assertEquals(AddResult.LimitReached(2), full.add("a", "A", link("https://videos.example/a3"), "a3", 2))
        assertTrue(full.add("b", "B", link("https://videos.example/b1"), "b1", 2) is AddResult.Added)
        assertEquals(listOf("a2", "a3"), full.advance().with("a", "a3", limit = 2).waiting())
    }

    @Test
    fun `with four active guests two votes are not enough and the third skips`() {
        val queue = playingWith("a", "b", "c", "d").with("b", "next")
        val two = queue.voteSkip("a").voteSkip("b")
        assertEquals("song", two.current?.title)
        assertEquals(3, two.skipVotesNeeded)
        assertEquals("next", two.voteSkip("c").current?.title)
    }

    @Test
    fun `with three active guests the second vote skips`() {
        val queue = playingWith("a", "b", "c")
        assertEquals("song", queue.voteSkip("a").current?.title)
        assertNull(queue.voteSkip("a").voteSkip("b").current)
    }

    @Test
    fun `with two active guests half is not enough`() {
        val queue = playingWith("a", "b")
        assertEquals("song", queue.voteSkip("a").current?.title)
        assertNull(queue.voteSkip("a").voteSkip("b").current)
    }

    @Test
    fun `voting twice counts once`() {
        val queue = playingWith("a", "b", "c").voteSkip("a").voteSkip("a")
        assertEquals("song", queue.current?.title)
        assertEquals(1, queue.skipVotes.size)
    }

    @Test
    fun `a vote from someone new makes them an active guest`() {
        val queue = playingWith("a", "b").voteSkip("c")
        assertEquals(setOf("a", "b", "c"), queue.active)
        assertEquals("song", queue.current?.title)
    }

    @Test
    fun `votes start again for the next video`() {
        val queue = playingWith("a", "b", "c").with("a", "next").voteSkip("a").voteSkip("b")
        assertEquals("next", queue.current?.title)
        assertTrue(queue.skipVotes.isEmpty())
    }

    @Test
    fun `a guest leaving lowers the votes needed and takes their own vote away`() {
        val voted = playingWith("a", "b", "c", "d").voteSkip("a").voteSkip("b")
        assertNull(voted.leave("c").current)
        val withoutVoter = voted.leave("a")
        assertEquals("song", withoutVoter.current?.title)
        assertEquals(setOf("b"), withoutVoter.skipVotes)
    }

    @Test
    fun `removing the video on screen moves on to the next and removing a waiting one leaves the rest`() {
        val queue = PartyQueue().with("a", "one").with("b", "two").with("c", "three")
        assertEquals("two", queue.remove(checkNotNull(queue.current).id).current?.title)
        assertEquals(listOf("three"), queue.remove(queue.upcoming.first().id).waiting())
    }

    @Test
    fun `moving a video puts it at the asked place, and past the end means last`() {
        val queue = PartyQueue().with("a", "one").with("b", "two").with("c", "three").with("d", "four")
        val four = queue.upcoming.last().id
        assertEquals(listOf("four", "two", "three"), queue.move(four, 0).waiting())
        assertEquals(listOf("three", "four", "two"), queue.move(queue.upcoming.first().id, 99).waiting())
    }

    @Test
    fun `the queue is empty after the last video`() {
        val ended = PartyQueue().with("a", "one").advance()
        assertNull(ended.current)
        assertTrue(ended.upcoming.isEmpty())
    }
}
