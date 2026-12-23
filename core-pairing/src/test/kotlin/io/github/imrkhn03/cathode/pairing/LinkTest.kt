package io.github.imrkhn03.cathode.pairing

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.LinkFrame
import io.github.imrkhn03.cathode.protocol.PROTOCOL_VERSION
import io.github.imrkhn03.cathode.protocol.Packet
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.protocol.Reply
import io.github.imrkhn03.cathode.protocol.Wire
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private class MemoryStore : BlobStore {
    var bytes: ByteArray? = null
    override fun read(): ByteArray? = bytes
    override fun write(bytes: ByteArray) {
        this.bytes = bytes
    }
}

/** One end of an in-memory pipe. Frames cross it as wire text, so serialization is exercised too. */
private class PipeEnd(private val outbox: Channel<String>, private val inbox: Channel<String>) : FrameTransport {
    val sent = mutableListOf<LinkFrame>()

    override suspend fun send(frame: LinkFrame) {
        sent += frame
        outbox.send(Wire.encodeFrame(frame))
    }

    override suspend fun receive(): LinkFrame = Wire.decodeFrame(inbox.receive())
}

private fun pipe(): Pair<PipeEnd, PipeEnd> {
    val up = Channel<String>(Channel.UNLIMITED)
    val down = Channel<String>(Channel.UNLIMITED)
    return PipeEnd(up, down) to PipeEnd(down, up)
}

private class RecordingPrompt : PairingPrompt {
    val code = CompletableDeferred<String>()
    var shownName: String? = null
    var dismissed = false

    override fun show(deviceName: String, code: String) {
        shownName = deviceName
        this.code.complete(code)
    }

    override fun dismiss() {
        dismissed = true
    }
}

class LinkTest {
    private var clock = 1_000L
    private val store = MemoryStore()
    private val registry = DeviceRegistry(store)
    private val gate = PairingGate { clock }

    private fun acceptor(prompt: PairingPrompt) = StickLinkAcceptor(registry, gate, prompt) { clock }

    private fun within(block: suspend CoroutineScope.() -> Unit) =
        runBlocking { withTimeout(60_000) { block() } }

    @Test
    fun `a remote that types the code is paired and can exchange packets`() = within {
        val (remoteEnd, tvEnd) = pipe()
        val prompt = RecordingPrompt()
        val accepted = async { acceptor(prompt).accept(tvEnd) }

        val remote = RemoteLink(remoteEnd)
        val paired = remote.pair("Imran's Pixel") { prompt.code.await() }
        val link = remote.open(paired)
        val tv = accepted.await()

        assertEquals("Imran's Pixel", prompt.shownName)
        assertTrue(prompt.dismissed)
        assertEquals(DeviceRole.OWNER, tv.device.role)
        assertEquals(paired.deviceId, tv.device.id)

        link.send(Packet.Request(1, Command.Key(RemoteKey.OK)))
        assertEquals(Packet.Request(1, Command.Key(RemoteKey.OK)), tv.link.receive())
        tv.link.send(Packet.Response(1, Reply.Ok))
        assertEquals(Packet.Response(1, Reply.Ok), link.receive())
    }

    @Test
    fun `neither the key nor typed text appears on the wire`() = within {
        val (remoteEnd, tvEnd) = pipe()
        val prompt = RecordingPrompt()
        val accepted = async { acceptor(prompt).accept(tvEnd) }
        val remote = RemoteLink(remoteEnd)
        val paired = remote.pair("Phone") { prompt.code.await() }
        remote.open(paired).send(Packet.Request(1, Command.Text("hunter2")))
        accepted.await().link.receive()

        val wire = (remoteEnd.sent + tvEnd.sent).joinToString("\n", transform = Wire::encodeFrame)
        assertTrue(Crypto.encode(paired.key) !in wire)
        assertTrue("hunter2" !in wire)
    }

    @Test
    fun `a paired remote reconnects without the code`() = within {
        val paired = pairOnce("Phone")
        val (remoteEnd, tvEnd) = pipe()
        val prompt = RecordingPrompt()
        val accepted = async { acceptor(prompt).accept(tvEnd) }
        RemoteLink(remoteEnd).open(paired)
        assertEquals(paired.deviceId, accepted.await().device.id)
        assertNull(prompt.shownName)
    }

    @Test
    fun `a phone that pairs twice is listed once`() = within {
        suspend fun pairTagged(): PairedKey {
            val (remoteEnd, tvEnd) = pipe()
            val prompt = RecordingPrompt()
            val accepted = async { acceptor(prompt).accept(tvEnd) }
            val remote = RemoteLink(remoteEnd)
            val paired = remote.pair("Phone", deviceTag = "phone-a") { prompt.code.await() }
            remote.open(paired)
            accepted.await()
            return paired
        }
        pairTagged()
        val second = pairTagged()
        assertEquals(listOf(second.deviceId), registry.devices.value.map { it.id })
    }

    @Test
    fun `the second remote joins the household, not as owner`() = within {
        pairOnce("First")
        val second = pairOnce("Second")
        assertEquals(DeviceRole.HOUSEHOLD, registry.find(second.deviceId)?.role)
        assertEquals(2, registry.devices.value.size)
    }

    @Test
    fun `a wrong code is refused, pairs nothing and counts against the gate`() = within {
        repeat(PairingGate.MAX_FAILURES) {
            val (remoteEnd, tvEnd) = pipe()
            val prompt = RecordingPrompt()
            val accepted = async { runCatching { acceptor(prompt).accept(tvEnd) } }
            val failure = runCatching { RemoteLink(remoteEnd).pair("Guesser") { wrong(prompt.code.await()) } }
            assertEquals(LinkFailure.WRONG_CODE, (failure.exceptionOrNull() as LinkException).failure)
            assertEquals(LinkFailure.WRONG_CODE, (accepted.await().exceptionOrNull() as LinkException).failure)
            assertTrue(prompt.dismissed)
        }
        assertTrue(registry.devices.value.isEmpty())

        val (remoteEnd, tvEnd) = pipe()
        val accepted = async { runCatching { acceptor(RecordingPrompt()).accept(tvEnd) } }
        val locked = runCatching { RemoteLink(remoteEnd).pair("Guesser") { "000000" } }
        assertEquals(LinkFailure.PAIRING_LOCKED, (locked.exceptionOrNull() as LinkException).failure)
        accepted.await()

        clock += PairingGate.LOCKOUT_MS
        pairOnce("Patient")
        assertEquals(1, registry.devices.value.size)
    }

    @Test
    fun `an unknown remote is told to pair`() = within {
        val (remoteEnd, tvEnd) = pipe()
        val accepted = async { runCatching { acceptor(RecordingPrompt()).accept(tvEnd) } }
        val stranger = PairedKey("0011223344556677", ByteArray(32) { 9 })
        val failure = runCatching { RemoteLink(remoteEnd).open(stranger) }
        assertEquals(LinkFailure.UNKNOWN_DEVICE, (failure.exceptionOrNull() as LinkException).failure)
        assertEquals(LinkFailure.UNKNOWN_DEVICE, (accepted.await().exceptionOrNull() as LinkException).failure)
    }

    @Test
    fun `a remote with a stale key spots that the TV proof does not match`() = within {
        val paired = pairOnce("Phone")
        val (remoteEnd, tvEnd) = pipe()
        val accepted = async { runCatching { acceptor(RecordingPrompt()).accept(tvEnd) } }
        val stale = PairedKey(paired.deviceId, ByteArray(32) { 7 })
        val failure = runCatching { RemoteLink(remoteEnd).open(stale) }
        assertEquals(LinkFailure.BAD_PROOF, (failure.exceptionOrNull() as LinkException).failure)
        accepted.cancel()
    }

    @Test
    fun `the TV refuses a forged session proof`() {
        val key = ByteArray(32) { 1 }
        val hello = RemoteHandshake(PairedKey(deviceIdFor(key), key)).hello()
        val tv = StickHandshake(hello, key)
        tv.challenge()
        val failure = assertThrows(LinkException::class.java) {
            tv.finish(LinkFrame.SessionProof(Crypto.encode(ByteArray(32))))
        }
        assertEquals(LinkFailure.BAD_PROOF, failure.failure)
    }

    @Test
    fun `an unsupported protocol version is refused before any pairing work`() = within {
        val (remoteEnd, tvEnd) = pipe()
        val prompt = RecordingPrompt()
        val accepted = async { runCatching { acceptor(prompt).accept(tvEnd) } }
        remoteEnd.send(LinkFrame.PairStart(PROTOCOL_VERSION + 1, "Future phone"))
        assertEquals(LinkFailure.UNSUPPORTED_VERSION, (accepted.await().exceptionOrNull() as LinkException).failure)
        assertNull(prompt.shownName)
    }

    @Test
    fun `a second pairing while one is on screen is told the TV is busy`() = within {
        val (firstRemote, firstTv) = pipe()
        val prompt = RecordingPrompt()
        val first = async { runCatching { acceptor(prompt).accept(firstTv) } }
        firstRemote.send(LinkFrame.PairStart(PROTOCOL_VERSION, "First"))
        prompt.code.await()

        val (secondRemote, secondTv) = pipe()
        val second = async { runCatching { acceptor(RecordingPrompt()).accept(secondTv) } }
        val busy = runCatching { RemoteLink(secondRemote).pair("Second") { "000000" } }
        assertEquals(LinkFailure.PAIRING_BUSY, (busy.exceptionOrNull() as LinkException).failure)
        second.await()
        first.cancel()
    }

    @Test
    fun `paired devices survive a restart`() = within {
        val paired = pairOnce("Phone")
        val reloaded = DeviceRegistry(store)
        assertEquals(paired.deviceId, reloaded.devices.value.single().id)
        assertTrue(reloaded.devices.value.single().keyBytes().contentEquals(paired.key))
    }

    @Test
    fun `removing a device ends its access`() = within {
        val paired = pairOnce("Phone")
        registry.remove(paired.deviceId)
        val (remoteEnd, tvEnd) = pipe()
        async { runCatching { acceptor(RecordingPrompt()).accept(tvEnd) } }
        val failure = runCatching { RemoteLink(remoteEnd).open(paired) }
        assertEquals(LinkFailure.UNKNOWN_DEVICE, (failure.exceptionOrNull() as LinkException).failure)
    }

    private suspend fun pairOnce(name: String): PairedKey = coroutineScope {
        val (remoteEnd, tvEnd) = pipe()
        val prompt = RecordingPrompt()
        val accepted = async {
            val acceptor = acceptor(prompt)
            runCatching { acceptor.accept(tvEnd) }
        }
        val remote = RemoteLink(remoteEnd)
        val paired = remote.pair(name) { prompt.code.await() }
        remote.open(paired)
        accepted.await().getOrThrow()
        paired
    }

    private fun wrong(code: String): String = if (code == "000000") "000001" else "000000"
}
