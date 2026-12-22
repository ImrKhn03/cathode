package io.github.imrkhn03.cathode.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomePresenceTest {
    private val grace = 180_000L

    @Test
    fun `the first phone seen after start is not an arrival, because nobody knows whether anyone left`() {
        val presence = HomePresence(grace)
        assertNull(presence.connected("sofa", 0))
        assertEquals(true, presence.anyoneHome)
    }

    @Test
    fun `the last phone gone past the grace period is leaving, and the next one back is arriving`() {
        val presence = HomePresence(grace)
        presence.connected("sofa", 0)
        presence.disconnected("sofa", 1_000)
        assertNull(presence.tick(1_000 + grace - 1))
        assertEquals(RoutineEvent.PRESENCE_LEFT, presence.tick(1_000 + grace))
        assertEquals(false, presence.anyoneHome)
        assertEquals(RoutineEvent.PRESENCE_ARRIVED, presence.connected("sofa", 500_000))
    }

    @Test
    fun `a phone that drops and comes back within the grace period never left`() {
        val presence = HomePresence(grace)
        presence.connected("sofa", 0)
        presence.disconnected("sofa", 1_000)
        assertNull(presence.connected("sofa", 60_000))
        assertNull(presence.tick(1_000 + grace * 2))
        assertEquals(true, presence.anyoneHome)
    }

    @Test
    fun `nobody leaves while another phone is still home`() {
        val presence = HomePresence(grace)
        presence.connected("sofa", 0)
        presence.connected("kitchen", 0)
        presence.disconnected("sofa", 1_000)
        assertNull(presence.tick(1_000 + grace))
        presence.disconnected("kitchen", 2_000)
        assertEquals(RoutineEvent.PRESENCE_LEFT, presence.tick(2_000 + grace))
    }

    @Test
    fun `the next check is when the earliest dropped phone's grace runs out`() {
        val presence = HomePresence(grace)
        presence.connected("sofa", 0)
        presence.connected("kitchen", 0)
        assertNull(presence.nextCheckAtMs())
        presence.disconnected("kitchen", 5_000)
        presence.disconnected("sofa", 2_000)
        assertEquals(2_000 + grace, presence.nextCheckAtMs())
    }

    @Test
    fun `a second connection from the same phone keeps it home until both are gone`() {
        val presence = HomePresence(grace)
        presence.connected("sofa", 0)
        presence.connected("sofa", 0)
        presence.disconnected("sofa", 1_000)
        assertNull(presence.nextCheckAtMs())
        presence.disconnected("sofa", 2_000)
        assertEquals(RoutineEvent.PRESENCE_LEFT, presence.tick(2_000 + grace))
    }
}
