package io.github.imrkhn03.cathode.pairing

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM in each direction with an implicit message counter as the nonce. The transport is ordered and
 * reliable, so a dropped, repeated or reordered message makes the counters disagree and fails to open.
 */
class SecureChannel internal constructor(sendKey: ByteArray, receiveKey: ByteArray) {
    private val sendKey = SecretKeySpec(sendKey, "AES")
    private val receiveKey = SecretKeySpec(receiveKey, "AES")
    private val sendLock = Any()
    private val receiveLock = Any()
    private var sent = 0L
    private var received = 0L

    fun seal(plain: ByteArray): ByteArray = synchronized(sendLock) {
        cipher(Cipher.ENCRYPT_MODE, sendKey, sent++).doFinal(plain)
    }

    fun open(sealed: ByteArray): ByteArray = synchronized(receiveLock) {
        val plain = try {
            cipher(Cipher.DECRYPT_MODE, receiveKey, received).doFinal(sealed)
        } catch (e: GeneralSecurityException) {
            throw LinkException(LinkFailure.BAD_PROOF, "Message failed authentication", e)
        }
        received++
        plain
    }

    private fun cipher(mode: Int, key: SecretKeySpec, counter: Long): Cipher {
        val nonce = ByteBuffer.allocate(NONCE_SIZE).putInt(0).putLong(counter).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(TAG_BITS, nonce)) }
    }

    private companion object {
        const val NONCE_SIZE = 12
        const val TAG_BITS = 128
    }
}
