package io.github.imrkhn03.cathode.pairing

import io.github.imrkhn03.cathode.protocol.LinkFrame
import io.github.imrkhn03.cathode.protocol.MalformedFrameException
import io.github.imrkhn03.cathode.protocol.PROTOCOL_VERSION
import io.github.imrkhn03.cathode.protocol.Packet
import io.github.imrkhn03.cathode.protocol.Wire
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** An ordered, reliable frame pipe. [receive] throws when the peer goes away. */
interface FrameTransport {
    suspend fun send(frame: LinkFrame)
    suspend fun receive(): LinkFrame
}

interface PairingPrompt {
    fun show(deviceName: String, code: String)
    fun dismiss()
}

class SecureLink internal constructor(private val transport: FrameTransport, private val channel: SecureChannel) {
    private val sendMutex = Mutex()

    suspend fun send(packet: Packet) = sendMutex.withLock {
        transport.send(LinkFrame.Sealed(Crypto.encode(channel.seal(Wire.encodePacket(packet)))))
    }

    suspend fun receive(): Packet = when (val frame = transport.receive()) {
        is LinkFrame.Sealed -> Wire.decodePacket(channel.open(Crypto.decode(frame.payload)))
        is LinkFrame.Reject -> throw LinkException(LinkFailure.of(frame.reason), "The peer closed the link")
        else -> throw LinkException(LinkFailure.BAD_MESSAGE, "Expected a sealed frame")
    }
}

class RemoteLink(private val transport: FrameTransport) {
    /** Runs pairing. [askCode] suspends until the person has typed the code shown on the TV. */
    suspend fun pair(deviceName: String, deviceTag: String = "", askCode: suspend () -> String): PairedKey {
        transport.send(LinkFrame.PairStart(PROTOCOL_VERSION, deviceName, deviceTag))
        val tvRound1 = expect<LinkFrame.PairRound1>()
        val exchange = JpakeExchange(Side.REMOTE, askCode())
        transport.send(LinkFrame.PairRound1(exchange.round1()))
        exchange.acceptRound1(tvRound1.round1)
        transport.send(LinkFrame.PairRound2(exchange.round2()))
        exchange.acceptRound2(expect<LinkFrame.PairRound2>().round2)
        transport.send(LinkFrame.PairConfirm(exchange.confirmation()))
        val done = expect<LinkFrame.PairDone>()
        if (!exchange.peerKnowsTheCode(done.macTag)) {
            throw LinkException(LinkFailure.BAD_PROOF, "The TV did not prove it knows the code")
        }
        val key = exchange.deviceKey()
        return PairedKey(deviceIdFor(key), key)
    }

    suspend fun open(paired: PairedKey): SecureLink {
        val handshake = RemoteHandshake(paired)
        transport.send(handshake.hello())
        val (proof, channel) = handshake.finish(expect<LinkFrame.SessionChallenge>())
        transport.send(proof)
        return SecureLink(transport, channel)
    }

    private suspend inline fun <reified T : LinkFrame> expect(): T = when (val frame = transport.receive()) {
        is T -> frame
        is LinkFrame.Reject -> throw LinkException(LinkFailure.of(frame.reason), "The TV refused: ${frame.reason}")
        else -> throw LinkException(LinkFailure.BAD_MESSAGE, "Unexpected ${frame::class.simpleName}")
    }
}

class AcceptedLink(val device: PairedDevice, val link: SecureLink)

class StickLinkAcceptor(
    private val registry: DeviceRegistry,
    private val gate: PairingGate,
    private val prompt: PairingPrompt,
    private val nowMs: () -> Long,
) {
    /**
     * Takes one connection through optional pairing and then the session handshake. On failure the peer is
     * told why before the [LinkException] propagates.
     */
    suspend fun accept(transport: FrameTransport): AcceptedLink =
        try {
            var first = transport.receive()
            if (first is LinkFrame.PairStart) {
                pair(transport, first)
                first = transport.receive()
            }
            val hello = first as? LinkFrame.SessionHello
                ?: throw LinkException(LinkFailure.BAD_MESSAGE, "Expected a session hello")
            openSession(transport, hello)
        } catch (e: MalformedFrameException) {
            throw refuse(transport, LinkException(LinkFailure.BAD_MESSAGE, "Unreadable frame", e))
        } catch (e: LinkException) {
            throw refuse(transport, e)
        }

    private suspend fun refuse(transport: FrameTransport, failure: LinkException): LinkException {
        withContext(NonCancellable) {
            runCatching { transport.send(LinkFrame.Reject(failure.failure.reject)) }
        }
        return failure
    }

    private suspend fun pair(transport: FrameTransport, start: LinkFrame.PairStart) {
        requireVersion(start.version)
        gate.enter()?.let { throw LinkException(it, "Pairing is not available right now") }
        var paired = false
        try {
            val code = newPairingCode()
            val exchange = JpakeExchange(Side.TV, code)
            prompt.show(start.deviceName.take(MAX_NAME_LENGTH), code)
            transport.send(LinkFrame.PairRound1(exchange.round1()))
            exchange.acceptRound1(expect<LinkFrame.PairRound1>(transport).round1)
            val remoteRound2 = expect<LinkFrame.PairRound2>(transport).round2
            transport.send(LinkFrame.PairRound2(exchange.round2()))
            exchange.acceptRound2(remoteRound2)
            val remoteConfirmation = expect<LinkFrame.PairConfirm>(transport).macTag
            val confirmation = exchange.confirmation()
            if (!exchange.peerKnowsTheCode(remoteConfirmation)) {
                throw LinkException(LinkFailure.WRONG_CODE, "The remote sent the wrong code")
            }
            registry.add(start.deviceName.take(MAX_NAME_LENGTH), exchange.deviceKey(), nowMs(), start.deviceTag.take(MAX_TAG_LENGTH))
            transport.send(LinkFrame.PairDone(confirmation))
            paired = true
        } finally {
            prompt.dismiss()
            gate.leave(paired)
        }
    }

    private suspend fun openSession(transport: FrameTransport, hello: LinkFrame.SessionHello): AcceptedLink {
        requireVersion(hello.version)
        val device = registry.find(hello.deviceId)
            ?: throw LinkException(LinkFailure.UNKNOWN_DEVICE, "This remote is not paired")
        val handshake = StickHandshake(hello, device.keyBytes())
        transport.send(handshake.challenge())
        val channel = handshake.finish(expect<LinkFrame.SessionProof>(transport))
        return AcceptedLink(device, SecureLink(transport, channel))
    }

    private fun requireVersion(version: Int) {
        if (version != PROTOCOL_VERSION) {
            throw LinkException(LinkFailure.UNSUPPORTED_VERSION, "Protocol version $version is not supported")
        }
    }

    private suspend inline fun <reified T : LinkFrame> expect(transport: FrameTransport): T =
        transport.receive() as? T ?: throw LinkException(LinkFailure.BAD_MESSAGE, "Unexpected frame")

    private companion object {
        const val MAX_NAME_LENGTH = 40
        const val MAX_TAG_LENGTH = 64
    }
}
