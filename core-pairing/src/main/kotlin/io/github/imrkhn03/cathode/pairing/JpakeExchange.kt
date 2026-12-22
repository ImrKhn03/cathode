package io.github.imrkhn03.cathode.pairing

import io.github.imrkhn03.cathode.protocol.JpakeRound1
import io.github.imrkhn03.cathode.protocol.JpakeRound2
import org.bouncycastle.crypto.CryptoException
import org.bouncycastle.crypto.agreement.jpake.JPAKEParticipant
import org.bouncycastle.crypto.agreement.jpake.JPAKEPrimeOrderGroups
import org.bouncycastle.crypto.agreement.jpake.JPAKERound1Payload
import org.bouncycastle.crypto.agreement.jpake.JPAKERound2Payload
import org.bouncycastle.crypto.agreement.jpake.JPAKERound3Payload
import org.bouncycastle.crypto.digests.SHA256Digest
import java.math.BigInteger

enum class Side(internal val id: String) {
    REMOTE("cathode-remote"),
    TV("cathode-tv"),
    ;

    internal val peer: Side get() = if (this == TV) REMOTE else TV
}

const val PAIRING_CODE_LENGTH = 6

fun newPairingCode(): String =
    Crypto.secureRandom().nextInt(1_000_000).toString().padStart(PAIRING_CODE_LENGTH, '0')

/**
 * J-PAKE (RFC 8236) over the pairing code. The code never crosses the wire, and a peer that does not know it
 * gets one guess per run with nothing to test offline. Each side must create its own payload for a round
 * before validating the peer's payload for that round: the BouncyCastle participant enforces that order.
 */
internal class JpakeExchange(private val side: Side, code: String) {
    private val participant = JPAKEParticipant(
        side.id,
        code.toCharArray(),
        JPAKEPrimeOrderGroups.NIST_3072,
        SHA256Digest(),
        Crypto.secureRandom(),
    )
    private var keyingMaterial: BigInteger? = null

    fun round1(): JpakeRound1 {
        val payload = participant.createRound1PayloadToSend()
        return JpakeRound1(
            gx1 = hex(payload.gx1),
            gx2 = hex(payload.gx2),
            proofX1 = payload.knowledgeProofForX1.map(::hex),
            proofX2 = payload.knowledgeProofForX2.map(::hex),
        )
    }

    fun acceptRound1(message: JpakeRound1) = validating {
        participant.validateRound1PayloadReceived(
            JPAKERound1Payload(
                side.peer.id,
                big(message.gx1),
                big(message.gx2),
                proof(message.proofX1),
                proof(message.proofX2),
            ),
        )
    }

    fun round2(): JpakeRound2 {
        val payload = participant.createRound2PayloadToSend()
        return JpakeRound2(a = hex(payload.a), proofX2s = payload.knowledgeProofForX2s.map(::hex))
    }

    fun acceptRound2(message: JpakeRound2) = validating {
        participant.validateRound2PayloadReceived(
            JPAKERound2Payload(side.peer.id, big(message.a), proof(message.proofX2s)),
        )
    }

    fun confirmation(): String {
        val material = participant.calculateKeyingMaterial()
        keyingMaterial = material
        return hex(participant.createRound3PayloadToSend(material).macTag)
    }

    fun peerKnowsTheCode(peerConfirmation: String): Boolean {
        val material = checkNotNull(keyingMaterial) { "confirmation() must run first" }
        val tag = big(peerConfirmation)
        return try {
            participant.validateRound3PayloadReceived(JPAKERound3Payload(side.peer.id, tag), material)
            true
        } catch (_: CryptoException) {
            false
        }
    }

    fun deviceKey(): ByteArray {
        val material = checkNotNull(keyingMaterial) { "confirmation() must run first" }
        return Hkdf.derive(material.toByteArray(), PAIRING_SALT, "device-key".encodeToByteArray(), DEVICE_KEY_SIZE)
    }

    private inline fun validating(block: () -> Unit) {
        try {
            block()
        } catch (e: CryptoException) {
            throw LinkException(LinkFailure.BAD_MESSAGE, "Pairing message failed validation", e)
        }
    }

    private companion object {
        const val MAX_HEX_LENGTH = 800
        const val PROOF_PARTS = 2

        fun hex(value: BigInteger): String = value.toString(16)

        fun big(text: String): BigInteger {
            if (text.isEmpty() || text.length > MAX_HEX_LENGTH) {
                throw LinkException(LinkFailure.BAD_MESSAGE, "Pairing number has an invalid length")
            }
            return try {
                BigInteger(text, 16)
            } catch (e: NumberFormatException) {
                throw LinkException(LinkFailure.BAD_MESSAGE, "Pairing number is not hex", e)
            }
        }

        fun proof(parts: List<String>): Array<BigInteger> {
            if (parts.size != PROOF_PARTS) {
                throw LinkException(LinkFailure.BAD_MESSAGE, "Pairing proof has the wrong shape")
            }
            return parts.map(::big).toTypedArray()
        }
    }
}

internal val PAIRING_SALT = "cathode/pair/v1".encodeToByteArray()
internal const val DEVICE_KEY_SIZE = 32

fun deviceIdFor(deviceKey: ByteArray): String =
    Hkdf.derive(deviceKey, PAIRING_SALT, "device-id".encodeToByteArray(), 8).joinToString("") { "%02x".format(it) }
