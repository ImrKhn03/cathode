package io.github.imrkhn03.cathode.web

import java.security.SecureRandom

/** The TV's own screen. Whoever can read it is in the room, which is what makes them the owner. */
interface AdminPrompt {
    fun show(code: String, expiresAtMs: Long)

    fun dismiss()
}

class AdminSession(val token: String, val csrf: String, val expiresAtMs: Long)

sealed interface AdminSignIn {
    class Granted(val session: AdminSession) : AdminSignIn

    data object Refused : AdminSignIn

    data class LockedOut(val retryAfterMs: Long) : AdminSignIn
}

class AdminAccess(
    private val prompt: AdminPrompt,
    private val nowMs: () -> Long,
    private val random: SecureRandom = SecureRandom(),
    private val codeTtlMs: Long = CODE_TTL_MS,
    private val sessionTtlMs: Long = SESSION_TTL_MS,
) {
    private class Code(val digits: String, val expiresAtMs: Long, var wrong: Int = 0)

    private class Session(val csrf: String, var expiresAtMs: Long)

    private val limiter = AttemptLimiter(nowMs)
    private val sessions = HashMap<String, Session>()
    private var code: Code? = null

    /** Puts a code on the TV and returns when it expires. A code already showing stays, so nobody can rotate it mid-typing. */
    @Synchronized
    fun showCode(): Long {
        liveCode()?.let { return it.expiresAtMs }
        val fresh = Code(random.nextInt(CODE_SPACE).toString().padStart(CODE_DIGITS, '0'), nowMs() + codeTtlMs)
        code = fresh
        prompt.show(fresh.digits, fresh.expiresAtMs)
        return fresh.expiresAtMs
    }

    @Synchronized
    fun signIn(offered: String, address: String): AdminSignIn {
        val wait = limiter.retryAfterMs(address)
        if (wait > 0) return AdminSignIn.LockedOut(wait)
        val live = liveCode()
        if (live == null || !Secrets.same(live.digits, offered)) {
            limiter.failed(address)
            if (live != null && ++live.wrong >= MAX_WRONG_PER_CODE) burn()
            return AdminSignIn.Refused
        }
        burn()
        limiter.succeeded(address)
        val now = nowMs()
        sessions.values.removeAll { it.expiresAtMs <= now }
        while (sessions.size >= MAX_SESSIONS) sessions.remove(sessions.minBy { it.value.expiresAtMs }.key)
        val token = Secrets.random(random, SESSION_BYTES)
        val session = Session(Secrets.random(random, SESSION_BYTES), now + sessionTtlMs)
        sessions[key(token)] = session
        return AdminSignIn.Granted(AdminSession(token, session.csrf, session.expiresAtMs))
    }

    /** Every use pushes the expiry out again, so a session ends after [sessionTtlMs] of silence. */
    @Synchronized
    fun session(token: String?): AdminSession? {
        if (token == null || token.length > MAX_TOKEN_CHARS) return null
        val now = nowMs()
        val session = sessions[key(token)] ?: return null
        if (session.expiresAtMs <= now) {
            sessions.remove(key(token))
            return null
        }
        session.expiresAtMs = now + sessionTtlMs
        return AdminSession(token, session.csrf, session.expiresAtMs)
    }

    fun csrfMatches(session: AdminSession, offered: String?): Boolean =
        offered != null && offered.length <= MAX_TOKEN_CHARS && Secrets.same(session.csrf, offered)

    @Synchronized
    fun signOut(token: String) {
        if (token.length <= MAX_TOKEN_CHARS) sessions.remove(key(token))
    }

    @Synchronized
    fun signOutAll() {
        sessions.clear()
    }

    private fun liveCode(): Code? = code?.takeIf { it.expiresAtMs > nowMs() }

    private fun burn() {
        code = null
        prompt.dismiss()
    }

    private fun key(token: String): String = Secrets.encode(Secrets.hash(token))

    companion object {
        const val CODE_TTL_MS = 2 * 60_000L
        const val SESSION_TTL_MS = 30 * 60_000L
        const val CODE_DIGITS = 6
        private const val CODE_SPACE = 1_000_000
        private const val MAX_WRONG_PER_CODE = 5
        private const val MAX_SESSIONS = 4
        private const val SESSION_BYTES = 32
        private const val MAX_TOKEN_CHARS = 64
    }
}
