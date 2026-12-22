package io.github.imrkhn03.cathode.pairing

import io.github.imrkhn03.cathode.protocol.LinkFrame
import io.github.imrkhn03.cathode.protocol.Wire
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.readText

class WebSocketTransport(private val session: WebSocketSession) : FrameTransport {
    override suspend fun send(frame: LinkFrame) = session.send(Frame.Text(Wire.encodeFrame(frame)))

    override suspend fun receive(): LinkFrame {
        while (true) {
            val frame = session.incoming.receive()
            if (frame is Frame.Text) return Wire.decodeFrame(frame.readText())
        }
    }
}
