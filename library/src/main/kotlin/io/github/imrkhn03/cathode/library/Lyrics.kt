package io.github.imrkhn03.cathode.library

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.IOException

@Serializable
data class LyricLine(val atMs: Long, val text: String)

/** The timed lines of an LRC file in time order. A line with several time tags is sung at each of them. */
fun parseLrc(text: String): List<LyricLine> {
    var offsetMs = 0L
    val lines = mutableListOf<LyricLine>()
    for (raw in text.lineSequence()) {
        val line = raw.trim()
        OFFSET.matchEntire(line)?.let { offsetMs = it.groupValues[1].toLong() }
        var rest = line
        val times = mutableListOf<Long>()
        while (true) {
            val tag = TIME.find(rest) ?: break
            if (tag.range.first != 0) break
            val (min, sec, frac) = tag.destructured
            val fraction = frac.padEnd(3, '0').take(3).toLongOrNull() ?: 0
            times += min.toLong() * 60_000 + sec.toLong() * 1_000 + fraction
            rest = rest.substring(tag.range.last + 1)
        }
        for (at in times) lines += LyricLine((at - offsetMs).coerceAtLeast(0), rest.trim())
    }
    return lines.sortedBy { it.atMs }
}

/** The index of the line sung at [positionMs], or -1 before the first. */
fun lineAt(lines: List<LyricLine>, positionMs: Long): Int {
    var low = 0
    var high = lines.size - 1
    var found = -1
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (lines[mid].atMs <= positionMs) {
            found = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return found
}

/** Timed lyrics from LRCLIB, a free public lyrics database that needs no key. */
class LrcLib(private val client: HttpClient, private val baseUrl: String = "https://lrclib.net") {
    suspend fun synced(track: String, artist: String, durationSec: Int?): List<LyricLine>? = try {
        exact(track, artist, durationSec) ?: searched(track, artist)
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    }

    private suspend fun exact(track: String, artist: String, durationSec: Int?): List<LyricLine>? {
        val (status, body) = fetch("/api/get") {
            parameter("track_name", track)
            parameter("artist_name", artist)
            durationSec?.let { parameter("duration", it) }
        }
        if (status != HttpStatusCode.OK) return null
        return json.decodeFromString(Record.serializer(), body).timed()
    }

    private suspend fun searched(track: String, artist: String): List<LyricLine>? {
        val (status, body) = fetch("/api/search") {
            parameter("track_name", track)
            parameter("artist_name", artist)
        }
        if (status != HttpStatusCode.OK) return null
        return json.decodeFromString(ListSerializer(Record.serializer()), body).firstNotNullOfOrNull { it.timed() }
    }

    private suspend fun fetch(path: String, query: io.ktor.client.request.HttpRequestBuilder.() -> Unit): Pair<HttpStatusCode, String> {
        val response = client.get(baseUrl + path) {
            expectSuccess = false
            header(HttpHeaders.UserAgent, USER_AGENT)
            query()
        }
        return response.status to response.bodyAsText()
    }

    @Serializable
    private data class Record(@SerialName("syncedLyrics") val synced: String? = null) {
        fun timed(): List<LyricLine>? = synced?.let(::parseLrc)?.takeIf { it.isNotEmpty() }
    }

    private companion object {
        const val USER_AGENT = "Cathode (https://github.com/ImrKhn03/cathode)"
        val json = Json { ignoreUnknownKeys = true }
    }
}

private val TIME = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?\]""")
private val OFFSET = Regex("""\[offset:\s*([+-]?\d+)\]""")
