package io.github.imrkhn03.cathode.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WireTest {
    @Test
    fun `a request survives a round trip`() {
        val packet = Packet.Request(7, Command.Key(RemoteKey.DPAD_LEFT))
        assertEquals(packet, Wire.decodePacket(Wire.encodePacket(packet)))
    }

    @Test
    fun `every command kind survives a round trip`() {
        val commands = listOf(
            Command.Key(RemoteKey.OK),
            Command.Text("lo-fi beats"),
            Command.Edit(EditAction.BACKSPACE),
            Command.Launch("com.netflix.mediaclient"),
            Command.Power(PowerAction.STANDBY),
            Command.ListApps,
            Command.AppIcon("com.spotify.music"),
            Command.GetStatus,
        )
        commands.forEachIndexed { index, command ->
            val packet = Packet.Request(index.toLong(), command)
            assertEquals(packet, Wire.decodePacket(Wire.encodePacket(packet)))
        }
    }

    @Test
    fun `the wire format names the message kind`() {
        val text = Wire.encodePacket(Packet.Request(1, Command.Key(RemoteKey.BACK))).decodeToString()
        assertEquals("""{"t":"req","id":1,"command":{"t":"key","key":"BACK"}}""", text)
    }

    @Test
    fun `fields added by a newer peer are ignored`() {
        val text = """{"t":"req","id":3,"command":{"t":"key","key":"HOME","held":true},"trace":"x"}"""
        assertEquals(Packet.Request(3, Command.Key(RemoteKey.HOME)), Wire.decodePacket(text.encodeToByteArray()))
    }

    @Test
    fun `an unknown key is refused as malformed`() {
        val text = """{"t":"req","id":3,"command":{"t":"key","key":"SELF_DESTRUCT"}}"""
        assertThrows(MalformedFrameException::class.java) { Wire.decodePacket(text.encodeToByteArray()) }
    }

    @Test
    fun `text that is not a frame is refused as malformed`() {
        assertThrows(MalformedFrameException::class.java) { Wire.decodeFrame("not json") }
        assertThrows(MalformedFrameException::class.java) { Wire.decodeFrame("""{"t":"no-such-frame"}""") }
    }

    @Test
    fun `a handshake frame survives a round trip`() {
        val frame = LinkFrame.SessionHello(PROTOCOL_VERSION, "ab12", "bm9uY2U", "a2V5")
        assertEquals(frame, Wire.decodeFrame(Wire.encodeFrame(frame)))
    }
}
