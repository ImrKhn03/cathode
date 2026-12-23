package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ShellProtocolTest {
    private fun le(bytes: ByteArray) = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

    @Test
    fun `a resting pad sends no buttons, a centred hat, centred sticks and released triggers`() {
        val report = gamepadReport(GamepadState())
        assertEquals(GAMEPAD_REPORT_SIZE, report.size)
        val buf = le(report)
        assertEquals(0, buf.getShort(0).toInt())
        assertEquals(HAT_CENTRED, report[2].toInt() and 0x0F)
        assertEquals(listOf(0, 0, 0, 0), (0 until 4).map { buf.getShort(3 + it * 2).toInt() })
        assertEquals(0, report[11].toInt())
        assertEquals(0, report[12].toInt())
    }

    @Test
    fun `buttons land on the HID button numbers Linux maps to A, B, X, Y, the shoulders and start`() {
        val pressed = gamepadReport(GamepadState(buttons = setOf(PadButton.A, PadButton.Y, PadButton.START)))
        val bits = le(pressed).getShort(0).toInt() and 0xFFFF
        assertEquals((1 shl 0) or (1 shl 4) or (1 shl 11), bits)
    }

    @Test
    fun `sticks span the signed 16-bit range and are clamped at the edges`() {
        val buf = le(gamepadReport(GamepadState(leftX = 1f, leftY = -1f, rightX = 2f, rightY = 0.5f)))
        assertEquals(32767, buf.getShort(3).toInt())
        assertEquals(-32767, buf.getShort(5).toInt())
        assertEquals(32767, buf.getShort(7).toInt())
        assertEquals(16384, buf.getShort(9).toInt())
    }

    @Test
    fun `triggers go from 0 to 255`() {
        val report = gamepadReport(GamepadState(leftTrigger = 1f, rightTrigger = 0.5f))
        assertEquals(255, report[11].toInt() and 0xFF)
        assertEquals(128, report[12].toInt() and 0xFF)
    }

    @Test
    fun `the d-pad becomes the hat's eight directions, and opposite presses cancel`() {
        fun hat(vararg buttons: PadButton) = gamepadReport(GamepadState(buttons = buttons.toSet()))[2].toInt() and 0x0F
        assertEquals(0, hat(PadButton.UP))
        assertEquals(1, hat(PadButton.UP, PadButton.RIGHT))
        assertEquals(4, hat(PadButton.DOWN))
        assertEquals(7, hat(PadButton.UP, PadButton.LEFT))
        assertEquals(HAT_CENTRED, hat(PadButton.UP, PadButton.DOWN))
    }

    @Test
    fun `the create packet carries the name, the descriptor and its size where the kernel reads them`() {
        val packet = uhidCreate2("Cathode pad 1", vendor = 0x1209, product = 0x0C47, descriptor = GAMEPAD_DESCRIPTOR)
        val buf = le(packet)
        assertEquals(UHID_CREATE2, buf.getInt(0))
        assertEquals("Cathode pad 1", String(packet, 4, 13))
        assertEquals(0, packet[4 + 13].toInt())
        assertEquals(GAMEPAD_DESCRIPTOR.size, buf.getShort(260).toInt())
        assertEquals(BUS_VIRTUAL, buf.getShort(262).toInt())
        assertEquals(0x1209, buf.getInt(264))
        assertEquals(0x0C47, buf.getInt(268))
        assertArrayEquals(GAMEPAD_DESCRIPTOR, packet.copyOfRange(280, packet.size))
    }

    @Test
    fun `the input packet is the type, the report's length and the report`() {
        val report = gamepadReport(GamepadState(buttons = setOf(PadButton.B)))
        val packet = uhidInput2(report)
        val buf = le(packet)
        assertEquals(UHID_INPUT2, buf.getInt(0))
        assertEquals(report.size, buf.getShort(4).toInt())
        assertArrayEquals(report, packet.copyOfRange(6, packet.size))
    }

    @Test
    fun `the descriptor declares exactly the bytes a report carries`() {
        assertEquals(GAMEPAD_REPORT_SIZE * 8, descriptorInputBits(GAMEPAD_DESCRIPTOR))
    }

    @Test
    fun `the connection's owner is read from the kernel's table, matching both ports and only when established`() {
        val tcp = """
              sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
               0: 0100007F:B818 00000000:0000 0A 00000000:00000000 00:00000000 00000000  2000        0 7751 1
               1: 0100007F:C25F 0100007F:B818 01 00000000:00000000 00:00000000 00000000 10223        0 35431 1
               2: 0100007F:C260 0100007F:B818 06 00000000:00000000 03:00000788 00000000 10999        0 0 3
               3: 0100007F:B818 0100007F:C25F 01 00000000:00000000 00:00000000 00000000  2000        0 35432 1
        """.trimIndent()
        assertEquals(10223, tcpOwnerUid(tcp, clientPort = 0xC25F, serverPort = SHELL_PORT))
        assertNull(tcpOwnerUid(tcp, clientPort = 0xC260, serverPort = SHELL_PORT))
        assertNull(tcpOwnerUid(tcp, clientPort = 0xC261, serverPort = SHELL_PORT))
        assertEquals(0xB818, SHELL_PORT)
    }

    @Test
    fun `the IPv6 table is read the same way`() {
        val tcp6 = """
              sl  local_address                         remote_address                        st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
               0: 0000000000000000FFFF00000100007F:C25F 0000000000000000FFFF00000100007F:B818 01 00000000:00000000 00:00000000 00000000 10223        0 1 1
        """.trimIndent()
        assertEquals(10223, tcpOwnerUid(tcp6, clientPort = 0xC25F, serverPort = SHELL_PORT))
    }

    @Test
    fun `requests and replies survive a round trip, and junk is no request`() {
        val request = ShellRequest.Gamepad(slot = 2, state = GamepadState(buttons = setOf(PadButton.X), leftX = 0.25f))
        assertEquals(request, ShellWire.request(ShellWire.encode(request)))
        assertEquals(ShellReply(ok = true, detail = "fine"), ShellWire.reply(ShellWire.encode(ShellReply(ok = true, detail = "fine"))))
        assertNull(ShellWire.request("{not json"))
        assertNull(ShellWire.request("""{"op":"launch-missiles"}"""))
    }

    @Test
    fun `the assistant requests survive the wire`() {
        val requests = listOf(
            ShellRequest.AssistantApp,
            ShellRequest.Assistant(displayId = 13),
            ShellRequest.AssistantCheck(taskId = 173),
            ShellRequest.AssistantDismiss(taskId = 173),
            ShellRequest.YouTubeLink,
        )
        for (request in requests) {
            assertEquals(request, ShellWire.request(ShellWire.encode(request)))
        }
    }
}
