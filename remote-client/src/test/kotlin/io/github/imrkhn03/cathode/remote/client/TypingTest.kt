package io.github.imrkhn03.cathode.remote.client

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.EditAction
import org.junit.Assert.assertEquals
import org.junit.Test

class TypingTest {
    private val backspace = Command.Edit(EditAction.BACKSPACE)
    private val clear = Command.Edit(EditAction.CLEAR)

    @Test
    fun `typing sends only the new characters`() {
        assertEquals(listOf(Command.Text("d")), typingCommands("stranger thing", "stranger thingd"))
        assertEquals(listOf(Command.Text("hello")), typingCommands("", "hello"))
    }

    @Test
    fun `deleting sends one backspace per character`() {
        assertEquals(listOf(backspace, backspace), typingCommands("dune 2", "dune"))
    }

    @Test
    fun `an emoji is one backspace, not two`() {
        assertEquals(listOf(backspace), typingCommands("ok \uD83D\uDE00", "ok "))
    }

    @Test
    fun `autocorrect replaces only the changed tail`() {
        assertEquals(listOf(backspace, backspace, Command.Text("he ")), typingCommands("watch teh", "watch the "))
    }

    @Test
    fun `a different word from the first letter clears the field`() {
        assertEquals(listOf(clear, Command.Text("dune")), typingCommands("alien", "dune"))
        assertEquals(listOf(clear), typingCommands("alien", ""))
    }

    @Test
    fun `no change sends nothing`() {
        assertEquals(emptyList<Command>(), typingCommands("dune", "dune"))
    }

    @Test
    fun `a swapped emoji never sends half of one`() {
        assertEquals(listOf(clear, Command.Text("\uD83D\uDE01")), typingCommands("\uD83D\uDE00", "\uD83D\uDE01"))
    }
}
