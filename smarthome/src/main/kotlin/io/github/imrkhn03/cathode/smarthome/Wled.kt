package io.github.imrkhn03.cathode.smarthome

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

const val WLED_REALTIME_PORT = 21324

/** Seconds WLED waits after the last packet before it goes back to its own effect. */
const val WLED_TIMEOUT_S = 2

private const val DRGB: Byte = 2
private const val DNRGB: Byte = 4
private const val DRGB_MAX_LEDS = 490
private const val DNRGB_MAX_LEDS = 489
private const val NO_TIMEOUT = 255

/**
 * WLED's UDP realtime packets for one frame of colours. A strip that fits goes out as a single DRGB packet.
 * A longer one is split into DNRGB packets, each saying which LED it starts at.
 */
fun wledPackets(colours: List<Rgb>, timeoutSeconds: Int = WLED_TIMEOUT_S): List<ByteArray> {
    require(timeoutSeconds in 1..NO_TIMEOUT) { "The WLED timeout is one byte and zero is not a time" }
    if (colours.isEmpty()) return emptyList()
    val timeout = timeoutSeconds.toByte()
    if (colours.size <= DRGB_MAX_LEDS) return listOf(byteArrayOf(DRGB, timeout) + rgbBytes(colours))
    return colours.chunked(DNRGB_MAX_LEDS).mapIndexed { chunk, leds ->
        val start = chunk * DNRGB_MAX_LEDS
        byteArrayOf(DNRGB, timeout, (start shr 8).toByte(), start.toByte()) + rgbBytes(leds)
    }
}

private fun rgbBytes(colours: List<Rgb>): ByteArray {
    val bytes = ByteArray(colours.size * 3)
    colours.forEachIndexed { led, colour ->
        bytes[led * 3] = colour.r.toByte()
        bytes[led * 3 + 1] = colour.g.toByte()
        bytes[led * 3 + 2] = colour.b.toByte()
    }
    return bytes
}

fun interface UdpSender {
    /** False when the datagram could not be sent. A lost frame is not retried because the next one replaces it. */
    suspend fun send(host: String, port: Int, payload: ByteArray): Boolean
}

class SocketUdpSender : UdpSender, Closeable {
    private val socket = lazy { DatagramSocket() }

    override suspend fun send(host: String, port: Int, payload: ByteArray): Boolean = withContext(Dispatchers.IO) {
        try {
            socket.value.send(DatagramPacket(payload, payload.size, InetAddress.getByName(host), port))
            true
        } catch (e: IOException) {
            false
        }
    }

    override fun close() {
        if (socket.isInitialized()) socket.value.close()
    }
}
