package io.github.imrkhn03.cathode.tv.browse

import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.automation.Toast
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.library.LocalMediaKind
import io.github.imrkhn03.cathode.library.PersonSummary
import io.github.imrkhn03.cathode.library.SearchOutcome
import io.github.imrkhn03.cathode.library.SearchResult
import io.github.imrkhn03.cathode.library.TitleKind
import io.github.imrkhn03.cathode.library.TitleSummary
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.KeyName
import io.github.imrkhn03.cathode.tv.ShelfPivot
import io.github.imrkhn03.cathode.tv.fadeTop
import io.github.imrkhn03.cathode.tv.home.AppTile
import io.github.imrkhn03.cathode.tv.home.Shelf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One search across the apps on the TV, films and shows, the TV's own files and put.io, channels and settings.
 * Type on a paired remote, or say "search for" and the words arrive here.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SearchScreen(stick: StickRuntime, entry: FocusRequester, onOpenSettings: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var outcome by remember { mutableStateOf<SearchOutcome?>(null) }
    var searching by remember { mutableStateOf(false) }
    var person by remember { mutableStateOf<PersonSummary?>(null) }
    val spoken by stick.launcher.searchFor.collectAsStateWithLifecycle()

    LaunchedEffect(spoken) {
        val words = spoken ?: return@LaunchedEffect
        query = words
        stick.launcher.searchTaken()
    }
    LaunchedEffect(query) {
        person = null
        val asked = query.trim()
        if (asked.length < MIN_CHARS) {
            outcome = null
            searching = false
            return@LaunchedEffect
        }
        delay(TYPING_PAUSE_MS)
        searching = true
        outcome = stick.features.library.search.search(asked)
        searching = false
    }

    fun tell(title: String, body: String? = null) {
        stick.features.toasts.post(Toast(id = "search", title = title, body = body))
    }
    fun play(title: TitleSummary) {
        stick.scope.launch { stick.features.voice.playTitle(title.title)?.let { tell("Could not play ${title.title}", it) } }
    }
    fun open(result: SearchResult) {
        when (result) {
            is SearchResult.App -> stick.scope.launch { stick.device.launch(result.app.packageName) }
            is SearchResult.Title -> play(result.title)
            is SearchResult.Person -> person = result.person
            is SearchResult.Channel -> stick.scope.launch {
                result.channel.number?.let { stick.features.guide.tune(it) }
            }
            is SearchResult.Media -> stick.scope.launch {
                if (!stick.device.open(result.media.uri, null, result.media.title)) tell("${result.media.title} would not open")
            }
            is SearchResult.Setting -> onOpenSettings(result.page.id)
            is SearchResult.Link -> stick.displays.launchOnTv(Intent(Intent.ACTION_VIEW, result.uri.toUri()))
        }
    }

    val found = outcome?.results.orEmpty()
    val apps = found.filterIsInstance<SearchResult.App>()
    val titles = found.filterIsInstance<SearchResult.Title>()
    val people = found.filterIsInstance<SearchResult.Person>()
    val media = found.filterIsInstance<SearchResult.Media>()
    val channels = found.filterIsInstance<SearchResult.Channel>()
    val settings = found.filterIsInstance<SearchResult.Setting>()
    val elsewhere = found.filterIsInstance<SearchResult.Link>()

    CompositionLocalProvider(LocalBringIntoViewSpec provides ShelfPivot) {
        val list = rememberLazyListState()
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().fadeTop(list.canScrollBackward).focusRestorer(entry),
            contentPadding = PaddingValues(top = 10.dp, bottom = 90.dp),
        ) {
            item(key = "field") {
                SearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "Search films, shows, apps, channels and settings",
                    modifier = Modifier.padding(horizontal = 48.dp).padding(bottom = 6.dp).focusRequester(entry),
                )
            }
            item(key = "status") {
                when {
                    query.trim().length < MIN_CHARS -> Hint("Type on your phone's remote, or press its mic and say “search for” and a title.")
                    searching && outcome == null -> Hint("Searching…")
                    outcome != null && found.isEmpty() -> Hint("Nothing found for “${query.trim()}”.")
                    outcome?.failedSources?.isNotEmpty() == true -> {
                        val failed = outcome!!.failedSources
                        val noKey = "titles" in failed && stick.features.keys[KeyName.TMDB_KEY] == null
                        val others = failed.filterNot { noKey && it == "titles" }
                        Hint(
                            listOfNotNull(
                                "Films and shows need a TMDB key, under Settings, Voice and assistant.".takeIf { noKey },
                                others.takeIf { it.isNotEmpty() }?.let { "Some places could not be searched just now: ${it.joinToString(transform = ::sourceName)}." },
                            ).joinToString(" "),
                        )
                    }
                }
            }
            person?.let { chosen ->
                item(key = "person:${chosen.id}") {
                    Shelf("With ${chosen.name}", chosen.knownFor, { it.id.toString() }, tileWidth = POSTER_WIDTH) { title, modifier ->
                        PosterTile(stick, title.title, title.posterUrl, yearOf(title), modifier) { play(title) }
                    }
                }
            }
            if (titles.isNotEmpty()) {
                item(key = "titles") {
                    Shelf("Films and shows", titles, { it.title.id.toString() }, note = "OK plays it in the app that has it", tileWidth = POSTER_WIDTH) { result, modifier ->
                        PosterTile(stick, result.title.title, result.title.posterUrl, yearOf(result.title), modifier) { open(result) }
                    }
                }
            }
            if (media.isNotEmpty()) {
                item(key = "media") {
                    Shelf("Your files", media, { it.media.uri }) { result, modifier ->
                        TextTile(
                            title = result.media.title,
                            glyph = if (result.media.kind == LocalMediaKind.AUDIO) TvGlyph.NOTE else TvGlyph.PLAY,
                            detail = if (result.media.uri.startsWith("putio:")) "put.io" else "On this TV",
                            modifier = modifier,
                        ) { open(result) }
                    }
                }
            }
            if (apps.isNotEmpty()) {
                item(key = "apps") {
                    Shelf("Apps", apps, { it.app.packageName }) { result, modifier -> AppTile(stick, result.app, modifier) }
                }
            }
            if (channels.isNotEmpty()) {
                item(key = "channels") {
                    Shelf("Channels", channels, { it.channel.id }) { result, modifier ->
                        TextTile(result.channel.name, TvGlyph.GRID, modifier, detail = result.channel.number?.let { "Channel $it" }) { open(result) }
                    }
                }
            }
            if (people.isNotEmpty()) {
                item(key = "people") {
                    Shelf("People", people, { it.person.id }, tileWidth = POSTER_WIDTH) { result, modifier ->
                        PosterTile(stick, result.person.name, result.person.photoUrl, result.person.department, modifier) { open(result) }
                    }
                }
            }
            if (settings.isNotEmpty()) {
                item(key = "settings") {
                    Shelf("Settings", settings, { it.page.id }) { result, modifier ->
                        TextTile(result.page.title, TvGlyph.GEAR, modifier, detail = "Settings") { open(result) }
                    }
                }
            }
            if (elsewhere.isNotEmpty()) {
                item(key = "elsewhere") {
                    Shelf("Search elsewhere", elsewhere, { it.uri }) { result, modifier ->
                        TextTile(result.label, TvGlyph.SEARCH, modifier) { open(result) }
                    }
                }
            }
        }
    }
}

private fun yearOf(title: TitleSummary): String? =
    listOfNotNull(title.year?.toString(), if (title.id.kind == TitleKind.SHOW) "Series" else null).joinToString(" · ").ifEmpty { null }

private fun sourceName(source: String): String = when (source) {
    "titles" -> "films and shows"
    "putio" -> "put.io"
    "media" -> "this TV's files"
    else -> source
}

private const val MIN_CHARS = 2
private const val TYPING_PAUSE_MS = 350L
private val POSTER_WIDTH = 132.dp
