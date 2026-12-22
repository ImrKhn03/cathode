package io.github.imrkhn03.cathode.remote.client

import java.net.URI
import java.net.URISyntaxException

private val WEB_LINK = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)
private const val TRAILING = ".,;:!?)]}'"
private val BARE_HOST = Regex("""[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?(\.[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?)+(:\d{1,5})?([/?#]\S*)?""")
private const val MAX_LINK_LENGTH = 2048

/** The address itself when [link] is a web link the TV can open, or null. */
fun webLink(link: String): String? {
    val trimmed = link.trim()
    if (trimmed.isEmpty() || trimmed.length > MAX_LINK_LENGTH) return null
    val uri = try {
        URI(trimmed)
    } catch (_: URISyntaxException) {
        return null
    }
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return null
    if (uri.host.isNullOrEmpty()) return null
    return trimmed
}

/** The first web link in text another app shared, without the punctuation a sentence leaves after it. */
fun extractLink(shared: String?): String? {
    if (shared == null) return null
    return WEB_LINK.findAll(shared).firstNotNullOfOrNull { webLink(it.value.trimEnd { end -> end in TRAILING }) }
}

/** A link as someone types or pastes it: a bare address such as youtu.be/abc is taken to be https. */
fun typedLink(typed: String): String? {
    val trimmed = typed.trim()
    extractLink(trimmed)?.let { return it }
    return if (BARE_HOST.matches(trimmed)) webLink("https://$trimmed") else null
}
