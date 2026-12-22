package io.github.imrkhn03.cathode.web

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

internal object Secrets {
    private val encoder = Base64.getUrlEncoder().withoutPadding()

    fun random(random: SecureRandom, bytes: Int): String = encoder.encodeToString(ByteArray(bytes).also(random::nextBytes))

    fun hash(secret: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(secret.encodeToByteArray())

    fun encode(bytes: ByteArray): String = encoder.encodeToString(bytes)

    fun decode(text: String): ByteArray? = try {
        Base64.getUrlDecoder().decode(text)
    } catch (_: IllegalArgumentException) {
        null
    }

    fun same(a: String, b: String): Boolean = MessageDigest.isEqual(hash(a), hash(b))
}

/**
 * Failed guesses per key. The first [freeAttempts] cost nothing, then every further failure locks the
 * key out for twice as long as the one before, up to [maxLockMs].
 */
internal class AttemptLimiter(
    private val nowMs: () -> Long,
    private val freeAttempts: Int = 5,
    private val baseLockMs: Long = 30_000,
    private val maxLockMs: Long = 60 * 60_000,
    private val forgetAfterMs: Long = 60 * 60_000,
    private val maxTracked: Int = 4096,
) {
    private class Record(var failures: Int, var lockedUntilMs: Long, var lastMs: Long)

    private val records = LinkedHashMap<String, Record>()

    @Synchronized
    fun retryAfterMs(key: String): Long {
        val record = records[key] ?: return 0
        return (record.lockedUntilMs - nowMs()).coerceAtLeast(0)
    }

    @Synchronized
    fun failed(key: String) {
        val now = nowMs()
        records.values.removeAll { it.lockedUntilMs <= now && now - it.lastMs > forgetAfterMs }
        val record = records.getOrPut(key) { Record(0, 0, now) }
        record.failures++
        record.lastMs = now
        val over = record.failures - freeAttempts
        if (over >= 0) record.lockedUntilMs = now + (baseLockMs shl over.coerceAtMost(MAX_DOUBLINGS)).coerceAtMost(maxLockMs)
        while (records.size > maxTracked) records.remove(records.keys.first())
    }

    @Synchronized
    fun succeeded(key: String) {
        records.remove(key)
    }

    private companion object {
        const val MAX_DOUBLINGS = 20
    }
}
