package io.github.imrkhn03.cathode.social

import kotlinx.serialization.Serializable

@Serializable
data class PlaylistEntry(
    val name: String,
    val url: String,
    val tvgId: String? = null,
    val tvgName: String? = null,
    val logo: String? = null,
    val group: String? = null,
    val chno: Int? = null,
)

/** [skipped] counts entries that could not be used: no stream address, an address the TV cannot play, or a repeat. */
data class ParsedPlaylist(val entries: List<PlaylistEntry>, val skipped: Int)

/**
 * Reads an M3U or M3U8 channel list. Real playlists are untidy, so anything that is not an entry is
 * passed over instead of failing the whole import.
 */
fun parsePlaylist(text: String): ParsedPlaylist {
    val entries = mutableListOf<PlaylistEntry>()
    var unusable = 0
    var pending: ExtInf? = null
    for (raw in text.removePrefix("\uFEFF").lineSequence()) {
        val line = raw.trim()
        when {
            line.isEmpty() -> Unit
            line.startsWith(EXTINF, ignoreCase = true) -> {
                if (pending != null) unusable++
                pending = parseExtInf(line.substring(EXTINF.length))
            }
            line.startsWith('#') -> Unit
            else -> {
                if (STREAM_URL.matches(line) && line.length <= MAX_URL_LENGTH) entries += entry(pending ?: ExtInf(), line) else unusable++
                pending = null
            }
        }
    }
    if (pending != null) unusable++
    val distinct = entries.distinctBy { it.url }
    return ParsedPlaylist(distinct, unusable + entries.size - distinct.size)
}

private data class ExtInf(val attributes: Map<String, String> = emptyMap(), val name: String = "")

private fun parseExtInf(rest: String): ExtInf {
    val comma = nameSeparator(rest)
    val head = if (comma < 0) rest else rest.substring(0, comma)
    val attributes = ATTRIBUTE.findAll(head).associate { match ->
        match.groupValues[1].lowercase() to match.groupValues[2].ifEmpty { match.groupValues[3] }.trim()
    }
    return ExtInf(attributes, if (comma < 0) "" else rest.substring(comma + 1).trim())
}

/** The name follows the first comma outside quotes. A quote left open falls back to the last comma. */
private fun nameSeparator(text: String): Int {
    var quoted = false
    text.forEachIndexed { index, char ->
        when {
            char == '"' -> quoted = !quoted
            char == ',' && !quoted -> return index
        }
    }
    return if (quoted) text.lastIndexOf(',') else -1
}

private fun entry(info: ExtInf, url: String): PlaylistEntry {
    fun attribute(name: String): String? = info.attributes[name]?.ifEmpty { null }
    return PlaylistEntry(
        name = info.name.ifEmpty { null } ?: attribute("tvg-name") ?: attribute("tvg-id") ?: nameFromUrl(url),
        url = url,
        tvgId = attribute("tvg-id"),
        tvgName = attribute("tvg-name"),
        logo = attribute("tvg-logo"),
        group = attribute("group-title"),
        chno = attribute("tvg-chno")?.toIntOrNull()?.takeIf { it in CHANNEL_NUMBERS },
    )
}

private fun nameFromUrl(url: String): String =
    url.substringBefore('?').trimEnd('/').substringAfterLast('/').substringBeforeLast('.').ifEmpty { url }

internal val CHANNEL_NUMBERS = 1..9999

private const val EXTINF = "#EXTINF:"
private const val MAX_URL_LENGTH = 4096
private val ATTRIBUTE = Regex("""([\w-]+)=(?:"([^"]*)"|([^\s,"]+))""")
private val STREAM_URL = Regex("""(?i)(https?|rtmps?|rtsp|rtp|udp|mms|srt)://\S+""")
