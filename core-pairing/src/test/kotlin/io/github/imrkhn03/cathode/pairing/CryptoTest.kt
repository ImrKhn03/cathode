package io.github.imrkhn03.cathode.pairing

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CryptoTest {
    private fun hex(text: String): ByteArray = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `hkdf matches RFC 5869 test case 1`() {
        val output = Hkdf.derive(
            inputKey = hex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"),
            salt = hex("000102030405060708090a0b0c"),
            info = hex("f0f1f2f3f4f5f6f7f8f9"),
            size = 42,
        )
        assertArrayEquals(
            hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"),
            output,
        )
    }

    @Test
    fun `hkdf matches RFC 5869 test case 3 with empty salt and info`() {
        val output = Hkdf.derive(
            inputKey = hex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"),
            salt = ByteArray(0),
            info = ByteArray(0),
            size = 42,
        )
        assertArrayEquals(
            hex("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8"),
            output,
        )
    }

    private fun channelPair(): Pair<SecureChannel, SecureChannel> {
        val a = ByteArray(32) { 1 }
        val b = ByteArray(32) { 2 }
        return SecureChannel(sendKey = a, receiveKey = b) to SecureChannel(sendKey = b, receiveKey = a)
    }

    @Test
    fun `a sealed message opens on the other side`() {
        val (remote, tv) = channelPair()
        assertEquals("pause", tv.open(remote.seal("pause".encodeToByteArray())).decodeToString())
        assertEquals("ok", remote.open(tv.seal("ok".encodeToByteArray())).decodeToString())
    }

    @Test
    fun `the same text seals differently each time`() {
        val (remote, _) = channelPair()
        val first = remote.seal("pause".encodeToByteArray())
        val second = remote.seal("pause".encodeToByteArray())
        assertFalse(first.contentEquals(second))
    }

    @Test
    fun `a tampered message is refused`() {
        val (remote, tv) = channelPair()
        val sealed = remote.seal("pause".encodeToByteArray())
        sealed[0] = (sealed[0].toInt() xor 1).toByte()
        val failure = assertThrows(LinkException::class.java) { tv.open(sealed) }
        assertEquals(LinkFailure.BAD_PROOF, failure.failure)
    }

    @Test
    fun `a replayed message is refused`() {
        val (remote, tv) = channelPair()
        val sealed = remote.seal("volume up".encodeToByteArray())
        tv.open(sealed)
        assertThrows(LinkException::class.java) { tv.open(sealed) }
    }

    @Test
    fun `a message skipped by an attacker breaks the stream`() {
        val (remote, tv) = channelPair()
        remote.seal("first".encodeToByteArray())
        val second = remote.seal("second".encodeToByteArray())
        assertThrows(LinkException::class.java) { tv.open(second) }
    }

    @Test
    fun `a message cannot be reflected back to its sender`() {
        val (remote, _) = channelPair()
        val sealed = remote.seal("pause".encodeToByteArray())
        assertThrows(LinkException::class.java) { remote.open(sealed) }
    }

    @Test
    fun `both sides of j-pake derive the same key from the same code`() {
        val (remote, tv) = exchange("482913", "482913")
        val remoteTag = remote.confirmation()
        val tvTag = tv.confirmation()
        assertTrue(tv.peerKnowsTheCode(remoteTag))
        assertTrue(remote.peerKnowsTheCode(tvTag))
        assertArrayEquals(remote.deviceKey(), tv.deviceKey())
        assertEquals(32, tv.deviceKey().size)
    }

    @Test
    fun `a wrong code fails confirmation and yields a different key`() {
        val (remote, tv) = exchange("482913", "482914")
        val remoteTag = remote.confirmation()
        tv.confirmation()
        assertFalse(tv.peerKnowsTheCode(remoteTag))
        assertFalse(remote.deviceKey().contentEquals(tv.deviceKey()))
    }

    @Test
    fun `a malformed pairing number is refused`() {
        val tv = JpakeExchange(Side.TV, "000000")
        val round1 = JpakeExchange(Side.REMOTE, "000000").round1()
        val failure = assertThrows(LinkException::class.java) { tv.acceptRound1(round1.copy(gx1 = "zz")) }
        assertEquals(LinkFailure.BAD_MESSAGE, failure.failure)
    }

    @Test
    fun `a pairing round with a forged proof is refused`() {
        val tv = JpakeExchange(Side.TV, "000000")
        val round1 = JpakeExchange(Side.REMOTE, "000000").round1()
        val forged = round1.copy(proofX1 = listOf(round1.proofX1[0], "1"))
        assertThrows(LinkException::class.java) { tv.acceptRound1(forged) }
    }

    @Test
    fun `pairing codes are six digits and vary`() {
        val codes = List(50) { newPairingCode() }
        assertTrue(codes.all { it.length == 6 && it.all(Char::isDigit) })
        assertNotEquals(1, codes.toSet().size)
    }

    private fun exchange(remoteCode: String, tvCode: String): Pair<JpakeExchange, JpakeExchange> {
        val remote = JpakeExchange(Side.REMOTE, remoteCode)
        val tv = JpakeExchange(Side.TV, tvCode)
        val tvRound1 = tv.round1()
        val remoteRound1 = remote.round1()
        remote.acceptRound1(tvRound1)
        tv.acceptRound1(remoteRound1)
        val remoteRound2 = remote.round2()
        val tvRound2 = tv.round2()
        tv.acceptRound2(remoteRound2)
        remote.acceptRound2(tvRound2)
        return remote to tv
    }
}
