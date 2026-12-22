package io.github.imrkhn03.cathode.pairing

import io.github.imrkhn03.cathode.protocol.LinkFrame
import io.github.imrkhn03.cathode.protocol.PROTOCOL_VERSION

/** What a remote keeps after pairing: enough to open sessions without the code. */
class PairedKey(val deviceId: String, val key: ByteArray)

private const val NONCE_SIZE = 32
private val TV_LABEL = "cathode/tv".encodeToByteArray()
private val REMOTE_LABEL = "cathode/remote".encodeToByteArray()

private fun authKey(deviceKey: ByteArray): ByteArray =
    Hkdf.derive(deviceKey, PAIRING_SALT, "session-auth".encodeToByteArray(), DEVICE_KEY_SIZE)

private fun transcript(
    deviceId: String,
    remoteNonce: ByteArray,
    remoteEphemeral: ByteArray,
    tvNonce: ByteArray,
    tvEphemeral: ByteArray,
): ByteArray = Crypto.sha256(deviceId.encodeToByteArray(), remoteNonce, remoteEphemeral, tvNonce, tvEphemeral)

private fun channelFor(side: Side, deviceKey: ByteArray, shared: ByteArray, transcript: ByteArray): SecureChannel {
    val remoteToTv = Hkdf.derive(shared, deviceKey, transcript + "remote-to-tv".encodeToByteArray(), DEVICE_KEY_SIZE)
    val tvToRemote = Hkdf.derive(shared, deviceKey, transcript + "tv-to-remote".encodeToByteArray(), DEVICE_KEY_SIZE)
    return when (side) {
        Side.REMOTE -> SecureChannel(sendKey = remoteToTv, receiveKey = tvToRemote)
        Side.TV -> SecureChannel(sendKey = tvToRemote, receiveKey = remoteToTv)
    }
}

private fun nonceOf(text: String): ByteArray =
    Crypto.decode(text).also {
        if (it.size != NONCE_SIZE) throw LinkException(LinkFailure.BAD_MESSAGE, "Nonce has the wrong size")
    }

/**
 * Mutual proof of the pairing key plus a fresh P-256 exchange, so a key that leaks later cannot open
 * recorded sessions. The TV proves itself first, which lets a remote spot an impostor before answering.
 */
internal class RemoteHandshake(private val paired: PairedKey) {
    private val ephemeral = EphemeralKey()
    private val nonce = Crypto.randomBytes(NONCE_SIZE)

    fun hello(): LinkFrame.SessionHello = LinkFrame.SessionHello(
        version = PROTOCOL_VERSION,
        deviceId = paired.deviceId,
        nonce = Crypto.encode(nonce),
        ephemeralKey = Crypto.encode(ephemeral.publicBytes),
    )

    fun finish(challenge: LinkFrame.SessionChallenge): Pair<LinkFrame.SessionProof, SecureChannel> {
        val tvEphemeral = Crypto.decode(challenge.ephemeralKey)
        val hash = transcript(paired.deviceId, nonce, ephemeral.publicBytes, nonceOf(challenge.nonce), tvEphemeral)
        val auth = authKey(paired.key)
        if (!Crypto.constantTimeEquals(Crypto.hmacSha256(auth, TV_LABEL, hash), Crypto.decode(challenge.mac))) {
            throw LinkException(LinkFailure.BAD_PROOF, "The TV did not prove it holds the pairing key")
        }
        val channel = channelFor(Side.REMOTE, paired.key, ephemeral.agree(tvEphemeral), hash)
        return LinkFrame.SessionProof(Crypto.encode(Crypto.hmacSha256(auth, REMOTE_LABEL, hash))) to channel
    }
}

internal class StickHandshake(hello: LinkFrame.SessionHello, private val deviceKey: ByteArray) {
    private val ephemeral = EphemeralKey()
    private val nonce = Crypto.randomBytes(NONCE_SIZE)
    private val remoteEphemeral = Crypto.decode(hello.ephemeralKey)
    private val hash = transcript(hello.deviceId, nonceOf(hello.nonce), remoteEphemeral, nonce, ephemeral.publicBytes)
    private val auth = authKey(deviceKey)

    fun challenge(): LinkFrame.SessionChallenge = LinkFrame.SessionChallenge(
        nonce = Crypto.encode(nonce),
        ephemeralKey = Crypto.encode(ephemeral.publicBytes),
        mac = Crypto.encode(Crypto.hmacSha256(auth, TV_LABEL, hash)),
    )

    fun finish(proof: LinkFrame.SessionProof): SecureChannel {
        if (!Crypto.constantTimeEquals(Crypto.hmacSha256(auth, REMOTE_LABEL, hash), Crypto.decode(proof.mac))) {
            throw LinkException(LinkFailure.BAD_PROOF, "The remote did not prove it holds the pairing key")
        }
        return channelFor(Side.TV, deviceKey, ephemeral.agree(remoteEphemeral), hash)
    }
}
