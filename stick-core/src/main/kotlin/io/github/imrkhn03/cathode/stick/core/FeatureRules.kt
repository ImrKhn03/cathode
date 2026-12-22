package io.github.imrkhn03.cathode.stick.core

import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest
import kotlin.math.sqrt
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

enum class KeyKind { SECRET, HTTPS_URL, SERVER_URL, NAME }

/** The secrets and endpoints the owner types in. [wire] is the name remotes and the web admin use. */
enum class KeyName(val wire: String, val kind: KeyKind) {
    ANTHROPIC_KEY("anthropic.key", KeyKind.SECRET),
    ANTHROPIC_MODEL("anthropic.model", KeyKind.NAME),
    OPENAI_BASE_URL("openai.baseUrl", KeyKind.SERVER_URL),
    OPENAI_KEY("openai.key", KeyKind.SECRET),
    OPENAI_LLM_MODEL("openai.llmModel", KeyKind.NAME),
    OPENAI_STT_MODEL("openai.sttModel", KeyKind.NAME),
    OPENAI_TTS_MODEL("openai.ttsModel", KeyKind.NAME),
    OPENAI_TTS_VOICE("openai.ttsVoice", KeyKind.NAME),
    TMDB_KEY("tmdb.key", KeyKind.SECRET),
    SCORE_FEED_URL("scores.feedUrl", KeyKind.HTTPS_URL),
    PUTIO_TOKEN("putio.token", KeyKind.SECRET),
    PUTIO_APP_ID("putio.appId", KeyKind.NAME),
    ;

    companion object {
        fun ofWire(wire: String): KeyName? = entries.firstOrNull { it.wire == wire }
    }
}

/** Null when [value] can be kept under [name], otherwise one sentence saying why not. */
fun keyProblem(name: KeyName, value: String): String? {
    val text = value.trim()
    return when {
        text.isEmpty() -> "${name.wire} is empty"
        text.length > MAX_KEY_LENGTH -> "${name.wire} is too long"
        text.any { it.isISOControl() || it.isWhitespace() } -> "${name.wire} cannot contain spaces or line breaks"
        name.kind == KeyKind.HTTPS_URL -> "${name.wire} must be an https address".takeUnless { hostOf(text, "https") != null }
        name.kind == KeyKind.SERVER_URL -> serverUrlProblem(name, text)
        else -> null
    }
}

/** A model server on the home network may speak plain http. Anything further away must be https. */
private fun serverUrlProblem(name: KeyName, text: String): String? {
    if (hostOf(text, "https") != null) return null
    val local = hostOf(text, "http") ?: return "${name.wire} must be an http or https address"
    return "${name.wire} may only use plain http on the home network".takeUnless { isPrivateHost(local) }
}

private fun hostOf(url: String, scheme: String): String? {
    val uri = try {
        URI(url)
    } catch (_: URISyntaxException) {
        return null
    }
    if (!uri.scheme.equals(scheme, ignoreCase = true) || uri.userInfo != null) return null
    return uri.host?.takeIf { it.isNotEmpty() }
}

fun isPrivateHost(host: String): Boolean {
    val name = host.lowercase().removePrefix("[").removeSuffix("]")
    if (name == "localhost" || name.endsWith(".local") || name == "::1") return true
    val parts = name.split('.').map { it.toIntOrNull() ?: return false }
    if (parts.size != 4 || parts.any { it !in 0..255 }) return false
    return parts[0] == 10 || parts[0] == 127 || (parts[0] == 192 && parts[1] == 168) ||
        (parts[0] == 172 && parts[1] in 16..31) || (parts[0] == 169 && parts[1] == 254)
}

/** The address a guest's phone can reach: the first private IPv4 one, since a QR code has to work on the home Wi-Fi. */
fun lanAddress(candidates: List<String>): String? =
    candidates.firstOrNull { isPrivateHost(it) && !it.startsWith("127.") && !it.startsWith("169.254.") && it != "localhost" }

/** Null when an APK may be fetched from [url] and installed. Only listings marked verified over https qualify. */
fun apkRouteProblem(url: String, verified: Boolean): String? = when {
    !verified -> "This listing is not verified, so the TV will not install it by itself"
    hostOf(url, "https") == null -> "The TV only downloads apps over https"
    else -> null
}

/** An APK is a ZIP archive, so it starts with the local file header's signature. */
fun looksLikeApk(head: ByteArray): Boolean =
    head.size >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2].toInt() == 3 && head[3].toInt() == 4

fun sha256Hex(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

fun sameHash(expectedHex: String, actualHex: String): Boolean =
    MessageDigest.isEqual(expectedHex.trim().lowercase().encodeToByteArray(), actualHex.trim().lowercase().encodeToByteArray())

/** Null when the downloaded update may be installed over the running app. */
fun updateApkProblem(
    expectedSha256: String?,
    actualSha256: String,
    installedPackage: String,
    apkPackage: String?,
    installedSigners: Set<String>,
    apkSigners: Set<String>,
): String? = when {
    expectedSha256 == null -> "The release has no SHA-256 to check the download against"
    !sameHash(expectedSha256, actualSha256) -> "The download does not match the release's SHA-256"
    apkPackage != installedPackage -> "The download is not this app"
    installedSigners.isEmpty() || apkSigners != installedSigners -> "The download is not signed by the same key as this app"
    else -> null
}

fun volumeStepFor(percent: Int, max: Int): Int = (percent.coerceIn(0, 100) * max + 50) / 100

enum class StrokeDirection { UP, DOWN, LEFT, RIGHT }

data class ScreenStroke(val x1: Float, val y1: Float, val x2: Float, val y2: Float)

/** A finger dragged across the middle of the picture in [direction], covering [travel] of that side. */
fun swipeAcross(direction: StrokeDirection, width: Int, height: Int, travel: Float = 0.5f): ScreenStroke {
    val cx = width / 2f
    val cy = height / 2f
    val dx = width * travel / 2
    val dy = height * travel / 2
    return when (direction) {
        StrokeDirection.UP -> ScreenStroke(cx, cy + dy, cx, cy - dy)
        StrokeDirection.DOWN -> ScreenStroke(cx, cy - dy, cx, cy + dy)
        StrokeDirection.LEFT -> ScreenStroke(cx + dx, cy, cx - dx, cy)
        StrokeDirection.RIGHT -> ScreenStroke(cx - dx, cy, cx + dx, cy)
    }
}

data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val area: Long get() = (right - left).toLong().coerceAtLeast(0) * (bottom - top).toLong().coerceAtLeast(0)

    fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom
}

/** The indices of [boxes] top to bottom, then left to right. Boxes whose middles are within half a height share a row. */
fun readingOrder(boxes: List<Box>): List<Int> {
    val byTop = boxes.indices.sortedBy { boxes[it].centerY }
    val rows = mutableListOf<MutableList<Int>>()
    for (index in byTop) {
        val box = boxes[index]
        val row = rows.lastOrNull()?.takeIf { row ->
            val first = boxes[row.first()]
            kotlin.math.abs(first.centerY - box.centerY) <= maxOf(first.bottom - first.top, 1) / 2
        }
        if (row == null) rows += mutableListOf(index) else row += index
    }
    return rows.flatMap { row -> row.sortedBy { boxes[it].left } }
}

data class QuizDraft(val text: String, val choices: List<String>, val answer: Int)

private val QuizJson = Json { ignoreUnknownKeys = true }

/**
 * Reads `{"questions":[{"question":"…","choices":["…"],"answer":0}]}`, with or without a Markdown fence
 * around it. Entries of any other shape are left out, and text that is not that object gives nothing.
 */
fun parseQuizJson(text: String): List<QuizDraft> {
    val body = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    val root = try {
        QuizJson.parseToJsonElement(body) as? JsonObject
    } catch (_: SerializationException) {
        null
    } ?: return emptyList()
    return (root["questions"] as? JsonArray).orEmpty().mapNotNull { entry ->
        val fields = entry as? JsonObject ?: return@mapNotNull null
        val question = (fields["question"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: return@mapNotNull null
        val choices = (fields["choices"] as? JsonArray)?.map { choice ->
            (choice as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: return@mapNotNull null
        } ?: return@mapNotNull null
        val answer = (fields["answer"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: return@mapNotNull null
        QuizDraft(question, choices, answer)
    }
}

private fun plainTitle(text: String): String =
    text.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ")

/**
 * Which of [candidates] is what is playing, or null when none plainly is. The same words win, then a
 * candidate the playing title starts with, as "Dark: Season 2" does with "Dark".
 */
fun bestTitleMatch(playing: String, candidates: List<String>): Int? {
    val wanted = plainTitle(playing)
    if (wanted.isEmpty()) return null
    val plain = candidates.map(::plainTitle)
    plain.indexOf(wanted).takeIf { it >= 0 }?.let { return it }
    return plain.withIndex()
        .filter { (_, name) -> name.length >= MIN_PREFIX_TITLE && wanted.startsWith("$name ") }
        .maxByOrNull { it.value.length }
        ?.index
}

data class EpisodeMark(val season: Int, val episode: Int)

private val EPISODE = Regex("(?:^|[^A-Za-z0-9])[Ss](\\d{1,2})\\s*[:. x-]?\\s*[Ee](\\d{1,3})(?![0-9])")

/** Finds "S2 E5", "S02E05" or "s2:e5" in a title as players write it. */
fun episodeOf(title: String): EpisodeMark? =
    EPISODE.find(title)?.let { EpisodeMark(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }

fun lrcSibling(mediaPath: String): String = mediaPath.substringBeforeLast('.', mediaPath) + ".lrc"

/** The file names a song's lyrics may be saved under, most specific first. */
fun lyricsFileNames(title: String, artist: String?): List<String> {
    fun safe(text: String) = text.map { if (it in "/\\:*?\"<>|" || it.isISOControl()) ' ' else it }.joinToString("").trim()
    val song = safe(title)
    if (song.isEmpty()) return emptyList()
    val by = artist?.let(::safe)?.takeIf { it.isNotEmpty() }
    return listOfNotNull(by?.let { "$it - $song.lrc" }, "$song.lrc")
}

/** Screen time per profile for one calendar day. A new day starts every profile from nothing. */
data class DayUsage(val day: String = "", val msByProfile: Map<String, Long> = emptyMap()) {
    fun adding(day: String, profileId: String, ms: Long): DayUsage {
        val today = if (day == this.day) msByProfile else emptyMap()
        return DayUsage(day, if (ms <= 0) today else today + (profileId to (today[profileId] ?: 0L) + ms))
    }

    fun usedMs(day: String, profileId: String): Long = if (day == this.day) msByProfile[profileId] ?: 0L else 0L
}

/** The 44-byte header that turns 16-bit mono PCM into a WAV file. */
fun wavHeader(pcmBytes: Int, sampleRate: Int): ByteArray {
    val header = ByteArray(WAV_HEADER_BYTES)
    fun text(at: Int, value: String) = value.forEachIndexed { i, c -> header[at + i] = c.code.toByte() }
    fun int(at: Int, value: Int) = repeat(4) { header[at + it] = (value shr (8 * it)).toByte() }
    fun short(at: Int, value: Int) = repeat(2) { header[at + it] = (value shr (8 * it)).toByte() }
    text(0, "RIFF")
    int(4, pcmBytes + WAV_HEADER_BYTES - 8)
    text(8, "WAVE")
    text(12, "fmt ")
    int(16, 16)
    short(20, 1)
    short(22, 1)
    int(24, sampleRate)
    int(28, sampleRate * 2)
    short(32, 2)
    short(34, 16)
    text(36, "data")
    int(40, pcmBytes)
    return header
}

/** Root mean square of little-endian 16-bit samples, 0 to 32768. */
fun loudness(pcm: ByteArray, length: Int = pcm.size): Int {
    val samples = length / 2
    if (samples == 0) return 0
    var sum = 0.0
    for (i in 0 until samples) {
        val sample = (pcm[2 * i].toInt() and 0xFF) or (pcm[2 * i + 1].toInt() shl 8)
        sum += sample.toDouble() * sample
    }
    return sqrt(sum / samples).toInt()
}

/**
 * Decides when someone has finished speaking: after [trailingSilenceMs] of quiet once speech was heard,
 * after [leadingSilenceMs] when nobody spoke at all, and at [maxMs] whatever happens.
 */
class Endpointer(
    private val speechLevel: Int = 900,
    private val trailingSilenceMs: Int = 1_200,
    private val leadingSilenceMs: Int = 5_000,
    private val maxMs: Int = 15_000,
) {
    private var elapsedMs = 0
    private var quietMs = 0

    var heardSpeech: Boolean = false
        private set

    /** True when the recording should stop after this chunk. */
    fun feed(level: Int, chunkMs: Int): Boolean {
        elapsedMs += chunkMs
        if (level >= speechLevel) {
            heardSpeech = true
            quietMs = 0
        } else {
            quietMs += chunkMs
        }
        return elapsedMs >= maxMs || quietMs >= if (heardSpeech) trailingSilenceMs else leadingSilenceMs
    }
}

private const val MAX_KEY_LENGTH = 2048
private const val MIN_PREFIX_TITLE = 3
const val WAV_HEADER_BYTES = 44
