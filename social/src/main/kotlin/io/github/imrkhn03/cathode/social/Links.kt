package io.github.imrkhn03.cathode.social

import java.net.URI
import java.net.URISyntaxException

/**
 * A checked http or https link. [key] is equal for two links to the same video, so the short and long
 * forms of a YouTube address count as one.
 */
class WebLink private constructor(val url: String, val key: String, val youTube: Boolean) {
    override fun equals(other: Any?): Boolean = other is WebLink && other.url == url

    override fun hashCode(): Int = url.hashCode()

    override fun toString(): String = url

    companion object {
        fun parse(text: String): WebLink? {
            val trimmed = text.trim()
            if (trimmed.length > MAX_LENGTH || trimmed.any { it.isWhitespace() || it.isISOControl() }) return null
            val uri = try {
                URI(trimmed)
            } catch (_: URISyntaxException) {
                return null
            }
            val scheme = uri.scheme?.lowercase()
            val host = uri.host?.lowercase()
            if ((scheme != "http" && scheme != "https") || host.isNullOrEmpty()) return null
            val key = youTubeVideoId(host, uri)?.let { "youtube:$it" } ?: plainKey(host, uri)
            return WebLink(trimmed, key, host in YOUTUBE_HOSTS)
        }

        private fun plainKey(host: String, uri: URI): String = buildString {
            append(host)
            if (uri.port >= 0) append(':').append(uri.port)
            append(uri.rawPath.orEmpty().trimEnd('/'))
            uri.rawQuery?.let { append('?').append(it) }
        }

        private fun youTubeVideoId(host: String, uri: URI): String? {
            if (host !in YOUTUBE_HOSTS) return null
            val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
            val id = when {
                host == "youtu.be" -> segments.firstOrNull()
                segments.firstOrNull() == "watch" ->
                    uri.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("v=") }?.removePrefix("v=")
                segments.size >= 2 && segments[0] in VIDEO_PATHS -> segments[1]
                else -> null
            }
            return id?.takeIf { VIDEO_ID.matches(it) }
        }

        private const val MAX_LENGTH = 2048
        private val YOUTUBE_HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be")
        private val VIDEO_PATHS = setOf("live", "shorts", "embed")
        private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")
    }
}
