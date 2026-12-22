package io.github.imrkhn03.cathode.stick.features

import io.github.imrkhn03.cathode.automation.ScoreWatcher
import io.github.imrkhn03.cathode.library.Library
import io.github.imrkhn03.cathode.library.TitleSourceException
import io.github.imrkhn03.cathode.library.TitleSummary
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.social.Credit
import io.github.imrkhn03.cathode.social.Credits
import io.github.imrkhn03.cathode.social.PartyFeature
import io.github.imrkhn03.cathode.social.PartyPlayer
import io.github.imrkhn03.cathode.social.PickTitle
import io.github.imrkhn03.cathode.social.QuestionSource
import io.github.imrkhn03.cathode.social.QuizQuestion
import io.github.imrkhn03.cathode.social.ScoreLine
import io.github.imrkhn03.cathode.social.Scorecard
import io.github.imrkhn03.cathode.social.SecondFeature
import io.github.imrkhn03.cathode.social.SecondScreenSources
import io.github.imrkhn03.cathode.social.SuggestionSource
import io.github.imrkhn03.cathode.social.Watching
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.voice.LlmMessage
import io.github.imrkhn03.cathode.voice.LlmProvider
import io.github.imrkhn03.cathode.voice.LlmRequest
import io.github.imrkhn03.cathode.voice.ProviderException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.io.IOException
import java.net.URLEncoder

internal class SocialParts(
    val runtime: StickRuntime,
    val library: Library,
    val scores: ScoreWatcher,
    val net: Net,
    val llm: () -> LlmProvider?,
)

/** Group pick, party queue and quiz night, and the second screen for whatever is playing. */
internal fun socialFeatures(parts: SocialParts): List<Feature> {
    val ask = AskAssistant(parts.llm)
    return listOf(
        PartyFeature(
            player = object : PartyPlayer {
                override suspend fun play(uri: String, title: String) {
                    parts.runtime.device.open(uri, null, title)
                }

                override suspend fun stop() {
                    parts.runtime.media.pause()
                }
            },
            suggestions = Suggestions(parts.library),
            questions = Quizmaster(ask),
            scope = parts.runtime.scope,
            nowMs = System::currentTimeMillis,
        ),
        SecondFeature(
            watching = { watching(parts.runtime) },
            sources = SecondScreenSources(
                credits = { credits(parts.library, it) },
                trivia = { trivia(ask, it) },
                lyrics = { lyrics(parts.net, it) },
                scorecard = { scorecard(parts.scores, it) },
            ),
            assistant = { question ->
                ask(SHOW_SYSTEM, question.prompt())
                    ?: throw FeatureException(ErrorCode.UNAVAILABLE, "Choose an AI provider in settings to ask about the show")
            },
        ),
    )
}

/** One question, one plain answer. Null when no assistant is set up or it could not answer. */
private class AskAssistant(private val llm: () -> LlmProvider?) {
    suspend operator fun invoke(system: String, question: String): String? {
        val provider = llm() ?: return null
        return try {
            provider.complete(LlmRequest(system, listOf(LlmMessage.User(question)))).message.text.trim().ifBlank { null }
        } catch (_: ProviderException) {
            null
        }
    }
}

/** What the household saved to watch comes first, then what is popular, so a match is likely something wanted. */
private class Suggestions(private val library: Library) : SuggestionSource {
    override suspend fun suggestions(hint: String?, count: Int): List<PickTitle> {
        val profile = library.profiles.current.id
        val hinted = hint?.let { quietly { library.titles.search(it).titles } }.orEmpty()
        val saved = library.watchlists.list(profile).map { it.title }
        val popular = if (hinted.size + saved.size >= count) emptyList() else quietly { library.titles.trending() }.orEmpty()
        return (hinted + saved + popular).distinctBy { it.id }.take(count).map(::pick)
    }

    private fun pick(title: TitleSummary) = PickTitle(
        id = title.id.toString(),
        title = title.title,
        uri = "title:${title.id}",
        art = title.posterUrl,
    )
}

/** Questions written by the assistant, checked by the quiz before anyone sees them. */
private class Quizmaster(private val ask: AskAssistant) : QuestionSource {
    override suspend fun round(request: io.github.imrkhn03.cathode.social.RoundRequest): List<QuizQuestion> {
        val topic = request.topic ?: "films, television and music"
        val reply = ask(
            QUIZ_SYSTEM,
            "Write ${request.count} multiple-choice questions about $topic for round ${request.round}, harder each round. " +
                "Reply with only a JSON array of objects with \"text\", \"choices\" (four strings) and \"answer\" (the index of the right choice).",
        ) ?: return emptyList()
        val json = reply.substringAfter('[', "").substringBeforeLast(']', "")
        if (json.isEmpty()) return emptyList()
        val items = try {
            LENIENT.parseToJsonElement("[$json]") as? JsonArray
        } catch (_: SerializationException) {
            null
        } ?: return emptyList()
        return items.mapNotNull { item ->
            val question = item as? JsonObject ?: return@mapNotNull null
            val text = (question["text"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val choices = (question["choices"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: return@mapNotNull null
            val answer = (question["answer"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            QuizQuestion(text, choices, answer)
        }
    }
}

private val EPISODE = Regex("[Ss](\\d{1,2})\\s*[Ee](\\d{1,3})")

private fun watching(runtime: StickRuntime): Watching? {
    val playing = runtime.media.current() ?: return null
    val title = playing.title?.takeIf { it.isNotBlank() } ?: return null
    val episode = EPISODE.find(title)
    return Watching(
        title = episode?.let { title.substring(0, it.range.first).trim(' ', '-', '.').ifBlank { title } } ?: title,
        season = episode?.groupValues?.get(1)?.toInt(),
        episode = episode?.groupValues?.get(2)?.toInt(),
        artist = playing.artist,
        positionMs = playing.positionMs,
        durationMs = playing.durationMs,
    )
}

private suspend fun credits(library: Library, watching: Watching): Credits? {
    if (watching.artist != null) return null
    val found = quietly { library.titles.search(watching.title).titles.firstOrNull() } ?: return null
    val details = quietly { library.titles.details(found.id) } ?: return null
    return Credits(cast = details.cast.take(MAX_CAST).map { Credit(it.name, it.character.orEmpty()) }).takeIf { it.cast.isNotEmpty() }
}

private suspend fun trivia(ask: AskAssistant, watching: Watching): List<String> {
    val about = watching.artist?.let { "the song \"${watching.title}\" by $it" } ?: "\"${watching.title}\""
    val reply = ask(TRIVIA_SYSTEM, "Give three short, true, spoiler-free facts about $about, one per line, with no numbering.") ?: return emptyList()
    return reply.lines().map { it.trim().trimStart('-', '•', '*', ' ') }.filter { it.length > MIN_FACT }.take(MAX_FACTS)
}

/**
 * Timed lyrics from LRCLIB, a free public lyrics database. Only the song's title, artist and length are sent,
 * and only when someone opens the second screen during a song.
 */
private suspend fun lyrics(net: Net, watching: Watching): String? {
    val artist = watching.artist ?: return null
    val query = buildString {
        append("track_name=").append(encode(watching.title))
        append("&artist_name=").append(encode(artist))
        watching.durationMs?.let { append("&duration=").append(it / 1000) }
    }
    val body = try {
        net.text("https://lrclib.net/api/get?$query", MAX_LYRICS_BYTES)
    } catch (_: IOException) {
        return null
    }
    val song = try {
        LENIENT.parseToJsonElement(body) as? JsonObject
    } catch (_: SerializationException) {
        null
    } ?: return null
    return (song["syncedLyrics"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
}

private fun scorecard(scores: ScoreWatcher, watching: Watching): Scorecard? {
    val title = watching.title.lowercase()
    val match = scores.matches.value.firstOrNull { title.contains(it.home.lowercase()) || title.contains(it.away.lowercase()) } ?: return null
    return Scorecard(
        status = match.detail ?: match.status.name.lowercase().replaceFirstChar(Char::uppercase),
        lines = listOf(ScoreLine(match.home, match.homeScore ?: "–"), ScoreLine(match.away, match.awayScore ?: "–")),
    )
}

private suspend fun <T> quietly(block: suspend () -> T): T? = try {
    block()
} catch (_: TitleSourceException) {
    null
}

private fun encode(text: String): String = URLEncoder.encode(text, "UTF-8")

private val LENIENT = Json { ignoreUnknownKeys = true; isLenient = true }

private const val SHOW_SYSTEM = "You answer questions about what someone is watching on TV in two or three short sentences. Never spoil what happens after the moment they are at."
private const val QUIZ_SYSTEM = "You write fair, unambiguous pub-quiz questions with one clearly right answer. Reply with JSON only."
private const val TRIVIA_SYSTEM = "You share short, verified trivia. If you are not sure a fact is true, leave it out."
private const val MAX_CAST = 20
private const val MAX_FACTS = 3
private const val MIN_FACT = 12
private const val MAX_LYRICS_BYTES = 512 * 1024
