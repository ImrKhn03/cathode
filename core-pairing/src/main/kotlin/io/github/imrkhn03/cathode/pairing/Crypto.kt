package io.github.imrkhn03.cathode.pairing

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal object Crypto {
    private val random = SecureRandom()

    fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

    fun secureRandom(): SecureRandom = random

    fun sha256(vararg parts: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        parts.forEach { part ->
            digest.update(lengthPrefix(part))
            digest.update(part)
        }
        return digest.digest()
    }

    fun hmacSha256(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach { part ->
            mac.update(lengthPrefix(part))
            mac.update(part)
        }
        return mac.doFinal()
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun decode(text: String): ByteArray =
        try {
            Base64.getUrlDecoder().decode(text)
        } catch (e: IllegalArgumentException) {
            throw LinkException(LinkFailure.BAD_MESSAGE, "Field is not base64", e)
        }

    private fun lengthPrefix(part: ByteArray): ByteArray {
        val size = part.size
        return byteArrayOf((size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte())
    }
}

/** HKDF with HMAC-SHA256, RFC 5869. */
object Hkdf {
    private const val HASH_SIZE = 32

    fun derive(inputKey: ByteArray, salt: ByteArray, info: ByteArray, size: Int): ByteArray {
        require(size in 1..255 * HASH_SIZE) { "Unsupported output size $size" }
        val pseudoRandomKey = hmac(if (salt.isEmpty()) ByteArray(HASH_SIZE) else salt, inputKey)
        val output = ByteArray(size)
        var block = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < size) {
            block = hmac(pseudoRandomKey, block + info + counter.toByte())
            val take = minOf(block.size, size - offset)
            block.copyInto(output, offset, 0, take)
            offset += take
            counter++
        }
        return output
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }
}

/** A one-session P-256 key pair. The public half travels as X.509 SubjectPublicKeyInfo. */
internal class EphemeralKey {
    private val pair: KeyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"), Crypto.secureRandom())
        generateKeyPair()
    }

    val publicBytes: ByteArray get() = pair.public.encoded

    fun agree(peerPublic: ByteArray): ByteArray {
        val peer = try {
            KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peerPublic))
        } catch (e: java.security.GeneralSecurityException) {
            throw LinkException(LinkFailure.BAD_MESSAGE, "Peer key is not a P-256 public key", e)
        }
        return try {
            KeyAgreement.getInstance("ECDH").run {
                init(pair.private)
                doPhase(peer, true)
                generateSecret()
            }
        } catch (e: java.security.GeneralSecurityException) {
            throw LinkException(LinkFailure.BAD_MESSAGE, "Peer key was rejected", e)
        }
    }
}
