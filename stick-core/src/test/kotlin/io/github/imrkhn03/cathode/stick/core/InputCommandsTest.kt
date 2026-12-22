package io.github.imrkhn03.cathode.stick.core

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.RemoteKey
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class InputCommandsTest {
    private val owner = Caller("phone", "Phone", DeviceRole.OWNER)
    private val guest = Caller("web", "Guest", DeviceRole.GUEST)

    private fun counted(): Pair<CommandHandler, IntArray> {
        val heard = intArrayOf(0)
        return CommandHandler(FakeDevice(), onInput = { heard[0]++ }) to heard
    }

    @Test
    fun `a key press counts as someone using the TV`() = runTest {
        val (handler, heard) = counted()
        handler.handle(owner, Command.Key(RemoteKey.OK))
        assertEquals(1, heard[0])
    }

    @Test
    fun `moving the cursor and typing count too`() = runTest {
        val (handler, heard) = counted()
        handler.handle(owner, Command.Pointer(0.1f, 0f))
        handler.handle(owner, Command.Text("hi"))
        assertEquals(2, heard[0])
    }

    @Test
    fun `a remote polling for status, picture or artwork does not`() = runTest {
        val (handler, heard) = counted()
        handler.handle(owner, Command.GetStatus)
        handler.handle(owner, Command.Preview())
        handler.handle(owner, Command.GetNowPlaying)
        handler.handle(owner, Command.Artwork)
        handler.handle(owner, Command.ListApps)
        assertEquals(0, heard[0])
    }

    @Test
    fun `a command the caller may not send does not count`() = runTest {
        val (handler, heard) = counted()
        handler.handle(guest, Command.Launch("com.example"))
        assertEquals(0, heard[0])
    }
}
