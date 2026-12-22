package io.github.imrkhn03.cathode.web

/** A `Host` header this server answers to: an IP literal or a `.local` name, never a public DNS name. */
internal data class Authority(val host: String, val port: Int) {
    override fun toString(): String = "$host:$port"

    companion object {
        private val SHAPE = Regex("""(\[[0-9a-f:.]{2,45}]|[a-z0-9.-]{1,253})(?::(\d{1,5}))?""")
        private val IPV4 = Regex("""(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(\.(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}""")
        private val LOCAL_NAME = Regex("""([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+local""")

        fun parse(header: String?, defaultPort: Int = 80): Authority? {
            val match = SHAPE.matchEntire(header?.lowercase() ?: return null) ?: return null
            val host = match.groupValues[1]
            val port = match.groupValues[2].ifEmpty { defaultPort.toString() }.toInt()
            if (port !in 1..65535) return null
            val local = host.startsWith("[") || IPV4.matches(host) || LOCAL_NAME.matches(host)
            return if (local) Authority(host, port) else null
        }

        /** True only when [origin] is a plain `scheme://host[:port]` naming exactly [host]. */
        fun sameOrigin(origin: String?, host: Authority): Boolean {
            val (scheme, rest) = origin?.split("://", limit = 2)?.takeIf { it.size == 2 } ?: return false
            val defaultPort = when (scheme.lowercase()) {
                "http" -> 80
                "https" -> 443
                else -> return false
            }
            return parse(rest, defaultPort) == host
        }
    }
}

internal object SecurityHeaders {
    fun forHost(host: Authority?): List<Pair<String, String>> {
        val sockets = if (host == null) "" else " ws://$host"
        return listOf(
            "Content-Security-Policy" to
                "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; " +
                "connect-src 'self'$sockets; base-uri 'none'; form-action 'self'; frame-ancestors 'none'",
            "X-Content-Type-Options" to "nosniff",
            "Referrer-Policy" to "no-referrer",
            "X-Frame-Options" to "DENY",
            "Cross-Origin-Opener-Policy" to "same-origin",
            "Cross-Origin-Resource-Policy" to "same-origin",
            "Cache-Control" to "no-store",
        )
    }
}

/** Spends one token per command and refills at a steady rate, so a burst is fine and a flood is not. */
internal class TokenBucket(private val burst: Int, private val perSecond: Int, private val nowMs: () -> Long) {
    private var tokens = burst.toDouble()
    private var lastMs = nowMs()

    fun take(): Boolean {
        val now = nowMs()
        tokens = (tokens + (now - lastMs).coerceAtLeast(0) * perSecond / 1000.0).coerceAtMost(burst.toDouble())
        lastMs = now
        if (tokens < 1) return false
        tokens -= 1
        return true
    }
}
