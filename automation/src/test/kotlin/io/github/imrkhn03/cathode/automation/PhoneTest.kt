package io.github.imrkhn03.cathode.automation

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneTest {
    private class Rig(scope: TestScope, chosen: PhoneSettings) {
        var playing = false
        val clock = scope.wallClock()
        val sink = RecordingSink(clock)
        val settings = phoneSettings(MemoryStore()).also { it.set(chosen) }
        val toasts = ToastQueue(clock, scope.backgroundScope, playing = { playing })
        val phone = PhoneAware(sink, toasts, clock, settings.value, playing = { playing })
        val nudges = CalendarNudges(toasts, clock, settings.value)
    }

    @Test
    fun `everything about the phone is off until asked for`() {
        assertEquals(PhoneSettings(calls = false, notificationApps = emptySet(), calendarNudges = false, nudgeMinutes = 5, presence = false), PhoneSettings())
    }

    @Test
    fun `a call pauses what is playing, names the caller and resumes afterwards`() = runTest {
        val rig = Rig(this, PhoneSettings(calls = true))
        rig.playing = true
        rig.phone.onCallStarted("Ammi")
        val toast = rig.toasts.current.value!!
        assertEquals("Ammi" to "Incoming call", toast.title to toast.body)
        assertEquals(ToastPriority.URGENT to ToastOrigin.APP, toast.priority to toast.origin)
        assertEquals(listOf("pause"), rig.sink.log)
        rig.playing = false
        rig.phone.onCallEnded()
        assertNull(rig.toasts.current.value)
        assertEquals(listOf("pause", "resume"), rig.sink.log)
    }

    @Test
    fun `a call while nothing plays shows the caller and starts nothing afterwards`() = runTest {
        val rig = Rig(this, PhoneSettings(calls = true))
        rig.phone.onCallStarted(null)
        assertEquals("Incoming call" to null, rig.toasts.current.value!!.let { it.title to it.body })
        rig.phone.onCallEnded()
        assertNull(rig.toasts.current.value)
        assertEquals(emptyList<String>(), rig.sink.log)
    }

    @Test
    fun `a call shows through do not disturb`() = runTest {
        val rig = Rig(this, PhoneSettings(calls = true))
        rig.toasts.quietWhilePlaying = true
        rig.playing = true
        rig.phone.onCallStarted("Ammi")
        assertEquals("Ammi", rig.toasts.current.value?.title)
    }

    @Test
    fun `the phone ringing again during a call changes nothing`() = runTest {
        val rig = Rig(this, PhoneSettings(calls = true))
        rig.playing = true
        rig.phone.onCallStarted("Ammi")
        rig.playing = false
        rig.phone.onCallStarted("Ammi")
        rig.phone.onCallEnded()
        assertEquals(listOf("pause", "resume"), rig.sink.log)
        rig.phone.onCallEnded()
        assertEquals(2, rig.sink.log.size)
    }

    @Test
    fun `two calls close together each show their caller`() = runTest {
        val rig = Rig(this, PhoneSettings(calls = true))
        rig.phone.onCallStarted("Ammi")
        advance(2 * SECOND)
        rig.phone.onCallEnded()
        advance(2 * SECOND)
        rig.phone.onCallStarted("Abbu")
        assertEquals("Abbu", rig.toasts.current.value?.title)
    }

    @Test
    fun `calls are left alone when the user did not ask for this`() = runTest {
        val rig = Rig(this, PhoneSettings(calls = false))
        rig.playing = true
        rig.phone.onCallStarted("Ammi")
        rig.phone.onCallEnded()
        assertNull(rig.toasts.current.value)
        assertEquals(emptyList<String>(), rig.sink.log)
    }

    @Test
    fun `a notification from a chosen app becomes a toast from the phone`() = runTest {
        val rig = Rig(this, PhoneSettings(notificationApps = setOf("com.whatsapp")))
        val message = PhoneNotification("com.whatsapp", key = "chat-7", title = "Zoya", text = "Are you watching?")
        assertEquals(ToastOutcome.ACCEPTED, rig.phone.onNotification(message))
        val toast = rig.toasts.current.value!!
        assertEquals(Triple("Zoya", "Are you watching?", ToastOrigin.PHONE), Triple(toast.title, toast.body, toast.origin))
        assertNull(rig.phone.onNotification(message.copy(packageName = "com.example.game")))
    }

    @Test
    fun `the same notification posted again is one toast, new words are a new one`() = runTest {
        val rig = Rig(this, PhoneSettings(notificationApps = setOf("com.whatsapp")))
        val message = PhoneNotification("com.whatsapp", key = "chat-7", title = "Zoya", text = "Are you watching?")
        rig.phone.onNotification(message)
        assertEquals(ToastOutcome.DUPLICATE, rig.phone.onNotification(message))
        assertEquals(ToastOutcome.ACCEPTED, rig.phone.onNotification(message.copy(text = "Hello??")))
    }

    @Test
    fun `phone notifications stay out of the way under do not disturb`() = runTest {
        val rig = Rig(this, PhoneSettings(notificationApps = setOf("com.whatsapp")))
        rig.toasts.quietWhilePlaying = true
        rig.playing = true
        assertEquals(ToastOutcome.QUIET, rig.phone.onNotification(PhoneNotification("com.whatsapp", "k", "Zoya")))
    }

    @Test
    fun `a nudge reads the way it is said`() {
        assertEquals("Stand-up in five minutes", nudgeText("Stand-up", 5))
        assertEquals("Stand-up in one minute", nudgeText("Stand-up", 1))
        assertEquals("Stand-up in ten minutes", nudgeText("Stand-up", 10))
        assertEquals("Stand-up in 15 minutes", nudgeText("Stand-up", 15))
        assertEquals("Stand-up is starting now", nudgeText("Stand-up", 0))
    }

    @Test
    fun `an event is due for a nudge from the lead time until it starts`() {
        val standUp = CalendarEvent("e1", "Stand-up", START + 30 * MINUTE)
        fun dueAt(minute: Long, nudged: Set<String> = emptySet()) =
            dueNudges(listOf(standUp), START + minute * MINUTE, leadMs = 5 * MINUTE, nudged = nudged)
        assertEquals(emptyList<CalendarEvent>(), dueNudges(listOf(standUp), START + 25 * MINUTE - 1, 5 * MINUTE, emptySet()))
        assertEquals(listOf(standUp), dueAt(25))
        assertEquals(listOf(standUp), dueAt(29))
        assertEquals(emptyList<CalendarEvent>(), dueAt(30))
        assertEquals(emptyList<CalendarEvent>(), dueAt(26, nudged = setOf("e1@${standUp.startsAtMs}")))
    }

    @Test
    fun `a calendar event gets one nudge five minutes ahead`() = runTest {
        val rig = Rig(this, PhoneSettings(calendarNudges = true))
        backgroundScope.launch { rig.nudges.run() }
        rig.nudges.setEvents("phone", listOf(CalendarEvent("e1", "Stand-up", START + 30 * MINUTE)))
        advance(25 * MINUTE - 1)
        assertNull(rig.toasts.current.value)
        advance(1)
        assertEquals("Stand-up in five minutes", rig.toasts.current.value?.title)
        rig.toasts.dismiss()
        rig.nudges.setEvents("phone", listOf(CalendarEvent("e1", "Stand-up", START + 30 * MINUTE), CalendarEvent("e2", "Lunch", START + 3 * HOUR)))
        advance(HOUR)
        assertNull(rig.toasts.current.value)
    }

    @Test
    fun `an event learned about late is nudged with the time that is left`() = runTest {
        val rig = Rig(this, PhoneSettings(calendarNudges = true, nudgeMinutes = 10))
        backgroundScope.launch { rig.nudges.run() }
        runCurrent()
        rig.nudges.setEvents("phone", listOf(CalendarEvent("e1", "Dentist", START + 3 * MINUTE)))
        runCurrent()
        assertEquals("Dentist in three minutes", rig.toasts.current.value?.title)
    }

    @Test
    fun `an event moved to a new time is nudged again`() = runTest {
        val rig = Rig(this, PhoneSettings(calendarNudges = true))
        backgroundScope.launch { rig.nudges.run() }
        rig.nudges.setEvents("phone", listOf(CalendarEvent("e1", "Stand-up", START + 10 * MINUTE)))
        advance(5 * MINUTE)
        rig.toasts.dismiss()
        rig.nudges.setEvents("phone", listOf(CalendarEvent("e1", "Stand-up", START + 2 * HOUR)))
        advance(2 * HOUR - 5 * MINUTE - 5 * MINUTE)
        assertEquals("Stand-up in five minutes", rig.toasts.current.value?.title)
    }

    @Test
    fun `nudges wait until the user turns them on`() = runTest {
        val rig = Rig(this, PhoneSettings(calendarNudges = false))
        backgroundScope.launch { rig.nudges.run() }
        rig.nudges.setEvents("phone", listOf(CalendarEvent("e1", "Stand-up", START + 30 * MINUTE)))
        advance(26 * MINUTE)
        assertNull(rig.toasts.current.value)
        rig.settings.update { it.copy(calendarNudges = true) }
        runCurrent()
        assertEquals("Stand-up in four minutes", rig.toasts.current.value?.title)
    }

    @Test
    fun `phone settings that cannot work are refused`() {
        assertThrows(IllegalArgumentException::class.java) { PhoneSettings(nudgeMinutes = 0).validated() }
    }
}
