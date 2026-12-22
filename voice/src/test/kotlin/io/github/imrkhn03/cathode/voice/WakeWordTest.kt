package io.github.imrkhn03.cathode.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WakeWordTest {
    private fun eventsFor(vararg transcripts: Transcript): List<WakeEvent> {
        var matcher = WakeWordMatcher()
        return transcripts.mapNotNull { transcript ->
            val (next, event) = matcher.accept(transcript)
            matcher = next
            event
        }
    }

    @Test
    fun `the phrase wakes it and the rest of the sentence is the command`() {
        assertEquals("pause the movie", commandAfterWakeWord("hey cathode pause the movie"))
        assertEquals("what's the weather?", commandAfterWakeWord("Hey Cathode, what's the weather?"))
        assertEquals("volume up", commandAfterWakeWord("so anyway hey cathode volume up"))
    }

    @Test
    fun `common mis-hearings still count`() {
        for (heard in listOf("hey cathod", "a cathode", "hey kathode", "hey kathod", "hay cathode", "hey cath ode", "hey cat ode", "Hey, Cathode.")) {
            assertEquals(heard, "open hotstar", commandAfterWakeWord("$heard open hotstar"))
        }
    }

    @Test
    fun `ordinary speech does not wake it`() {
        for (heard in listOf("pause the movie", "hey catherine pause", "a cathedral in spain", "the cathode ray tube", "hey method man", "a cat hid under the bed", "cathode", "hey")) {
            assertNull(heard, commandAfterWakeWord(heard))
        }
    }

    @Test
    fun `it fires once while the sentence is still being spoken`() {
        val events = eventsFor(
            Transcript.Partial("hey"),
            Transcript.Partial("hey cath"),
            Transcript.Partial("hey cathode"),
            Transcript.Partial("hey cathode pause"),
            Transcript.Partial("hey cathode pause the movie"),
        )
        assertEquals(listOf<WakeEvent>(WakeEvent.Woke), events)
    }

    @Test
    fun `the final transcript delivers the command`() {
        val events = eventsFor(
            Transcript.Partial("hey cathode"),
            Transcript.Partial("hey cathode pause the"),
            Transcript.Final("Hey Cathode, pause the movie."),
        )
        assertEquals(listOf(WakeEvent.Woke, WakeEvent.Command("pause the movie.")), events)
    }

    @Test
    fun `the wake phrase alone gives an empty command`() {
        assertEquals(listOf(WakeEvent.Woke, WakeEvent.Command("")), eventsFor(Transcript.Partial("hey cathode"), Transcript.Final("hey cathode")))
    }

    @Test
    fun `speech without the phrase produces nothing`() {
        assertEquals(emptyList<WakeEvent>(), eventsFor(Transcript.Partial("pause the"), Transcript.Final("pause the movie")))
    }

    @Test
    fun `each new utterance can wake it again`() {
        val events = eventsFor(
            Transcript.Partial("hey cathode mute"),
            Transcript.Final("hey cathode mute"),
            Transcript.Partial("what a film"),
            Transcript.Final("what a film"),
            Transcript.Partial("a cathode volume up"),
            Transcript.Final("a cathode volume up"),
        )
        assertEquals(
            listOf(WakeEvent.Woke, WakeEvent.Command("mute"), WakeEvent.Woke, WakeEvent.Command("volume up")),
            events,
        )
    }

    @Test
    fun `a recogniser that only gives final transcripts still works`() {
        assertEquals(listOf<WakeEvent>(WakeEvent.Command("go home")), eventsFor(Transcript.Final("hey kathode go home")))
    }
}
