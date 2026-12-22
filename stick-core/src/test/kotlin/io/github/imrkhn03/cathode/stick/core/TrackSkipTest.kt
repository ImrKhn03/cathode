package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackSkipTest {
    @Test
    fun `previous pressed mid-song only took the song back to its start, so the song before is still one press away`() {
        assertTrue(onlyRewound(before = Spot("Hisab", 48_000), after = Spot("Hisab", 300)))
    }

    @Test
    fun `previous that reached another song needs nothing more`() {
        assertFalse(onlyRewound(before = Spot("Hisab", 48_000), after = Spot("Kshama", 200)))
    }

    @Test
    fun `a player that ignored previous is not pressed again`() {
        assertFalse(onlyRewound(before = Spot("Hisab", 48_000), after = Spot("Hisab", 49_100)))
    }

    @Test
    fun `nothing is known about a player that names no track`() {
        assertFalse(onlyRewound(before = Spot(null, 48_000), after = Spot(null, 0)))
    }
}
