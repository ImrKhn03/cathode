package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.PowerAction
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerTest {
    private val standby = "send Power(action=STANDBY)"

    private fun TestScope.timer(sink: RecordingSink) = SleepTimer(sink, wallClock(), backgroundScope)

    @Test
    fun `a fade steps down one level at a time and reaches silence at the very end`() {
        assertEquals(
            listOf(
                VolumeStep(10_000, 5),
                VolumeStep(20_000, 4),
                VolumeStep(30_000, 3),
                VolumeStep(40_000, 2),
                VolumeStep(50_000, 1),
                VolumeStep(60_000, 0),
            ),
            fadeSteps(fromLevel = 6, overMs = 60_000),
        )
        assertEquals(listOf(VolumeStep(60_000, 0)), fadeSteps(fromLevel = 1, overMs = 60_000))
    }

    @Test
    fun `a TV that is already silent has nothing to fade`() {
        assertEquals(emptyList<VolumeStep>(), fadeSteps(fromLevel = 0, overMs = 60_000))
    }

    @Test
    fun `the timer fades over its last minute, then pauses, goes to standby and puts the volume back`() = runTest {
        val sink = RecordingSink(wallClock(), level = 4)
        val timer = timer(sink)
        timer.start(10 * MINUTE)
        advance(9 * MINUTE)
        assertEquals(emptyList<String>(), sink.log)
        advance(MINUTE)
        assertEquals(
            listOf(
                9 * MINUTE + 15 * SECOND to "volume 3",
                9 * MINUTE + 30 * SECOND to "volume 2",
                9 * MINUTE + 45 * SECOND to "volume 1",
                10 * MINUTE to "volume 0",
                10 * MINUTE to "pause",
                10 * MINUTE to standby,
                10 * MINUTE to "volume 4",
            ),
            sink.timed,
        )
        assertEquals(SleepTimerState(), timer.state.value)
    }

    @Test
    fun `the state tells when the timer ends and when the fade has begun`() = runTest {
        val timer = timer(RecordingSink(wallClock()))
        assertEquals(SleepTimerState(endsAtMs = null, fading = false), timer.state.value)
        timer.start(10 * MINUTE)
        advance(9 * MINUTE - 1)
        assertEquals(SleepTimerState(START + 10 * MINUTE, fading = false), timer.state.value)
        advance(1)
        assertEquals(SleepTimerState(START + 10 * MINUTE, fading = true), timer.state.value)
    }

    @Test
    fun `a timer shorter than the fade squeezes the fade into the time it has`() = runTest {
        val sink = RecordingSink(wallClock(), level = 2)
        timer(sink).start(20 * SECOND)
        advance(20 * SECOND)
        assertEquals(listOf(10 * SECOND to "volume 1", 20 * SECOND to "volume 0"), sink.timed.take(2))
        assertTrue(standby in sink.log)
    }

    @Test
    fun `the remaining time counts down and ends empty`() = runTest {
        val timer = timer(RecordingSink(wallClock(), level = 0))
        val seen = mutableListOf<Long?>()
        backgroundScope.launch { timer.remaining(everyMs = MINUTE).toList(seen) }
        runCurrent()
        timer.start(3 * MINUTE)
        advance(3 * MINUTE)
        assertEquals(listOf(null, 3 * MINUTE, 2 * MINUTE, MINUTE), seen.take(4))
        assertNull(seen.last())
    }

    @Test
    fun `extending moves the end and standby with it`() = runTest {
        val sink = RecordingSink(wallClock(), level = 0)
        val timer = timer(sink)
        timer.start(5 * MINUTE)
        advance(2 * MINUTE)
        assertTrue(timer.extend(10 * MINUTE))
        assertEquals(START + 15 * MINUTE, timer.state.value.endsAtMs)
        advance(13 * MINUTE - 1)
        assertFalse(standby in sink.log)
        advance(1)
        assertEquals(15 * MINUTE to standby, sink.timed.first { it.second == standby })
    }

    @Test
    fun `extending during the fade brings the volume back`() = runTest {
        val sink = RecordingSink(wallClock(), level = 4)
        val timer = timer(sink)
        timer.start(5 * MINUTE)
        advance(4 * MINUTE + 30 * SECOND)
        assertEquals(2, sink.level)
        timer.extend(5 * MINUTE)
        runCurrent()
        assertEquals(4, sink.level)
        assertEquals(SleepTimerState(START + 10 * MINUTE, fading = false), timer.state.value)
        advance(MINUTE)
        assertFalse(standby in sink.log)
    }

    @Test
    fun `cancelling during the fade brings the volume back and the TV stays on`() = runTest {
        val sink = RecordingSink(wallClock(), level = 4)
        val timer = timer(sink)
        timer.start(5 * MINUTE)
        advance(4 * MINUTE + 45 * SECOND)
        assertEquals(1, sink.level)
        assertTrue(timer.cancel())
        advance(HOUR)
        assertEquals(4, sink.level)
        assertFalse(standby in sink.log)
        assertEquals(SleepTimerState(), timer.state.value)
    }

    @Test
    fun `there is nothing to extend or cancel when no timer runs`() = runTest {
        val timer = timer(RecordingSink(wallClock()))
        assertFalse(timer.extend(MINUTE))
        assertFalse(timer.cancel())
        assertThrows(IllegalArgumentException::class.java) { timer.start(0) }
    }

    @Test
    fun `a TV that refuses the fade still ends in standby`() = runTest {
        val sink = RecordingSink(wallClock(), level = 2)
        sink.exploding += listOf("volume 1", "volume 0", "pause")
        timer(sink).start(2 * MINUTE)
        advance(2 * MINUTE)
        assertTrue(standby in sink.log)
    }

    @Test
    fun `a sunrise is a straight line from dark and silent to its targets`() {
        val steps = sunriseSteps(rampMs = 10 * MINUTE, brightness = 100, volume = 10, everyMs = MINUTE)
        assertEquals(11, steps.size)
        assertEquals(SunriseStep(0, 0, 0), steps.first())
        assertEquals(SunriseStep(5 * MINUTE, 50, 5), steps[5])
        assertEquals(SunriseStep(10 * MINUTE, 100, 10), steps.last())
    }

    @Test
    fun `the sunrise begins early enough to be finished at the wake time`() {
        val alarm = SunriseAlarm(hour = 7, rampMinutes = 20, volume = 6)
        assertEquals(at("2026-12-22T06:40:00Z"), alarm.nextRampStartMs(START, ZoneOffset.UTC))
        assertEquals(at("2026-12-22T06:40:00Z"), alarm.nextRampStartMs(at("2026-12-22T06:40:00Z"), ZoneOffset.UTC))
        assertEquals(at("2026-12-23T06:40:00Z"), alarm.nextRampStartMs(at("2026-12-22T06:40:00.001Z"), ZoneOffset.UTC))
        assertNull(alarm.copy(enabled = false).nextRampStartMs(START, ZoneOffset.UTC))
    }

    @Test
    fun `a sunrise across midnight starts on the evening before`() {
        val alarm = SunriseAlarm(hour = 0, minute = 10, days = setOf(Day.TUESDAY), rampMinutes = 30, volume = 6)
        assertEquals(at("2026-12-21T23:40:00Z"), alarm.nextRampStartMs(START, ZoneOffset.UTC))
    }

    @Test
    fun `the alarm wakes the TV dark and silent, starts the music and is at full strength at the wake time`() = runTest {
        val store = sunriseAlarm(MemoryStore())
        val sink = RecordingSink(wallClock())
        val music = Command.Launch("com.spotify.music")
        backgroundScope.launch { Sunrise(store.value, sink, wallClock(), zone = { ZoneOffset.UTC }).run() }
        store.set(SunriseAlarm(hour = 11, rampMinutes = 10, brightness = 80, volume = 6, start = music))
        advance(50 * MINUTE - 1)
        assertEquals(emptyList<String>(), sink.log)
        advance(1)
        assertEquals(listOf("send Power(action=WAKE)", "brightness 0", "volume 0", "send $music"), sink.log)
        advance(5 * MINUTE)
        assertEquals(55 * MINUTE to "volume 3", sink.timed.last())
        assertTrue(55 * MINUTE to "brightness 40" in sink.timed)
        advance(5 * MINUTE)
        assertEquals(listOf(HOUR to "brightness 80", HOUR to "volume 6"), sink.timed.takeLast(2))
        advance(23 * HOUR)
        assertEquals(1, sink.log.count { it == "send Power(action=WAKE)" })
        advance(HOUR)
        assertEquals(2, sink.log.count { it == "send Power(action=WAKE)" })
    }

    @Test
    fun `a dismissed sunrise stops where it is`() = runTest {
        val store = sunriseAlarm(MemoryStore())
        val sink = RecordingSink(wallClock())
        val sunrise = Sunrise(store.value, sink, wallClock(), zone = { ZoneOffset.UTC })
        backgroundScope.launch { sunrise.run() }
        store.set(SunriseAlarm(hour = 11, rampMinutes = 10, volume = 6))
        assertFalse(sunrise.dismiss())
        advance(55 * MINUTE)
        val soFar = sink.log.size
        assertTrue(sunrise.dismiss())
        advance(HOUR)
        assertEquals(soFar, sink.log.size)
    }

    @Test
    fun `an alarm that cannot work is refused and a stored one comes back`() {
        val disk = MemoryStore()
        val store = sunriseAlarm(disk)
        assertThrows(IllegalArgumentException::class.java) { store.set(SunriseAlarm(hour = 7, rampMinutes = 0, volume = 6)) }
        assertThrows(IllegalArgumentException::class.java) { store.set(SunriseAlarm(hour = 7, days = emptySet(), volume = 6)) }
        val alarm = SunriseAlarm(hour = 7, volume = 6)
        store.set(alarm)
        assertEquals(alarm, sunriseAlarm(disk).value.value)
    }
}
