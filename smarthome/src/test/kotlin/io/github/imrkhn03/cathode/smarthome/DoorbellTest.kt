package io.github.imrkhn03.cathode.smarthome

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DoorbellTest {
    private val settings = DoorbellSettings(title = "Front door", debounceMs = 5_000, dismissAfterMs = 20_000)

    private fun TestScope.doorbell(): Pair<Doorbell, List<DoorbellSignal>> {
        val bell = Doorbell { testScheduler.currentTime }
        val signals = mutableListOf<DoorbellSignal>()
        backgroundScope.launch { bell.signals.collect { signals += it } }
        backgroundScope.launch { bell.autoDismiss() }
        runCurrent()
        return bell to signals
    }

    @Test
    fun `the usual words for a press count as a ring`() {
        listOf("ON", "on", "pressed", "ring", "1", "true", " ringing\n").forEach { assertTrue(it, isRing(it)) }
        listOf("OFF", "off", "0", "idle", "", "released").forEach { assertFalse(it, isRing(it)) }
    }

    @Test
    fun `a json payload is read through its state or action`() {
        assertTrue(isRing("""{"state":"ON","battery":90}"""))
        assertTrue(isRing("""{"action":"pressed"}"""))
        assertFalse(isRing("""{"state":"OFF"}"""))
        assertFalse(isRing("""{"battery":90}"""))
        assertFalse(isRing("{not json"))
    }

    @Test
    fun `a bell with its own payload rings on that and nothing else`() {
        assertTrue(isRing("""{"action":"single"}""", ringPayload = "single"))
        assertTrue(isRing("DING", ringPayload = "ding"))
        assertFalse(isRing("ON", ringPayload = "ding"))
    }

    @Test
    fun `a sensor turning on is a press but its first reading is not`() {
        val sensor = EntityId("binary_sensor.doorbell")
        assertTrue(isRingTransition(sensor, "off", "on"))
        assertFalse(isRingTransition(sensor, null, "on"))
        assertFalse(isRingTransition(sensor, "on", "on"))
        assertFalse(isRingTransition(sensor, "on", "off"))
        assertFalse(isRingTransition(sensor, "unavailable", "on"))
    }

    @Test
    fun `an event entity rings whenever its time changes`() {
        val event = EntityId("event.doorbell")
        assertTrue(isRingTransition(event, "2026-12-20T10:00:00+00:00", "2026-12-20T10:05:00+00:00"))
        assertTrue(isRingTransition(event, "unknown", "2026-12-20T10:05:00+00:00"))
        assertFalse(isRingTransition(event, "2026-12-20T10:00:00+00:00", "unavailable"))
        assertFalse(isRingTransition(event, "unavailable", "2026-12-20T10:00:00+00:00"))
    }

    @Test
    fun `a ring shows a pop-up with the title and the snapshot`() = runTest {
        val (bell, signals) = doorbell()
        advanceTimeBy(1_000)
        assertTrue(bell.ring(settings) { "http://ha.local/snap.jpg" })
        runCurrent()
        val expected = DoorbellEvent(1, "Front door", "http://ha.local/snap.jpg", ringAtMs = 1_000, dismissAfterMs = 20_000)
        assertEquals(expected, bell.active.value)
        assertEquals(listOf<DoorbellSignal>(DoorbellSignal.Rang(expected)), signals)
    }

    @Test
    fun `one press that bounces gives one pop-up`() = runTest {
        val (bell, signals) = doorbell()
        assertTrue(bell.ring(settings))
        advanceTimeBy(300)
        assertFalse(bell.ring(settings))
        advanceTimeBy(4_699)
        assertFalse(bell.ring(settings))
        runCurrent()
        assertEquals(1, signals.size)
        assertEquals(1L, bell.active.value?.id)
    }

    @Test
    fun `a press after the de-bounce window is a new pop-up`() = runTest {
        val (bell, signals) = doorbell()
        bell.ring(settings)
        advanceTimeBy(5_000)
        assertTrue(bell.ring(settings))
        runCurrent()
        assertEquals(2L, bell.active.value?.id)
        assertEquals(listOf(1L, 2L), signals.filterIsInstance<DoorbellSignal.Rang>().map { it.event.id })
    }

    @Test
    fun `the pop-up goes away on its own after its time`() = runTest {
        val (bell, signals) = doorbell()
        bell.ring(settings)
        advanceTimeBy(19_999)
        runCurrent()
        assertEquals(1L, bell.active.value?.id)
        advanceTimeBy(1)
        runCurrent()
        assertNull(bell.active.value)
        assertEquals(DoorbellSignal.Dismissed(1), signals.last())
    }

    @Test
    fun `a second ring restarts the pop-up's time`() = runTest {
        val (bell, _) = doorbell()
        bell.ring(settings)
        advanceTimeBy(15_000)
        bell.ring(settings)
        advanceTimeBy(19_999)
        runCurrent()
        assertEquals(2L, bell.active.value?.id)
        advanceTimeBy(1)
        runCurrent()
        assertNull(bell.active.value)
    }

    @Test
    fun `dismissing takes the pop-up down once`() = runTest {
        val (bell, signals) = doorbell()
        bell.ring(settings)
        assertTrue(bell.dismiss())
        assertFalse(bell.dismiss())
        advanceTimeBy(30_000)
        runCurrent()
        assertNull(bell.active.value)
        assertEquals(listOf(DoorbellSignal.Dismissed(1)), signals.filterIsInstance<DoorbellSignal.Dismissed>())
    }
}
