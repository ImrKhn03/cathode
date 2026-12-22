package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.NowPlaying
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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class RoutineEngineTest {
    private class Rig(scope: TestScope, routines: List<Routine>) {
        val clock = scope.wallClock()
        val sink = RecordingSink(clock)
        val attention = AttentionTracker(clock)
        val toasts = ToastQueue(clock, scope.backgroundScope, playing = { attention.state.value.playing })
        val store = RoutineStore(MemoryStore(), routines)
        val engine = RoutineEngine(store, sink, toasts, attention, clock, scope.backgroundScope, zone = { ZoneOffset.UTC })
        val reports = mutableListOf<RunReport>()

        init {
            scope.backgroundScope.launch { engine.reports.toList(reports) }
            scope.runCurrent()
        }
    }

    private fun scene(name: String, vararg triggers: Trigger, conditions: List<Condition> = emptyList()) =
        Routine(name, triggers.toList(), conditions, listOf(RoutineAction.Scene(name)))

    @Test
    fun `a routine set for this very moment runs, and only once`() = runTest {
        val rig = Rig(this, listOf(scene("Ten", Trigger.At(10))))
        assertEquals(listOf("Ten"), rig.engine.tick())
        assertEquals(emptyList<String>(), rig.engine.tick())
        runCurrent()
        assertEquals(listOf("scene Ten"), rig.sink.log)
        assertEquals(RunReport("Ten", RunCause.TIME, START, START), rig.reports.single())
    }

    @Test
    fun `a routine waits for its minute and not a millisecond less`() = runTest {
        val rig = Rig(this, listOf(scene("Half past", Trigger.At(10, 30))))
        backgroundScope.launch { rig.engine.run() }
        advance(30 * MINUTE - 1)
        assertEquals(emptyList<String>(), rig.sink.log)
        advance(1)
        assertEquals(listOf(30 * MINUTE to "scene Half past"), rig.sink.timed)
    }

    @Test
    fun `a daily routine runs again the next day`() = runTest {
        val rig = Rig(this, listOf(scene("Half past", Trigger.At(10, 30))))
        backgroundScope.launch { rig.engine.run() }
        advance(25 * HOUR)
        assertEquals(listOf(30 * MINUTE, 24 * HOUR + 30 * MINUTE), rig.sink.timed.map { it.first })
    }

    @Test
    fun `the next wake is the earliest timed routine`() = runTest {
        val rig = Rig(this, listOf(scene("Late", Trigger.At(23)), scene("Soon", Trigger.At(10, 5)), scene("Spoken", Trigger.Phrase("hello"))))
        assertEquals(START + 5 * MINUTE, rig.engine.nextWakeMs())
        assertEquals(at("2026-12-21T23:00:00Z"), rig.engine.nextRunMs(rig.store.find("Late")!!))
        assertNull(rig.engine.nextRunMs(rig.store.find("Spoken")!!))
    }

    @Test
    fun `a routine added while the engine sleeps is picked up in time`() = runTest {
        val rig = Rig(this, listOf(scene("Late", Trigger.At(23))))
        backgroundScope.launch { rig.engine.run() }
        advance(10 * SECOND)
        rig.store.save(scene("Soon", Trigger.At(10, 1)))
        advance(50 * SECOND)
        assertEquals(listOf(MINUTE to "scene Soon"), rig.sink.timed)
    }

    @Test
    fun `a time missed by more than the grace period is skipped`() = runTest {
        val rig = Rig(this, listOf(scene("Missed", Trigger.At(10, 30)), scene("Just late", Trigger.At(11, 58))))
        advance(2 * HOUR)
        assertEquals(listOf("Just late"), rig.engine.tick())
    }

    @Test
    fun `a routine that is switched off does not fire`() = runTest {
        val rig = Rig(this, listOf(scene("Ten", Trigger.At(10), Trigger.On(RoutineEvent.CALL_STARTED)).copy(enabled = false)))
        assertEquals(emptyList<String>(), rig.engine.tick())
        assertEquals(emptyList<String>(), rig.engine.onEvent(RoutineEvent.CALL_STARTED))
        assertNull(rig.engine.nextWakeMs())
    }

    @Test
    fun `an event starts the routines waiting for it`() = runTest {
        val rig = Rig(this, listOf(scene("Plugged in", Trigger.On(RoutineEvent.DISPLAY_CONNECTED)), scene("Match", Trigger.On(RoutineEvent.MATCH_STARTED))))
        assertEquals(listOf("Match"), rig.engine.onEvent(RoutineEvent.MATCH_STARTED))
        runCurrent()
        assertEquals(listOf("scene Match"), rig.sink.log)
        assertEquals(RunCause.EVENT, rig.reports.single().cause)
    }

    @Test
    fun `a condition holds an automatic trigger back`() = runTest {
        val pauseWhenLeaving = Routine(
            "Leaving",
            triggers = listOf(Trigger.On(RoutineEvent.PRESENCE_LEFT)),
            conditions = listOf(Condition.Playing(true)),
            actions = listOf(RoutineAction.Pause),
        )
        val rig = Rig(this, listOf(pauseWhenLeaving))
        assertEquals(emptyList<String>(), rig.engine.onEvent(RoutineEvent.PRESENCE_LEFT))
        rig.engine.onEvent(RoutineEvent.MEDIA_STARTED)
        assertEquals(listOf("Leaving"), rig.engine.onEvent(RoutineEvent.PRESENCE_LEFT))
    }

    @Test
    fun `conditions follow the display, presence and time of day`() = runTest {
        val rig = Rig(
            this,
            listOf(
                scene("Welcome", Trigger.On(RoutineEvent.CALL_ENDED), conditions = listOf(Condition.Presence(true), Condition.Display(true))),
                scene("Night only", Trigger.On(RoutineEvent.CALL_ENDED), conditions = listOf(Condition.Between(fromHour = 22, toHour = 6))),
            ),
        )
        assertEquals(listOf("Welcome"), rig.engine.onEvent(RoutineEvent.CALL_ENDED))
        runCurrent()
        rig.engine.onEvent(RoutineEvent.PRESENCE_LEFT)
        assertEquals(emptyList<String>(), rig.engine.onEvent(RoutineEvent.CALL_ENDED))
        rig.engine.onEvent(RoutineEvent.PRESENCE_ARRIVED)
        rig.engine.onEvent(RoutineEvent.DISPLAY_DISCONNECTED)
        assertEquals(emptyList<String>(), rig.engine.onEvent(RoutineEvent.CALL_ENDED))
        advance(12 * HOUR)
        assertEquals(listOf("Night only"), rig.engine.onEvent(RoutineEvent.CALL_ENDED))
    }

    @Test
    fun `asking for a routine by name ignores its conditions`() = runTest {
        val rig = Rig(this, listOf(scene("Night only", conditions = listOf(Condition.Between(fromHour = 22, toHour = 6)))))
        assertTrue(rig.engine.start(rig.store.find("Night only")!!))
        runCurrent()
        assertEquals(listOf("scene Night only"), rig.sink.log)
        assertEquals(RunCause.MANUAL, rig.reports.single().cause)
    }

    @Test
    fun `what is playing becomes started, paused and stopped`() {
        val playing = NowPlaying(app = "com.spotify.music", playing = true)
        val paused = playing.copy(playing = false)
        assertEquals(RoutineEvent.MEDIA_STARTED, mediaEvent(null, playing))
        assertEquals(RoutineEvent.MEDIA_STARTED, mediaEvent(paused, playing))
        assertEquals(RoutineEvent.MEDIA_PAUSED, mediaEvent(playing, paused))
        assertEquals(RoutineEvent.MEDIA_STOPPED, mediaEvent(playing, null))
        assertEquals(RoutineEvent.MEDIA_STOPPED, mediaEvent(paused, null))
        assertNull(mediaEvent(playing, playing.copy(positionMs = 5_000)))
        assertNull(mediaEvent(null, paused))
        assertNull(mediaEvent(null, null))
    }

    @Test
    fun `a change in what is playing reaches routines and the playing state`() = runTest {
        val rig = Rig(this, listOf(scene("Dim", Trigger.On(RoutineEvent.MEDIA_STARTED)), scene("Bright", Trigger.On(RoutineEvent.MEDIA_PAUSED))))
        val film = NowPlaying(app = "com.netflix.mediaclient", playing = true)
        assertEquals(listOf("Dim"), rig.engine.onNowPlaying(film))
        assertTrue(rig.attention.state.value.playing)
        assertEquals(emptyList<String>(), rig.engine.onNowPlaying(film.copy(positionMs = 1_000)))
        assertEquals(listOf("Bright"), rig.engine.onNowPlaying(film.copy(playing = false)))
        assertFalse(rig.attention.state.value.playing)
    }

    @Test
    fun `an idle routine runs once per idle spell`() = runTest {
        val rig = Rig(this, listOf(scene("Tidy", Trigger.Idle(5))))
        backgroundScope.launch { rig.engine.run() }
        advance(5 * MINUTE - 1)
        assertEquals(emptyList<String>(), rig.sink.log)
        advance(1)
        assertEquals(listOf(5 * MINUTE to "scene Tidy"), rig.sink.timed)
        advance(30 * MINUTE)
        assertEquals(1, rig.sink.log.size)
        rig.attention.noteInput()
        advance(5 * MINUTE)
        assertEquals(listOf(5 * MINUTE, 40 * MINUTE), rig.sink.timed.map { it.first })
        assertEquals(RunCause.IDLE, rig.reports.first().cause)
    }

    @Test
    fun `input before the idle time starts the wait again`() = runTest {
        val rig = Rig(this, listOf(scene("Tidy", Trigger.Idle(5))))
        backgroundScope.launch { rig.engine.run() }
        advance(4 * MINUTE)
        rig.attention.noteInput()
        advance(4 * MINUTE)
        assertEquals(emptyList<String>(), rig.sink.log)
        advance(MINUTE)
        assertEquals(listOf(9 * MINUTE to "scene Tidy"), rig.sink.timed)
    }

    @Test
    fun `playing media holds an idle routine off`() = runTest {
        val rig = Rig(this, listOf(scene("Tidy", Trigger.Idle(5))))
        backgroundScope.launch { rig.engine.run() }
        rig.engine.onEvent(RoutineEvent.MEDIA_STARTED)
        advance(2 * HOUR)
        assertEquals(emptyList<String>(), rig.sink.log)
        rig.engine.onEvent(RoutineEvent.MEDIA_STOPPED)
        advance(5 * MINUTE)
        assertEquals(listOf(2 * HOUR + 5 * MINUTE to "scene Tidy"), rig.sink.timed)
    }

    @Test
    fun `actions run in order and waits take their time`() = runTest {
        val routine = Routine(
            "Sequence",
            actions = listOf(
                RoutineAction.Scene("Dim"),
                RoutineAction.Wait(10),
                RoutineAction.SetVolume(4),
                RoutineAction.LaunchApp("com.netflix.mediaclient"),
                RoutineAction.Resume,
                RoutineAction.Reboot,
            ),
        )
        val rig = Rig(this, listOf(routine))
        val report = rig.engine.execute(routine)
        assertEquals(
            listOf(
                0L to "scene Dim",
                10 * SECOND to "volume 4",
                10 * SECOND to "send Launch(packageName=com.netflix.mediaclient)",
                10 * SECOND to "resume",
                10 * SECOND to "reboot",
            ),
            rig.sink.timed,
        )
        assertEquals(RunReport("Sequence", RunCause.MANUAL, START, START + 10 * SECOND), report)
    }

    @Test
    fun `a toast action puts its text on screen`() = runTest {
        val routine = Routine("Dinner", actions = listOf(RoutineAction.ShowToast("Dinner is ready")))
        val rig = Rig(this, listOf(routine))
        rig.engine.execute(routine)
        assertEquals("Dinner is ready", rig.toasts.current.value?.title)
    }

    @Test
    fun `an action the TV refuses is reported and the rest still run`() = runTest {
        val routine = Routine(
            "Bedtime",
            actions = listOf(RoutineAction.Scene("Gone"), RoutineAction.Pause, RoutineAction.Send(Command.Power(PowerAction.STANDBY))),
        )
        val rig = Rig(this, listOf(routine))
        rig.sink.refusing += "scene Gone"
        val report = rig.engine.execute(routine)
        assertEquals(listOf(ActionFailure("Bedtime", 1, "The TV could not do that")), report.failures)
        assertEquals(listOf("pause", "send Power(action=STANDBY)"), rig.sink.log)
    }

    @Test
    fun `an action that throws is reported with its message and the rest still run`() = runTest {
        val routine = Routine("Bedtime", actions = listOf(RoutineAction.Pause, RoutineAction.Scene("Broken bridge"), RoutineAction.Resume))
        val rig = Rig(this, listOf(routine))
        rig.sink.exploding += "scene Broken bridge"
        rig.engine.start(routine)
        runCurrent()
        assertEquals(listOf(ActionFailure("Bedtime", 2, "scene Broken bridge blew up")), rig.reports.single().failures)
        assertEquals(listOf("pause", "resume"), rig.sink.log)
    }

    @Test
    fun `a routine can run another`() = runTest {
        val inner = scene("Inner")
        val outer = Routine("Outer", actions = listOf(RoutineAction.RunRoutine("inner"), RoutineAction.Scene("After")))
        val rig = Rig(this, listOf(inner, outer))
        val report = rig.engine.execute(outer)
        assertEquals(listOf("scene Inner", "scene After"), rig.sink.log)
        assertEquals(emptyList<ActionFailure>(), report.failures)
    }

    @Test
    fun `routines that run each other in a circle stop at the repeat and carry on`() = runTest {
        val a = Routine("A", actions = listOf(RoutineAction.Scene("a"), RoutineAction.RunRoutine("B"), RoutineAction.Scene("a done")))
        val b = Routine("B", actions = listOf(RoutineAction.Scene("b"), RoutineAction.RunRoutine("C")))
        val c = Routine("C", actions = listOf(RoutineAction.Scene("c"), RoutineAction.RunRoutine("A"), RoutineAction.Scene("c done")))
        val rig = Rig(this, listOf(a, b, c))
        val report = rig.engine.execute(a)
        assertEquals(listOf("scene a", "scene b", "scene c", "scene c done", "scene a done"), rig.sink.log)
        assertEquals(listOf(ActionFailure("C", 2, "A → B → C → A would never end")), report.failures)
    }

    @Test
    fun `running a routine that does not exist is reported`() = runTest {
        val routine = Routine("Outer", actions = listOf(RoutineAction.RunRoutine("Ghost"), RoutineAction.Pause))
        val rig = Rig(this, listOf(routine))
        val report = rig.engine.execute(routine)
        assertEquals(listOf(ActionFailure("Outer", 1, "There is no routine named Ghost")), report.failures)
        assertEquals(listOf("pause"), rig.sink.log)
    }

    @Test
    fun `good night fades to silence, pauses, goes to standby and leaves the volume as it found it`() = runTest {
        val rig = Rig(this, builtInRoutines())
        rig.sink.level = 3
        assertEquals("Good night", rig.engine.startPhrase("Good night."))
        advance(30 * SECOND)
        assertEquals(
            listOf(
                10 * SECOND to "volume 2",
                20 * SECOND to "volume 1",
                30 * SECOND to "volume 0",
                30 * SECOND to "pause",
                30 * SECOND to "send Power(action=STANDBY)",
                30 * SECOND to "volume 3",
            ),
            rig.sink.timed,
        )
        assertEquals(RunCause.PHRASE, rig.reports.single().cause)
    }

    @Test
    fun `a phrase no routine answers to starts nothing`() = runTest {
        val rig = Rig(this, builtInRoutines())
        assertNull(rig.engine.startPhrase("open the pod bay doors"))
    }

    @Test
    fun `a routine still running is not started a second time`() = runTest {
        val slow = Routine("Slow", actions = listOf(RoutineAction.Wait(60), RoutineAction.Pause))
        val rig = Rig(this, listOf(slow))
        assertTrue(rig.engine.start(slow))
        advance(30 * SECOND)
        assertFalse(rig.engine.start(slow))
        advance(30 * SECOND)
        assertEquals(listOf("pause"), rig.sink.log)
        assertTrue(rig.engine.start(slow))
    }

    @Test
    fun `the weekly reboot runs on its night but not over a film`() = runTest {
        val rig = Rig(this, builtInRoutines())
        backgroundScope.launch { rig.engine.run() }
        val firstSunday = at("2026-12-27T04:00:00Z") - START
        advance(firstSunday)
        assertEquals(listOf(firstSunday to "reboot"), rig.sink.timed)
        rig.engine.onEvent(RoutineEvent.MEDIA_STARTED)
        advance(7 * 24 * HOUR)
        assertEquals(1, rig.sink.log.size)
    }
}
