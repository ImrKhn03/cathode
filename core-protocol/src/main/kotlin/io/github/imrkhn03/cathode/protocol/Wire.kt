package io.github.imrkhn03.cathode.protocol

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

class MalformedFrameException(message: String, cause: Throwable? = null) : Exception(message, cause)

object Wire {
    private val json = Json {
        ignoreUnknownKeys = true
        classDiscriminator = "t"
        encodeDefaults = false
    }

    fun encodeFrame(frame: LinkFrame): String = json.encodeToString(LinkFrame.serializer(), frame)

    fun decodeFrame(text: String): LinkFrame = decode(text) { json.decodeFromString(LinkFrame.serializer(), it) }

    fun encodePacket(packet: Packet): ByteArray =
        json.encodeToString(Packet.serializer(), packet).encodeToByteArray()

    fun decodePacket(bytes: ByteArray): Packet =
        decode(bytes.decodeToString()) { json.decodeFromString(Packet.serializer(), it) }

    private inline fun <T> decode(text: String, parse: (String) -> T): T =
        try {
            parse(text)
        } catch (e: SerializationException) {
            throw MalformedFrameException("Unreadable message", e)
        } catch (e: IllegalArgumentException) {
            throw MalformedFrameException("Unreadable message", e)
        }
}
