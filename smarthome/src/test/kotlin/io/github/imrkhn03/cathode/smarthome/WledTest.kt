package io.github.imrkhn03.cathode.smarthome

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WledTest {
    private fun strip(leds: Int): List<Rgb> = List(leds) { Rgb(it % 256, (it / 256) % 256, 7) }

    @Test
    fun `wled listens for realtime data on port 21324`() {
        assertEquals(21324, WLED_REALTIME_PORT)
    }

    @Test
    fun `a short strip is one drgb packet of protocol, timeout, then red green blue per led`() {
        val packets = wledPackets(listOf(Rgb(255, 128, 0), Rgb(1, 2, 3)), timeoutSeconds = 2)
        assertEquals(1, packets.size)
        assertArrayEquals(byteArrayOf(2, 2, 255.toByte(), 128.toByte(), 0, 1, 2, 3), packets.single())
    }

    @Test
    fun `the timeout byte says how long wled waits before taking the strip back`() {
        assertEquals(5.toByte(), wledPackets(strip(1), timeoutSeconds = 5).single()[1])
        assertEquals(255.toByte(), wledPackets(strip(1), timeoutSeconds = 255).single()[1])
        assertEquals(2.toByte(), wledPackets(strip(1)).single()[1])
        assertThrows(IllegalArgumentException::class.java) { wledPackets(strip(1), timeoutSeconds = 0) }
        assertThrows(IllegalArgumentException::class.java) { wledPackets(strip(1), timeoutSeconds = 256) }
    }

    @Test
    fun `490 leds is the most one drgb packet carries`() {
        val packet = wledPackets(strip(490)).single()
        assertEquals(2.toByte(), packet[0])
        assertEquals(2 + 490 * 3, packet.size)
    }

    @Test
    fun `one led more switches to dnrgb packets of at most 489 leds with a start index`() {
        val packets = wledPackets(strip(491))
        assertEquals(listOf(4 + 489 * 3, 4 + 2 * 3), packets.map { it.size })
        assertArrayEquals(byteArrayOf(4, 2, 0, 0), packets[0].copyOf(4))
        assertArrayEquals(byteArrayOf(4, 2, 0x01, 0xE9.toByte()), packets[1].copyOf(4))
    }

    @Test
    fun `dnrgb packets together carry every led in order`() {
        val colours = strip(1_200)
        val packets = wledPackets(colours)
        assertEquals(listOf(0, 489, 978), packets.map { (it[2].toInt() and 0xFF shl 8) or (it[3].toInt() and 0xFF) })
        val carried = packets.flatMap { packet ->
            packet.drop(4).chunked(3).map { (r, g, b) -> Rgb(r.toInt() and 0xFF, g.toInt() and 0xFF, b.toInt() and 0xFF) }
        }
        assertEquals(colours, carried)
    }

    @Test
    fun `no leds means nothing to send`() {
        assertEquals(emptyList<ByteArray>(), wledPackets(emptyList()))
    }
}
