package io.github.imrkhn03.cathode.web

import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Board : AdminPrompt {
    var code: String? = null
    var expiresAtMs = 0L
    var shown = 0

    override fun show(code: String, expiresAtMs: Long) {
        this.code = code
        this.expiresAtMs = expiresAtMs
        shown++
    }

    override fun dismiss() {
        code = null
    }
}

class AdminAccessTest {
    private val clock = AtomicLong(5_000_000)
    private val board = Board()
    private val admin = AdminAccess(board, clock::get)

    private fun wrongFor(code: String) = if (code == "000000") "000001" else "000000"

    private fun signedIn(): AdminSession {
        admin.showCode()
        return (admin.signIn(board.code!!, "10.0.0.2") as AdminSignIn.Granted).session
    }

    @Test
    fun `the TV shows six digits for two minutes`() {
        val expires = admin.showCode()
        assertTrue(Regex("[0-9]{6}").matches(board.code!!))
        assertEquals(clock.get() + 120_000, expires)
        assertEquals(expires, board.expiresAtMs)
    }

    @Test
    fun `asking again while a code shows does not change it`() {
        admin.showCode()
        val first = board.code
        clock.addAndGet(60_000)
        admin.showCode()
        assertEquals(first, board.code)
        assertEquals(1, board.shown)
    }

    @Test
    fun `the right code signs in once and then is gone from the TV`() {
        admin.showCode()
        val code = board.code!!
        assertTrue(admin.signIn(code, "10.0.0.2") is AdminSignIn.Granted)
        assertNull(board.code)
        assertEquals(AdminSignIn.Refused, admin.signIn(code, "10.0.0.2"))
    }

    @Test
    fun `a code is refused after two minutes`() {
        admin.showCode()
        val code = board.code!!
        clock.addAndGet(120_000)
        assertEquals(AdminSignIn.Refused, admin.signIn(code, "10.0.0.2"))
    }

    @Test
    fun `nothing signs in while no code is showing`() {
        assertEquals(AdminSignIn.Refused, admin.signIn("000000", "10.0.0.2"))
        assertEquals(AdminSignIn.Refused, admin.signIn("", "10.0.0.2"))
    }

    @Test
    fun `five wrong codes burn the code and lock the address out`() {
        admin.showCode()
        val code = board.code!!
        repeat(5) { assertEquals(AdminSignIn.Refused, admin.signIn(wrongFor(code), "10.0.0.9")) }
        assertNull(board.code)
        assertEquals(AdminSignIn.LockedOut(30_000), admin.signIn(code, "10.0.0.9"))
        assertEquals(AdminSignIn.Refused, admin.signIn(code, "10.0.0.2"))
    }

    @Test
    fun `wrong codes spread over many addresses still burn the code`() {
        admin.showCode()
        val code = board.code!!
        repeat(5) { assertEquals(AdminSignIn.Refused, admin.signIn(wrongFor(code), "10.0.1.$it")) }
        assertEquals(AdminSignIn.Refused, admin.signIn(code, "10.0.0.2"))
    }

    @Test
    fun `a session lasts thirty minutes from its last use`() {
        val session = signedIn()
        assertEquals(clock.get() + 30 * 60_000, session.expiresAtMs)
        clock.addAndGet(29 * 60_000)
        assertNotNull(admin.session(session.token))
        clock.addAndGet(29 * 60_000)
        assertNotNull(admin.session(session.token))
        clock.addAndGet(30 * 60_000)
        assertNull(admin.session(session.token))
    }

    @Test
    fun `only the session's own CSRF token matches`() {
        val session = signedIn()
        val other = signedIn()
        assertNotEquals(session.token, other.token)
        assertTrue(admin.csrfMatches(session, session.csrf))
        assertTrue(!admin.csrfMatches(session, other.csrf))
        assertTrue(!admin.csrfMatches(session, null))
        assertTrue(!admin.csrfMatches(session, ""))
    }

    @Test
    fun `an unknown, missing or signed-out token is no session`() {
        val session = signedIn()
        assertNull(admin.session(null))
        assertNull(admin.session("nope"))
        assertNull(admin.session(session.csrf))
        admin.signOut(session.token)
        assertNull(admin.session(session.token))
    }
}
