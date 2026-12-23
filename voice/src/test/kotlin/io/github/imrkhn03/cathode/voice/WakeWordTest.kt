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
    fun `the name said alone waits for the command in the next sentence`() {
        val events = eventsFor(
            Transcript.Partial("hey cathode"),
            Transcript.Final("hey cathode"),
            Transcript.Partial("pause the"),
            Transcript.Final("pause the movie"),
        )
        assertEquals(listOf(WakeEvent.Woke, WakeEvent.Command("pause the movie")), events)
    }

    @Test
    fun `the name alone wakes it when the recogniser only gives the whole sentence`() {
        assertEquals(
            listOf(WakeEvent.Woke, WakeEvent.Command("go home")),
            eventsFor(Transcript.Final("Hey Cathode."), Transcript.Final("go home")),
        )
    }

    @Test
    fun `the name said again while it waits does not become the command`() {
        val events = eventsFor(Transcript.Final("hey cathode"), Transcript.Final("hey cathode"), Transcript.Final("hey cathode mute"))
        assertEquals(listOf(WakeEvent.Woke, WakeEvent.Command("mute")), events)
    }

    @Test
    fun `it waits for one sentence only`() {
        val events = eventsFor(Transcript.Final("hey cathode"), Transcript.Final("volume up"), Transcript.Final("what a film"))
        assertEquals(listOf(WakeEvent.Woke, WakeEvent.Command("volume up")), events)
    }

    @Test
    fun `silence after the name ends the wait with nothing to do`() {
        assertEquals(listOf(WakeEvent.Woke, WakeEvent.Command("")), eventsFor(Transcript.Final("hey cathode"), Transcript.Final("")))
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

    @Test
    fun `a greeting followed by something else is reported as the two words heard`() {
        assertEquals("cat hold", heardAfterGreeting("so hey cat hold pause the movie"))
        assertEquals("jude", heardAfterGreeting("Hey Jude."))
    }

    @Test
    fun `speech with no clear greeting reports nothing`() {
        assertNull(heardAfterGreeting("pause the movie"))
        assertNull(heardAfterGreeting("he took a train"))
        assertNull(heardAfterGreeting("hey"))
    }

    private fun eventsWithAssistant(vararg transcripts: Transcript): List<WakeEvent> {
        var matcher = WakeWordMatcher(assistant = "Gemini")
        return transcripts.mapNotNull { transcript ->
            val (next, event) = matcher.accept(transcript)
            matcher = next
            event
        }
    }

    @Test
    fun `the phone's assistant is called by its own name, as soon as the name is heard`() {
        val events = eventsWithAssistant(
            Transcript.Partial("hey"),
            Transcript.Partial("hey Gemini"),
            Transcript.Partial("hey Gemini play some jazz"),
            Transcript.Final("Hey Gemini, play some jazz"),
        )
        assertEquals(listOf<WakeEvent>(WakeEvent.Assistant), events)
    }

    @Test
    fun `it is called when the recogniser only gives the whole sentence`() {
        assertEquals(listOf<WakeEvent>(WakeEvent.Assistant), eventsWithAssistant(Transcript.Final("okay Gemini")))
    }

    @Test
    fun `it can be called again in the next sentence`() {
        val events = eventsWithAssistant(Transcript.Final("hey Gemini"), Transcript.Partial("hey Gemini"))
        assertEquals(listOf<WakeEvent>(WakeEvent.Assistant, WakeEvent.Assistant), events)
    }

    @Test
    fun `near misses of the assistant's name count and other words do not`() {
        for (heard in listOf("hey gemini", "Hey Gemni", "hi jemini", "ok Gemini.")) {
            assertEquals(heard, listOf<WakeEvent>(WakeEvent.Assistant), eventsWithAssistant(Transcript.Final(heard)))
        }
        for (heard in listOf("hey german", "gemini is a star sign", "hey there")) {
            assertEquals(heard, emptyList<WakeEvent>(), eventsWithAssistant(Transcript.Final(heard)))
        }
    }

    @Test
    fun `the assistant can be called while Cathode waits for its command`() {
        assertEquals(
            listOf(WakeEvent.Woke, WakeEvent.Assistant),
            eventsWithAssistant(Transcript.Final("hey cathode"), Transcript.Final("hey gemini")),
        )
    }

    @Test
    fun `Cathode still answers to its own name beside the assistant`() {
        val events = eventsWithAssistant(Transcript.Partial("hey cathode"), Transcript.Final("hey cathode pause"))
        assertEquals(listOf(WakeEvent.Woke, WakeEvent.Command("pause")), events)
    }

    @Test
    fun `without an assistant its name means nothing`() {
        assertEquals(emptyList<WakeEvent>(), eventsFor(Transcript.Final("hey Gemini play some jazz")))
    }
}
