package io.github.imrkhn03.cathode.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PresenceTest {
    private fun RoomWatch.feed(fromMs: Long, toMs: Long, people: Int): List<RoomChange> =
        (fromMs..toMs step 250).mapNotNull { see(it, people) }

    @Test
    fun `the first reading sets the state without reporting a change`() {
        val room = RoomWatch()
        assertEquals(emptyList<RoomChange>(), room.feed(0, 15_000, 0))
        assertEquals(false, room.occupied)
    }

    @Test
    fun `someone must be seen for a second to count as arriving`() {
        val room = RoomWatch().apply { feed(0, 15_000, 0) }
        assertNull(room.see(15_250, 1))
        assertNull(room.see(15_500, 0))
        assertEquals(listOf(RoomChange.OCCUPIED), room.feed(16_000, 17_500, 2))
    }

    @Test
    fun `the room empties after ten seconds unseen, dated from when they went`() {
        val room = RoomWatch().apply { feed(0, 2_000, 1) }
        assertEquals(emptyList<RoomChange>(), room.feed(2_250, 12_000, 0))
        assertEquals(RoomChange.EMPTIED, room.see(12_250, 0))
        assertEquals(2_250L, room.emptySinceMs)
    }

    @Test
    fun `a moment out of sight is not leaving`() {
        val room = RoomWatch().apply { feed(0, 2_000, 1) }
        assertEquals(emptyList<RoomChange>(), room.feed(2_250, 7_000, 0) + room.feed(7_250, 20_000, 1))
    }

    private val settings = PresenceSettings()

    private val minute = 60_000L

    @Test
    fun `what plays is paused once the room has been empty for four minutes, and coming back resumes it`() {
        val policy = PresencePolicy()
        policy.onPlaying(true, 0)
        assertNull(policy.onRoom(RoomChange.EMPTIED, 10_000, playing = true, asleep = false, settings))
        assertNull(policy.onEmpty(0, 3 * minute, playing = true, asleep = false, settings))
        assertEquals(PresenceAction.PAUSE, policy.onEmpty(0, 4 * minute, playing = true, asleep = false, settings))
        policy.onPlaying(false, 4 * minute)
        assertEquals(PresenceAction.RESUME, policy.onRoom(RoomChange.OCCUPIED, 6 * minute, playing = false, asleep = false, settings))
    }

    @Test
    fun `a trip out of the room shorter than that pauses nothing`() {
        val policy = PresencePolicy()
        policy.onPlaying(true, 0)
        policy.onRoom(RoomChange.EMPTIED, 10_000, playing = true, asleep = false, settings)
        assertNull(policy.onEmpty(0, 2 * minute, playing = true, asleep = false, settings))
        assertNull(policy.onRoom(RoomChange.OCCUPIED, 3 * minute, playing = true, asleep = false, settings))
    }

    @Test
    fun `nothing playing means nothing to pause or resume`() {
        val policy = PresencePolicy()
        assertNull(policy.onEmpty(0, 10 * minute, playing = false, asleep = false, settings))
        assertNull(policy.onRoom(RoomChange.OCCUPIED, 11 * minute, playing = false, asleep = false, settings))
    }

    @Test
    fun `something started from another room gets its own four minutes, and is paused only once`() {
        val policy = PresencePolicy()
        policy.onRoom(RoomChange.EMPTIED, 10_000, playing = false, asleep = false, settings)
        policy.onPlaying(true, 30 * minute)
        assertNull(policy.onEmpty(0, 31 * minute, playing = true, asleep = false, settings))
        assertEquals(PresenceAction.PAUSE, policy.onEmpty(0, 34 * minute, playing = true, asleep = false, settings))
        policy.onPlaying(false, 34 * minute)
        policy.onPlaying(true, 35 * minute)
        assertNull("pressing play again from the other room is respected", policy.onEmpty(0, 50 * minute, playing = true, asleep = false, settings))
    }

    @Test
    fun `a long absence or a press in between leaves the film paused`() {
        val late = PresencePolicy()
        late.onPlaying(true, 0)
        late.onEmpty(0, 4 * minute, playing = true, asleep = false, settings)
        late.onPlaying(false, 4 * minute)
        assertNull(late.onRoom(RoomChange.OCCUPIED, 35 * minute, playing = false, asleep = false, settings))
        val pressed = PresencePolicy()
        pressed.onPlaying(true, 0)
        pressed.onEmpty(0, 4 * minute, playing = true, asleep = false, settings)
        pressed.onPlaying(true, 5 * minute)
        assertNull(pressed.onRoom(RoomChange.OCCUPIED, 6 * minute, playing = true, asleep = false, settings))
    }

    @Test
    fun `walking into a room with the TV asleep wakes it, unless that is switched off`() {
        assertEquals(PresenceAction.WAKE, PresencePolicy().onRoom(RoomChange.OCCUPIED, 0, playing = false, asleep = true, settings))
        assertNull(PresencePolicy().onRoom(RoomChange.OCCUPIED, 0, playing = false, asleep = true, settings.copy(wakeOnEntry = false)))
    }

    @Test
    fun `an empty room sends the TV to standby once, after the set time`() {
        val policy = PresencePolicy()
        assertNull(policy.onEmpty(0, 19 * minute, playing = false, asleep = false, settings))
        assertEquals(PresenceAction.STANDBY, policy.onEmpty(0, 20 * minute, playing = false, asleep = false, settings))
        assertNull(policy.onEmpty(0, 25 * minute, playing = false, asleep = false, settings))
        assertNull(PresencePolicy().onEmpty(0, 600 * minute, playing = false, asleep = false, settings.copy(standbyAfterEmptyMinutes = 0)))
    }

    @Test
    fun `pausing when away can be switched off, or set to another wait`() {
        val off = PresencePolicy().apply { onPlaying(true, 0) }
        assertNull(off.onEmpty(0, 10 * minute, playing = true, asleep = false, settings.copy(pauseWhenAway = false)))
        val quick = PresencePolicy().apply { onPlaying(true, 0) }
        assertEquals(PresenceAction.PAUSE, quick.onEmpty(0, minute, playing = true, asleep = false, settings.copy(pauseAfterEmptyMinutes = 1)))
    }
}
