package io.github.imrkhn03.cathode.web

import io.github.imrkhn03.cathode.pairing.BlobStore
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
data class GuestPass(val id: String, val label: String, val issuedAtMs: Long, val expiresAtMs: Long)

/** The only place a pass's token exists outside the guest's browser. It is not kept after [GuestPasses.issue] returns. */
class IssuedPass(val pass: GuestPass, val token: String)

sealed interface PassCheck {
    data class Valid(val pass: GuestPass) : PassCheck

    data object Invalid : PassCheck

    data class LockedOut(val retryAfterMs: Long) : PassCheck
}

class GuestPasses(
    private val store: BlobStore,
    private val nowMs: () -> Long,
    private val maxGuests: Int = 8,
    private val defaultTtlMs: Long = DEFAULT_TTL_MS,
    private val random: SecureRandom = SecureRandom(),
) {
    private val limiter = AttemptLimiter(nowMs)
    private var passes: List<StoredPass> = load()

    /** Null when [maxGuests] passes are already active. */
    @Synchronized
    fun issue(label: String, ttlMs: Long = defaultTtlMs): IssuedPass? {
        prune()
        if (passes.size >= maxGuests) return null
        val now = nowMs()
        val token = Secrets.random(random, TOKEN_BYTES)
        val pass = GuestPass(
            id = Secrets.random(random, ID_BYTES),
            label = label.filterNot { it.isISOControl() }.trim().take(MAX_LABEL).ifEmpty { "Guest" },
            issuedAtMs = now,
            expiresAtMs = now + ttlMs.coerceIn(MIN_TTL_MS, MAX_TTL_MS),
        )
        save(passes + StoredPass(pass, Secrets.encode(Secrets.hash(token))))
        return IssuedPass(pass, token)
    }

    /** [address] is whoever is asking, so one device guessing cannot lock the others out. */
    @Synchronized
    fun verify(token: String, address: String): PassCheck {
        val wait = limiter.retryAfterMs(address)
        if (wait > 0) return PassCheck.LockedOut(wait)
        val offered = Secrets.hash(token.take(MAX_TOKEN_CHARS))
        val now = nowMs()
        var found: GuestPass? = null
        for (stored in passes) {
            val matches = MessageDigest.isEqual(Secrets.decode(stored.hash), offered)
            if (matches && stored.pass.expiresAtMs > now) found = stored.pass
        }
        val wellFormed = token.length == TOKEN_CHARS
        return if (found != null && wellFormed) {
            limiter.succeeded(address)
            PassCheck.Valid(found)
        } else {
            limiter.failed(address)
            PassCheck.Invalid
        }
    }

    @Synchronized
    fun isActive(id: String): Boolean = passes.any { it.pass.id == id && it.pass.expiresAtMs > nowMs() }

    @Synchronized
    fun active(): List<GuestPass> {
        prune()
        return passes.map { it.pass }
    }

    @Synchronized
    fun revoke(id: String): Boolean {
        val kept = passes.filterNot { it.pass.id == id }
        if (kept.size == passes.size) return false
        save(kept)
        return true
    }

    @Synchronized
    fun revokeAll() {
        if (passes.isNotEmpty()) save(emptyList())
    }

    @Synchronized
    fun prune() {
        val now = nowMs()
        val kept = passes.filter { it.pass.expiresAtMs > now }
        if (kept.size != passes.size) save(kept)
    }

    private fun save(next: List<StoredPass>) {
        store.write(json.encodeToString(serializer, next).encodeToByteArray())
        passes = next
    }

    private fun load(): List<StoredPass> {
        val bytes = store.read() ?: return emptyList()
        return try {
            json.decodeFromString(serializer, bytes.decodeToString()).filter { Secrets.decode(it.hash)?.size == HASH_BYTES }
        } catch (_: SerializationException) {
            emptyList()
        }
    }

    @Serializable
    private data class StoredPass(val pass: GuestPass, val hash: String)

    companion object {
        const val DEFAULT_TTL_MS = 12 * 60 * 60_000L
        const val MIN_TTL_MS = 60_000L
        const val MAX_TTL_MS = 7 * 24 * 60 * 60_000L
        const val TOKEN_CHARS = 22
        private const val TOKEN_BYTES = 16
        private const val ID_BYTES = 9
        private const val HASH_BYTES = 32
        private const val MAX_TOKEN_CHARS = 64
        private const val MAX_LABEL = 40
        private val json = Json { ignoreUnknownKeys = true }
        private val serializer = ListSerializer(StoredPass.serializer())

        /** The token rides in the fragment, which a browser never sends to any server. */
        fun guestUrl(host: String, port: Int, token: String): String {
            val literal = if (':' in host && !host.startsWith("[")) "[$host]" else host
            return "http://$literal:$port/#t=$token"
        }
    }
}
