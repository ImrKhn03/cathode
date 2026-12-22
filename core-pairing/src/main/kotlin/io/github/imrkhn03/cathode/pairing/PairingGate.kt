package io.github.imrkhn03.cathode.pairing

/**
 * Limits code guessing: one pairing at a time, and a lockout once too many attempts in a row end without
 * a correct code. An attempt that is abandoned counts, so opening and dropping connections cannot be used
 * to keep the code on screen for free.
 */
class PairingGate(private val nowMs: () -> Long) {
    private var busy = false
    private var failures = 0
    private var lockedUntilMs = 0L

    @Synchronized
    fun enter(): LinkFailure? {
        if (nowMs() < lockedUntilMs) return LinkFailure.PAIRING_LOCKED
        if (busy) return LinkFailure.PAIRING_BUSY
        busy = true
        return null
    }

    @Synchronized
    fun leave(paired: Boolean) {
        busy = false
        if (paired) {
            failures = 0
            return
        }
        failures++
        if (failures >= MAX_FAILURES) {
            failures = 0
            lockedUntilMs = nowMs() + LOCKOUT_MS
        }
    }

    companion object {
        const val MAX_FAILURES = 5
        const val LOCKOUT_MS = 10 * 60 * 1000L
    }
}
