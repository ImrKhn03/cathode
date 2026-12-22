package io.github.imrkhn03.cathode.social

import kotlinx.serialization.Serializable

@Serializable
data class Watching(
    val title: String,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
    val artist: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long? = null,
)

fun interface WatchingSource {
    fun current(): Watching?
}

@Serializable
data class Credit(val name: String, val role: String)

@Serializable
data class Credits(val cast: List<Credit> = emptyList(), val crew: List<Credit> = emptyList())

@Serializable
data class ScoreLine(val side: String, val score: String, val detail: String? = null)

@Serializable
data class Scorecard(val status: String, val lines: List<ScoreLine>)

fun interface CreditsSource {
    suspend fun credits(watching: Watching): Credits?
}

fun interface TriviaSource {
    suspend fun trivia(watching: Watching): List<String>
}

fun interface LyricsSource {
    /** The song's lyrics as LRC text, or null when there are none. */
    suspend fun lrc(watching: Watching): String?
}

fun interface ScorecardSource {
    suspend fun scorecard(watching: Watching): Scorecard?
}

data class SecondScreenSources(
    val credits: CreditsSource = CreditsSource { null },
    val trivia: TriviaSource = TriviaSource { emptyList() },
    val lyrics: LyricsSource = LyricsSource { null },
    val scorecard: ScorecardSource = ScorecardSource { null },
)

data class SecondScreen(
    val watching: Watching,
    val credits: Credits? = null,
    val trivia: List<String> = emptyList(),
    val lyrics: Lyrics? = null,
    val scorecard: Scorecard? = null,
)

@Serializable
data class LyricLine(val timeMs: Long, val text: String)

@Serializable
data class Lyrics(val lines: List<LyricLine>, val title: String? = null, val artist: String? = null) {
    /** -1 before the first line starts. */
    fun indexAt(positionMs: Long): Int = lines.indexOfLast { it.timeMs <= positionMs }

    fun lineAt(positionMs: Long): LyricLine? = lines.getOrNull(indexAt(positionMs))
}

/**
 * Reads LRC lyrics. A line may carry several times when it is sung more than once, and a positive
 * offset tag moves every line earlier, as the format defines it.
 */
fun parseLrc(text: String): Lyrics {
    val tags = mutableMapOf<String, String>()
    val timed = mutableListOf<LyricLine>()
    for (raw in text.removePrefix("\uFEFF").lineSequence()) {
        val line = raw.trim()
        val times = leadingTimes(line)
        if (times.isEmpty()) {
            ID_TAG.matchEntire(line)?.let { tags[it.groupValues[1].lowercase()] = it.groupValues[2].trim() }
            continue
        }
        val words = line.substring(times.last().range.last + 1).replace(WORD_TIME, "").trim()
        times.forEach { timed += LyricLine(millis(it), words) }
    }
    val offset = tags["offset"]?.removePrefix("+")?.toLongOrNull() ?: 0
    return Lyrics(
        lines = timed.map { it.copy(timeMs = (it.timeMs - offset).coerceAtLeast(0)) }.sortedBy { it.timeMs },
        title = tags["ti"]?.ifEmpty { null },
        artist = tags["ar"]?.ifEmpty { null },
    )
}

private fun leadingTimes(line: String): List<MatchResult> =
    generateSequence(TIME_TAG.matchAt(line, 0)) { TIME_TAG.matchAt(line, it.range.last + 1) }.toList()

private fun millis(tag: MatchResult): Long {
    val (minutes, seconds, fraction) = tag.destructured
    return minutes.toLong() * 60_000 + seconds.toLong() * 1000 + fraction.padEnd(3, '0').toLong()
}

private val TIME_TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]""")
private val ID_TAG = Regex("""\[([A-Za-z]+):(.*)\]""")
private val WORD_TIME = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")

/** What the assistant is asked, with where the viewer is so the answer can stop short of spoilers. */
@Serializable
data class ShowQuestion(val question: String, val watching: Watching) {
    fun prompt(): String = buildString {
        append("The viewer is watching \"").append(watching.title).append('"')
        watching.artist?.let { append(" by ").append(it) }
        watching.season?.let { append(", season ").append(it) }
        watching.episode?.let { append(", episode ").append(it) }
        watching.episodeTitle?.let { append(" (\"").append(it).append("\")") }
        append(", and is ").append(clock(watching.positionMs)).append(" in")
        watching.durationMs?.let { append(" of ").append(clock(it)) }
        append(". Answer only from what has happened up to this point, and reveal nothing that comes later")
        append(" in this episode or in later episodes.\n\nQuestion: ").append(question)
    }
}

fun interface ShowAssistant {
    suspend fun answer(question: ShowQuestion): String
}

private fun clock(ms: Long): String {
    val seconds = ms / 1000
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    val rest = (seconds % 60).toString().padStart(2, '0')
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$rest" else "$minutes:$rest"
}
