package io.github.imrkhn03.cathode.stick.core

import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder

const val YOUTUBE_PACKAGE = "com.google.android.youtube"
const val YOUTUBE_TV_URL = "https://www.youtube.com/tv"

/** put.io's Play Store id. Cathode plays put.io itself, so the id stands for its own put.io screen. */
const val PUTIO_PACKAGE = "io.put.putio"

/**
 * The address of a YouTube link on YouTube's TV page, so a shared video opens where the remote can drive it.
 * Null for anything that is not a YouTube video, a playlist, a short or a search.
 */
fun youTubeTvUrl(link: String): String? {
    val uri = try {
        URI(link.trim())
    } catch (_: URISyntaxException) {
        return null
    }
    val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.")?.removePrefix("music.") ?: return null
    if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
    val query = uri.rawQuery.orEmpty().split('&').mapNotNull { pair ->
        pair.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] }
    }.toMap()
    val path = uri.path.orEmpty().trimEnd('/')
    val video = when (host) {
        "youtu.be" -> path.removePrefix("/").takeIf { it.isNotEmpty() && '/' !in it }
        "youtube.com" -> when {
            path == "/watch" -> query["v"]
            path.startsWith("/shorts/") || path.startsWith("/live/") || path.startsWith("/embed/") -> path.substringAfterLast('/')
            else -> null
        }
        else -> return null
    }
    val list = query["list"]?.takeIf(VIDEO_ID::matches)
    val search = query["search_query"]?.takeIf { it.isNotEmpty() && host == "youtube.com" && path == "/results" }
    return when {
        search != null -> "$YOUTUBE_TV_URL#/search?q=" + search.replace("+", "%20")
        video != null && VIDEO_ID.matches(video) -> "$YOUTUBE_TV_URL#/watch?v=$video" + (list?.let { "&list=$it" } ?: "")
        host == "youtube.com" && path == "/playlist" && list != null -> "$YOUTUBE_TV_URL#/watch?list=$list"
        else -> null
    }
}

/**
 * The link to take from the phone's YouTube app when something else, such as the phone's assistant, starts
 * it with one. Null leaves the start alone: another app, no link, or a link the TV page cannot show.
 */
fun youTubeLinkToCatch(packageName: String, link: String?): String? =
    link?.takeIf { packageName == YOUTUBE_PACKAGE && youTubeTvUrl(it) != null }

/** YouTube's own link for searching it, which [youTubeTvUrl] turns into the TV page's search. */
fun youTubeSearchLink(query: String): String = "https://www.youtube.com/results?search_query=" + URLEncoder.encode(query, "UTF-8")

/** Whether an address on YouTube's TV page is its search screen, where typing belongs. */
fun youTubeTvSearching(url: String): Boolean = url.startsWith("$YOUTUBE_TV_URL#/search")

fun youTubeThumbnailUrl(videoId: String): String? =
    videoId.takeIf(VIDEO_ID::matches)?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }

/** The video an address on YouTube's TV page is playing, if it is one. */
fun youTubeTvVideoId(url: String): String? {
    if (!url.startsWith("$YOUTUBE_TV_URL#")) return null
    return url.substringAfter("#").substringAfter("?", "").split('&')
        .firstOrNull { it.startsWith("v=") }?.removePrefix("v=")?.takeIf(VIDEO_ID::matches)
}

/** A title's place, remembered so it can be picked up again. */
data class ResumeEntry(val key: String, val positionMs: Long, val atMs: Long)

/**
 * Where everything left part way through stands, newest first. A title that had barely started or was all
 * but over is forgotten, and the list never grows past [max].
 */
fun resumeBookAfter(
    book: List<ResumeEntry>,
    key: String,
    positionMs: Long,
    durationMs: Long?,
    nowMs: Long,
    max: Int = MAX_RESUME_ENTRIES,
): List<ResumeEntry> {
    val others = book.filter { it.key != key }
    val point = resumePoint(positionMs, durationMs) ?: return others
    return (listOf(ResumeEntry(key, point, nowMs)) + others).take(max)
}

fun encodeResumeBook(book: List<ResumeEntry>): String =
    book.joinToString("\n") { "${it.positionMs}\t${it.atMs}\t${it.key}" }

/** Lines that do not parse are skipped, so one damaged line costs one title and not the whole list. */
fun decodeResumeBook(text: String): List<ResumeEntry> = text.lineSequence().mapNotNull { line ->
    val parts = line.split('\t', limit = 3)
    val position = parts.getOrNull(0)?.toLongOrNull()
    val at = parts.getOrNull(1)?.toLongOrNull()
    val key = parts.getOrNull(2)
    if (position == null || at == null || key.isNullOrEmpty() || position < 0) null else ResumeEntry(key, position, at)
}.toList()

const val MAX_RESUME_ENTRIES = 200

private val VIDEO_ID = Regex("[A-Za-z0-9_-]{6,64}")
