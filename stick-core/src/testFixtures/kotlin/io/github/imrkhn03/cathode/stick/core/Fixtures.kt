package io.github.imrkhn03.cathode.stick.core

import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.pairing.DeviceRegistry
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.PairingGate
import io.github.imrkhn03.cathode.pairing.PairingPrompt
import io.github.imrkhn03.cathode.pairing.StickLinkAcceptor
import kotlinx.coroutines.channels.Channel

class MemoryStore : BlobStore {
    private var bytes: ByteArray? = null
    override fun read(): ByteArray? = bytes
    override fun write(bytes: ByteArray) {
        this.bytes = bytes
    }
}

class CodeBoard : PairingPrompt {
    val codes = Channel<String>(Channel.UNLIMITED)
    var showing: String? = null

    override fun show(deviceName: String, code: String) {
        showing = deviceName
        codes.trySend(code)
    }

    override fun dismiss() {
        showing = null
    }
}

class TestStick(port: Int = 0, features: List<Feature> = emptyList()) {
    val device = FakeDevice()
    val registry = DeviceRegistry(MemoryStore())
    val board = CodeBoard()
    val server = CommandServer(
        acceptor = StickLinkAcceptor(registry, PairingGate { System.currentTimeMillis() }, board) { 0 },
        registry = registry,
        handler = CommandHandler(device, features),
        device = device,
        features = features,
        requestedPort = port,
    )
}
