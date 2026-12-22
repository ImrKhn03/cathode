package io.github.imrkhn03.cathode.library

import io.github.imrkhn03.cathode.protocol.AppEntry
import io.ktor.http.URLBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.text.Normalizer

@Serializable
data class SettingsPage(val id: String, val title: String, val keywords: List<String> = emptyList())

@Serializable
data class LiveChannel(val id: String, val name: String, val number: Int? = null)

@Serializable
enum class LocalMediaKind { VIDEO, AUDIO, PHOTO }

@Serializable
data class LocalMedia(val uri: String, val title: String, val kind: LocalMediaKind, val durationMs: Long? = null)

@Serializable
sealed interface SearchResult {
    val label: String

    @Serializable
    @SerialName("title")
    data class Title(val title: TitleSummary) : SearchResult {
        override val label: String get() = title.title
    }

    @Serializable
    @SerialName("person")
    data class Person(val person: PersonSummary) : SearchResult {
        override val label: String get() = person.name
    }

    @Serializable
    @SerialName("app")
    data class App(val app: AppEntry) : SearchResult {
        override val label: String get() = app.label
    }

    @Serializable
    @SerialName("setting")
    data class Setting(val page: SettingsPage) : SearchResult {
        override val label: String get() = page.title
    }

    @Serializable
    @SerialName("channel")
    data class Channel(val channel: LiveChannel) : SearchResult {
        override val label: String get() = channel.name
    }

    @Serializable
    @SerialName("media")
    data class Media(val media: LocalMedia) : SearchResult {
        override val label: String get() = media.title
    }

    /** A search to run somewhere else, such as YouTube. It always sorts after real matches. */
    @Serializable
    @SerialName("link")
    data class Link(override val label: String, val uri: String) : SearchResult
}

@Serializable
data class SearchOutcome(
    val query: String,
    val results: List<SearchResult>,
    val failedSources: List<String> = emptyList(),
)

interface SearchSource {
    val name: String

    suspend fun search(query: String): List<SearchResult>
}

/** Films, shows and people come back from one catalogue request, so they share one source. */
class TitleSearchSource(private val titles: TitleSource) : SearchSource {
    override val name = "titles"

    override suspend fun search(query: String): List<SearchResult> {
        val found = titles.search(query)
        return found.titles.map(SearchResult::Title) + found.people.map(SearchResult::Person)
    }
}

class AppSearchSource(private val apps: suspend () -> List<AppEntry>) : SearchSource {
    override val name = "apps"

    override suspend fun search(query: String): List<SearchResult> =
        apps().map(SearchResult::App).filter { matches(query, it) }
}

class SettingsSearchSource(private val pages: List<SettingsPage>) : SearchSource {
    override val name = "settings"

    override suspend fun search(query: String): List<SearchResult> =
        pages.map(SearchResult::Setting).filter { matches(query, it) }
}

class ChannelSearchSource(private val channels: suspend () -> List<LiveChannel>) : SearchSource {
    override val name = "channels"

    override suspend fun search(query: String): List<SearchResult> =
        channels().map(SearchResult::Channel).filter { matches(query, it) }
}

/** [find] is the device's own media index, which does its own matching. */
class LocalMediaSearchSource(private val find: suspend (query: String) -> List<LocalMedia>) : SearchSource {
    override val name = "media"

    override suspend fun search(query: String): List<SearchResult> = find(query).map(SearchResult::Media)
}

class YouTubeSearchSource : SearchSource {
    override val name = "youtube"

    override suspend fun search(query: String): List<SearchResult> = listOf(
        SearchResult.Link(
            label = "Search YouTube for \"$query\"",
            uri = URLBuilder("https://www.youtube.com/results").apply { parameters.append("search_query", query) }.buildString(),
        ),
    )
}

class UniversalSearch(
    private val sources: List<SearchSource>,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val limit: Int = DEFAULT_LIMIT,
) {
    suspend fun search(query: String): SearchOutcome {
        val text = query.trim()
        if (text.isEmpty()) return SearchOutcome(text, emptyList())
        val answers = coroutineScope {
            sources.map { source -> async { source.name to ask(source, text) } }.awaitAll()
        }
        return SearchOutcome(
            query = text,
            results = rank(text, answers.flatMap { it.second.orEmpty() }).take(limit),
            failedSources = answers.filter { it.second == null }.map { it.first },
        )
    }

    private suspend fun ask(source: SearchSource, query: String): List<SearchResult>? =
        try {
            withTimeoutOrNull(timeoutMs) { source.search(query) }
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (_: Exception) {
            null
        }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 2_500L
        const val DEFAULT_LIMIT = 50
    }
}

/** Best text match first. Between equal matches, things on this TV come before the catalogue. */
fun rank(query: String, results: List<SearchResult>): List<SearchResult> =
    results.distinct().sortedByDescending { relevance(query, it) }

/** 100 for the same text, 80 when [text] starts with [query], 60 when one of its words does, 40 when it only contains it. */
fun matchScore(query: String, text: String): Int {
    val wanted = searchKey(query)
    val candidate = searchKey(text)
    return when {
        wanted.isEmpty() || candidate.isEmpty() -> 0
        candidate == wanted -> 100
        candidate.startsWith(wanted) -> 80
        candidate.split(' ').any { it.startsWith(wanted) } -> 60
        candidate.contains(wanted) -> 40
        else -> 0
    }
}

private fun relevance(query: String, result: SearchResult): Int = when (result) {
    is SearchResult.Link -> 0
    else -> result.terms().maxOf { matchScore(query, it) } * 10 + result.weight()
}

private fun matches(query: String, result: SearchResult): Boolean = result.terms().any { matchScore(query, it) > 0 }

private fun SearchResult.terms(): List<String> = when (this) {
    is SearchResult.Setting -> listOf(page.title) + page.keywords
    is SearchResult.Channel -> listOfNotNull(channel.name, channel.number?.toString())
    else -> listOf(label)
}

private fun SearchResult.weight(): Int = when (this) {
    is SearchResult.App -> 6
    is SearchResult.Setting -> 5
    is SearchResult.Channel -> 4
    is SearchResult.Title -> 3
    is SearchResult.Media -> 2
    is SearchResult.Person -> 1
    is SearchResult.Link -> 0
}

private val MARKS = Regex("\\p{M}+")
private val SPACES = Regex("\\s+")

private fun searchKey(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase().trim().replace(SPACES, " ")
