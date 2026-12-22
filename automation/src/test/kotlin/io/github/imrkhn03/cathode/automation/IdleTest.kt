package io.github.imrkhn03.cathode.automation

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IdleTest {
    private val settings = IdleSettings(ambientAfterMinutes = 10, standbyAfterMinutes = 60)

    private fun stateAfter(idleMs: Long, playing: Boolean = false, with: IdleSettings = settings, listening: Boolean = false) =
        idleState(lastInputMs = START, playing = playing, nowMs = START + idleMs, settings = with, listening = listening)

    @Test
    fun `the TV stays awake until the ambient time is reached`() {
        assertEquals(IdleState.AWAKE, stateAfter(0))
        assertEquals(IdleState.AWAKE, stateAfter(10 * MINUTE - 1))
    }

    @Test
    fun `ambient mode starts at the ambient time and lasts until the standby time`() {
        assertEquals(IdleState.AMBIENT, stateAfter(10 * MINUTE))
        assertEquals(IdleState.AMBIENT, stateAfter(60 * MINUTE - 1))
    }

    @Test
    fun `standby starts at the standby time`() {
        assertEquals(IdleState.STANDBY, stateAfter(60 * MINUTE))
        assertEquals(IdleState.STANDBY, stateAfter(24 * HOUR))
    }

    @Test
    fun `playing media keeps the TV awake however long nobody touches it`() {
        assertEquals(IdleState.AWAKE, stateAfter(10 * MINUTE, playing = true))
        assertEquals(IdleState.AWAKE, stateAfter(3 * HOUR, playing = true))
    }

    @Test
    fun `music playing to an empty room goes ambient at the ambient time and never to standby`() {
        assertEquals(IdleState.AWAKE, stateAfter(10 * MINUTE - 1, playing = true, listening = true))
        assertEquals(IdleState.AMBIENT, stateAfter(10 * MINUTE, playing = true, listening = true))
        assertEquals(IdleState.AMBIENT, stateAfter(5 * HOUR, playing = true, listening = true))
        assertEquals(START + 10 * MINUTE, nextIdleChangeMs(START, true, START, settings, listening = true))
        assertNull(nextIdleChangeMs(START, true, START + 10 * MINUTE, settings, listening = true))
    }

    @Test
    fun `a step that is switched off never happens`() {
        val noAmbient = IdleSettings(ambientAfterMinutes = null, standbyAfterMinutes = 60)
        assertEquals(IdleState.AWAKE, stateAfter(59 * MINUTE, with = noAmbient))
        assertEquals(IdleState.STANDBY, stateAfter(60 * MINUTE, with = noAmbient))
        val noStandby = IdleSettings(ambientAfterMinutes = 10, standbyAfterMinutes = null)
        assertEquals(IdleState.AMBIENT, stateAfter(24 * HOUR, with = noStandby))
        assertEquals(IdleState.AWAKE, stateAfter(24 * HOUR, with = IdleSettings(null, null)))
    }

    @Test
    fun `the next change is the next step still ahead`() {
        assertEquals(START + 10 * MINUTE, nextIdleChangeMs(START, false, START, settings))
        assertEquals(START + 60 * MINUTE, nextIdleChangeMs(START, false, START + 10 * MINUTE, settings))
        assertNull(nextIdleChangeMs(START, false, START + 60 * MINUTE, settings))
        assertNull(nextIdleChangeMs(START, true, START, settings))
    }

    @Test
    fun `standby has to come later than ambient mode`() {
        assertThrows(IllegalArgumentException::class.java) { IdleSettings(30, 30).validated() }
        assertThrows(IllegalArgumentException::class.java) { IdleSettings(30, 10).validated() }
        assertThrows(IllegalArgumentException::class.java) { IdleSettings(0, 10).validated() }
        assertEquals(IdleSettings(30, 31), IdleSettings(30, 31).validated())
    }

    @Test
    fun `idle settings survive a restart and bad stored ones fall back to the defaults`() {
        val disk = MemoryStore()
        idleSettings(disk).set(IdleSettings(5, 20))
        assertEquals(IdleSettings(5, 20), idleSettings(disk).value.value)
        val corrupt = MemoryStore("""{"ambientAfterMinutes":90,"standbyAfterMinutes":5}""".encodeToByteArray())
        assertEquals(IdleSettings(10, 60), idleSettings(corrupt).value.value)
    }

    @Test
    fun `the ladder climbs with time and any input brings it back down`() = runTest {
        val attention = AttentionTracker(wallClock())
        val ladder = IdleLadder(attention, idleSettings(MemoryStore()).value, wallClock())
        backgroundScope.launch { ladder.run() }
        advance(10 * MINUTE - 1)
        assertEquals(IdleState.AWAKE, ladder.state.value)
        advance(1)
        assertEquals(IdleState.AMBIENT, ladder.state.value)
        attention.noteInput()
        runCurrent()
        assertEquals(IdleState.AWAKE, ladder.state.value)
        advance(60 * MINUTE)
        assertEquals(IdleState.STANDBY, ladder.state.value)
        attention.noteInput()
        runCurrent()
        assertEquals(IdleState.AWAKE, ladder.state.value)
    }

    @Test
    fun `the ladder waits while something plays and starts counting when it ends`() = runTest {
        val attention = AttentionTracker(wallClock())
        val ladder = IdleLadder(attention, idleSettings(MemoryStore()).value, wallClock())
        backgroundScope.launch { ladder.run() }
        attention.setPlaying(true)
        advance(3 * HOUR)
        assertEquals(IdleState.AWAKE, ladder.state.value)
        attention.setPlaying(false)
        advance(10 * MINUTE - 1)
        assertEquals(IdleState.AWAKE, ladder.state.value)
        advance(1)
        assertEquals(IdleState.AMBIENT, ladder.state.value)
    }

    @Test
    fun `starting playback wakes ambient mode`() = runTest {
        val attention = AttentionTracker(wallClock())
        val ladder = IdleLadder(attention, idleSettings(MemoryStore()).value, wallClock())
        backgroundScope.launch { ladder.run() }
        advance(15 * MINUTE)
        assertEquals(IdleState.AMBIENT, ladder.state.value)
        attention.setPlaying(true)
        runCurrent()
        assertEquals(IdleState.AWAKE, ladder.state.value)
    }

    @Test
    fun `a new setting takes effect at once`() = runTest {
        val attention = AttentionTracker(wallClock())
        val settings = idleSettings(MemoryStore())
        val ladder = IdleLadder(attention, settings.value, wallClock())
        backgroundScope.launch { ladder.run() }
        advance(5 * MINUTE)
        assertEquals(IdleState.AWAKE, ladder.state.value)
        settings.set(IdleSettings(ambientAfterMinutes = 2, standbyAfterMinutes = 30))
        runCurrent()
        assertEquals(IdleState.AMBIENT, ladder.state.value)
    }
}
