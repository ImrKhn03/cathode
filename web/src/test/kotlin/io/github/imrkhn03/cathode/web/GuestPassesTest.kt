package io.github.imrkhn03.cathode.web

import io.github.imrkhn03.cathode.stick.core.MemoryStore
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestPassesTest {
    private val clock = AtomicLong(1_000_000)
    private val store = MemoryStore()
    private val passes = GuestPasses(store, clock::get, maxGuests = 3)

    private fun issue(label: String = "Asha") = checkNotNull(passes.issue(label))

    @Test
    fun `a token is 128 random bits in base64url`() {
        val tokens = List(50) { GuestPasses(MemoryStore(), clock::get).issue("x")!!.token }
        tokens.forEach { assertTrue(it, Regex("[A-Za-z0-9_-]{22}").matches(it)) }
        assertEquals(50, tokens.toSet().size)
    }

    @Test
    fun `a pass lasts twelve hours unless told otherwise`() {
        assertEquals(clock.get() + 12 * 60 * 60_000L, issue().pass.expiresAtMs)
        assertEquals(clock.get() + 3_600_000L, passes.issue("short", ttlMs = 3_600_000L)!!.pass.expiresAtMs)
    }

    @Test
    fun `the issued token verifies and names its pass`() {
        val issued = issue()
        assertEquals(PassCheck.Valid(issued.pass), passes.verify(issued.token, "10.0.0.2"))
        assertEquals("Asha", issued.pass.label)
    }

    @Test
    fun `a wrong, truncated or padded token does not verify`() {
        val token = issue().token
        val flipped = token.dropLast(1) + if (token.last() == 'A') 'B' else 'A'
        listOf(flipped, token.dropLast(1), token + "A", "", "x".repeat(5000)).forEachIndexed { index, bad ->
            assertEquals(PassCheck.Invalid, passes.verify(bad, "10.0.0.$index"))
        }
    }

    @Test
    fun `a token cannot be replayed after its pass expires`() {
        val issued = issue()
        clock.addAndGet(GuestPasses.DEFAULT_TTL_MS - 1)
        assertTrue(passes.verify(issued.token, "10.0.0.2") is PassCheck.Valid)
        clock.addAndGet(1)
        assertEquals(PassCheck.Invalid, passes.verify(issued.token, "10.0.0.2"))
        assertFalse(passes.isActive(issued.pass.id))
    }

    @Test
    fun `revoking one pass leaves the others working`() {
        val first = issue("one")
        val second = issue("two")
        assertTrue(passes.revoke(first.pass.id))
        assertFalse(passes.revoke(first.pass.id))
        assertEquals(PassCheck.Invalid, passes.verify(first.token, "10.0.0.2"))
        assertTrue(passes.verify(second.token, "10.0.0.3") is PassCheck.Valid)
    }

    @Test
    fun `revoking all leaves no pass working`() {
        val issued = listOf(issue("one"), issue("two"))
        passes.revokeAll()
        assertEquals(emptyList<GuestPass>(), passes.active())
        issued.forEachIndexed { index, it -> assertEquals(PassCheck.Invalid, passes.verify(it.token, "10.0.1.$index")) }
    }

    @Test
    fun `neither the list nor the store holds a token`() {
        val issued = issue()
        assertEquals(listOf(issued.pass), passes.active())
        assertFalse(passes.active().toString().contains(issued.token))
        assertFalse(store.read()!!.decodeToString().contains(issued.token))
    }

    @Test
    fun `passes survive a restart through the store`() {
        val issued = issue()
        val reopened = GuestPasses(store, clock::get)
        assertEquals(listOf(issued.pass), reopened.active())
        assertEquals(PassCheck.Valid(issued.pass), reopened.verify(issued.token, "10.0.0.2"))
    }

    @Test
    fun `no more passes than the guest limit, and an expired one frees its place`() {
        passes.issue("short", ttlMs = 60_000)
        issue("two")
        issue("three")
        assertNull(passes.issue("four"))
        clock.addAndGet(60_000)
        assertNotNull(passes.issue("four"))
        assertEquals(listOf("two", "three", "four"), passes.active().map { it.label })
    }

    @Test
    fun `five bad tokens lock an address out and every further one doubles the wait`() {
        val issued = issue()
        repeat(4) { assertEquals(PassCheck.Invalid, passes.verify("nope", "10.0.0.9")) }
        assertTrue(passes.verify(issued.token, "10.0.0.8") is PassCheck.Valid)
        assertEquals(PassCheck.Invalid, passes.verify("nope", "10.0.0.9"))
        assertEquals(PassCheck.LockedOut(30_000), passes.verify(issued.token, "10.0.0.9"))
        assertTrue(passes.verify(issued.token, "10.0.0.8") is PassCheck.Valid)

        clock.addAndGet(30_000)
        assertEquals(PassCheck.Invalid, passes.verify("nope", "10.0.0.9"))
        assertEquals(PassCheck.LockedOut(60_000), passes.verify(issued.token, "10.0.0.9"))

        clock.addAndGet(60_000)
        assertTrue(passes.verify(issued.token, "10.0.0.9") is PassCheck.Valid)
    }

    @Test
    fun `the guest link carries the token in the fragment only`() {
        assertEquals("http://192.168.1.20:47127/#t=abc", GuestPasses.guestUrl("192.168.1.20", 47127, "abc"))
        assertEquals("http://[fe80::1]:8080/#t=abc", GuestPasses.guestUrl("fe80::1", 8080, "abc"))
        assertNotEquals(issue("a").pass.id, issue("b").pass.id)
    }
}
