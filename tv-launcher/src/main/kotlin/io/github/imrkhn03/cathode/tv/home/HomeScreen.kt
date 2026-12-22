@file:OptIn(ExperimentalFoundationApi::class)

package io.github.imrkhn03.cathode.tv.home

import androidx.compose.runtime.LaunchedEffect
import io.github.imrkhn03.cathode.tv.putio.PutIoAppTile
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.protocol.AppCategory
import io.github.imrkhn03.cathode.protocol.AppEntry
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.ShelfPrefs
import io.github.imrkhn03.cathode.stick.core.favouriteApps
import io.github.imrkhn03.cathode.stick.core.recentApps
import io.github.imrkhn03.cathode.stick.core.shownApps
import io.github.imrkhn03.cathode.tv.ShelfPivot
import io.github.imrkhn03.cathode.tv.TvTab
import io.github.imrkhn03.cathode.tv.art.TileFaces
import io.github.imrkhn03.cathode.tv.art.tintOf
import io.github.imrkhn03.cathode.tv.art.washOf
import io.github.imrkhn03.cathode.tv.entrance
import io.github.imrkhn03.cathode.tv.fadeTop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun HomeScreen(
    stick: StickRuntime,
    apps: List<AppEntry>,
    prefs: ShelfPrefs,
    entry: FocusRequester,
    onOpenTab: (TvTab) -> Unit,
    homePresses: Int = 0,
) {
    val shown = remember(apps, prefs) { shownApps(apps, prefs) }
    val onTv = remember(shown, prefs) { shown.filter { it.category != AppCategory.OTHER || it.packageName in prefs.pinned } }
    val recents = remember(apps, prefs, onTv) { recentApps(apps, prefs).filter { it in onTv } }
    val favourites = remember(apps, prefs) { favouriteApps(apps, prefs) }
    val games = remember(onTv) { onTv.filter { it.category == AppCategory.GAMES } }
    val calls = remember(onTv) { onTv.filter { it.category == AppCategory.CALLS } }
    val toAdd = remember(apps) {
        val installed = apps.map { it.packageName }.toSet()
        stick.catalogue.listed
            .filter { adapter -> adapter.packages.none { it in installed } }
            .sortedBy { it.category.ordinal }
    }
    val nowPlaying by stick.media.nowPlaying.collectAsStateWithLifecycle()
    val featured = remember(recents, favourites, onTv) { (recents + favourites + onTv).distinct().take(FEATURED) }
    val slides by produceState(emptyList<HeroSlide>(), nowPlaying?.title, nowPlaying?.app, nowPlaying?.playing, featured) {
        value = slidesOf(stick, apps, nowPlaying, featured, recents, onOpenTab)
    }
    val tile: @Composable (AppEntry, Modifier) -> Unit = { app, modifier -> AppTile(stick, app, modifier) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides ShelfPivot) {
        val list = rememberLazyListState()
        LaunchedEffect(homePresses) { if (homePresses > 0) list.animateScrollToItem(0) }
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().fadeTop(list.canScrollBackward).focusRestorer(entry),
            contentPadding = PaddingValues(top = 10.dp, bottom = 90.dp),
        ) {
            item(key = "hero") {
                Hero(slides, Modifier.padding(horizontal = 48.dp).padding(bottom = 22.dp).focusRequester(entry).entrance(0))
            }
            if (recents.isNotEmpty()) {
                item(key = "recents") {
                    Shelf("Jump back in", recents, { it.packageName }, Modifier.entrance(1), tile = tile)
                }
            }
            item(key = "favourites") {
                Shelf(
                    title = "Your apps",
                    items = favourites,
                    key = { it.packageName },
                    modifier = Modifier.entrance(2),
                    extra = { modifier -> PutIoAppTile(stick, modifier) },
                    door = { modifier -> DoorTile("All apps", TvGlyph.GRID, modifier) { onOpenTab(TvTab.ALL_APPS) } },
                    tile = tile,
                )
            }
            if (games.isNotEmpty()) {
                item(key = "games") { Shelf("Games", games, { it.packageName }, Modifier.entrance(3), tile = tile) }
            }
            if (calls.isNotEmpty()) {
                item(key = "calls") {
                    Shelf(
                        title = "Video calls",
                        items = calls,
                        key = { it.packageName },
                        modifier = Modifier.entrance(4),
                        note = "Stand the phone facing the room",
                        tile = tile,
                    )
                }
            }
            if (toAdd.isNotEmpty()) {
                item(key = "add") {
                    Shelf(
                        title = "Add to your TV",
                        items = toAdd,
                        key = { it.packageName },
                        modifier = Modifier.entrance(5),
                        note = "Apps that work well on a big screen",
                    ) { adapter, modifier -> SuggestionTile(stick, adapter, modifier) }
                }
            }
        }
    }
}

private suspend fun slidesOf(
    stick: StickRuntime,
    apps: List<AppEntry>,
    nowPlaying: NowPlaying?,
    featured: List<AppEntry>,
    recents: List<AppEntry>,
    onOpenTab: (TvTab) -> Unit,
): List<HeroSlide> {
    fun open(packageName: String): () -> Unit = { stick.scope.launch { stick.device.launch(packageName) } }
    val playing = nowPlaying?.takeIf { it.title != null }?.let { now ->
        val source = apps.firstOrNull { it.packageName == now.app }
        val art = withContext(Dispatchers.IO) { stick.media.artBitmap() }
        val face = TileFaces.load(stick, now.app)
        HeroSlide(
            key = "playing:${now.app}:${now.title}",
            overline = if (now.playing) "NOW PLAYING" else "PAUSED",
            title = now.title.orEmpty(),
            line = listOfNotNull(now.artist, now.album, source?.label).joinToString("  ·  "),
            tint = art?.let(::tintOf) ?: face?.tint ?: CathodeColors.DeepPhosphor,
            picture = art?.asImageBitmap() ?: face?.picture,
            wash = art?.let { withContext(Dispatchers.Default) { washOf(it, tintOf(it).toArgb()).asImageBitmap() } } ?: face?.wash,
            framed = art != null,
            action = "Back to ${source?.label ?: "it"}",
            open = open(now.app),
        )
    }
    val picks = featured.mapNotNull { app ->
        val face = TileFaces.load(stick, app.packageName) ?: return@mapNotNull null
        HeroSlide(
            key = app.packageName,
            overline = if (app in recents) "JUMP BACK IN" else overlineOf(app.category),
            title = app.label,
            line = lineOf(app.category),
            tint = face.tint,
            picture = face.picture,
            wash = face.wash,
            framed = face.banner,
            action = "Open",
            open = open(app.packageName),
        )
    }
    val slides = listOfNotNull(playing) + picks
    if (slides.isNotEmpty()) return slides
    return listOf(
        HeroSlide(
            key = "welcome",
            overline = "WELCOME",
            title = "This phone is now a TV",
            line = "Open Cathode on another phone on this Wi-Fi to use it as the remote.",
            tint = CathodeColors.DeepPhosphor,
            picture = null,
            wash = null,
            framed = false,
            action = "Remotes and guests",
            open = { onOpenTab(TvTab.SETTINGS) },
        ),
    )
}

private fun overlineOf(category: AppCategory): String = when (category) {
    AppCategory.STREAMING -> "STREAMING"
    AppCategory.MUSIC -> "MUSIC"
    AppCategory.GAMES -> "GAMES"
    AppCategory.CALLS -> "VIDEO CALLS"
    AppCategory.OTHER -> "ON THIS TV"
}

private fun lineOf(category: AppCategory): String = when (category) {
    AppCategory.STREAMING -> "Films, shows and whatever you were halfway through."
    AppCategory.MUSIC -> "Albums, playlists and podcasts through the big speakers."
    AppCategory.GAMES -> "Bigger on this screen. A phone or a gamepad is the controller."
    AppCategory.CALLS -> "Everyone on the big screen, through the phone's own camera."
    AppCategory.OTHER -> "Opens full screen here; the remote does the rest."
}

private const val FEATURED = 4
