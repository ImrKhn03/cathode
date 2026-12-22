package io.github.imrkhn03.cathode.tv.browse

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.automation.Toast
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.glass
import io.github.imrkhn03.cathode.social.Channel
import io.github.imrkhn03.cathode.social.ChannelSource
import io.github.imrkhn03.cathode.social.TuneResult
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.tv.ShelfPivot
import io.github.imrkhn03.cathode.tv.art.colourFor
import io.github.imrkhn03.cathode.tv.fadeTop
import io.github.imrkhn03.cathode.tv.home.DoorTile
import io.github.imrkhn03.cathode.tv.home.Shelf
import kotlinx.coroutines.launch

/** Live channels from the playlist the owner added, by group, with favourites first. OK tunes in. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LiveScreen(stick: StickRuntime, entry: FocusRequester, onOpenSettings: (String) -> Unit) {
    val guide by stick.features.guide.state.collectAsStateWithLifecycle()
    val channels = guide.channels
    val favourites = remember(guide) { guide.favouriteChannels }
    val groups = remember(channels) { channels.groupBy { it.group?.takeIf(String::isNotBlank) ?: if (it.source == ChannelSource.YOUTUBE) "YouTube" else "Channels" }.toList() }
    val current = guide.currentChannel

    if (channels.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(bottom = 60.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.width(460.dp).glass(corner = 24.dp).padding(horizontal = 40.dp, vertical = 30.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Label("No channels yet", style = CathodeType.Title, align = TextAlign.Center)
                Label("Add the address of an M3U playlist from your TV provider, and its channels appear here.", color = CathodeColors.IvoryDim, align = TextAlign.Center)
                DoorTile("Add channels", TvGlyph.GEAR, Modifier.width(220.dp).padding(top = 8.dp).focusRequester(entry)) { onOpenSettings(LIVE_SETTINGS) }
            }
        }
        return
    }

    fun tune(channel: Channel) {
        stick.scope.launch {
            val result = stick.features.guide.tune(channel.number)
            if (result == TuneResult.TunerFailed) stick.features.toasts.post(Toast(id = "live", title = "${channel.name} could not be started"))
        }
    }
    val tile: @Composable (Channel, Modifier) -> Unit = { channel, modifier -> ChannelTile(stick, channel, channel == current, modifier) { tune(channel) } }

    CompositionLocalProvider(LocalBringIntoViewSpec provides ShelfPivot) {
        val list = rememberLazyListState()
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().fadeTop(list.canScrollBackward).focusRestorer(entry),
            contentPadding = PaddingValues(top = 10.dp, bottom = 90.dp),
        ) {
            item(key = "heading") {
                TabHeading(
                    "Live",
                    current?.let { "Last watched: ${it.number}  ${it.name}" } ?: "${channels.size} channels",
                )
            }
            val rows = buildList {
                if (favourites.isNotEmpty()) add("Favourites" to favourites)
                addAll(groups)
            }
            rows.forEachIndexed { index, (title, shown) ->
                item(key = "row:$title") {
                    Shelf(
                        title = title,
                        items = shown,
                        key = { it.url },
                        modifier = if (index == 0) Modifier.focusRequester(entry) else Modifier,
                        note = countOf(shown.size),
                        door = if (index == 0) { modifier -> DoorTile("Channel settings", TvGlyph.GEAR, modifier) { onOpenSettings(LIVE_SETTINGS) } } else null,
                        tile = tile,
                    )
                }
            }
        }
    }
}

@Composable
private fun ChannelTile(stick: StickRuntime, channel: Channel, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val logo = rememberPicture(stick, channel.logo, LOGO_PX)
    TextTile(
        title = channel.name,
        glyph = if (channel.source == ChannelSource.YOUTUBE) TvGlyph.PLAY else TvGlyph.GRID,
        modifier = modifier,
        detail = "Channel ${channel.number}",
        picture = logo,
        tint = colourFor(channel.name),
        badge = if (on) "LAST" else null,
        onClick = onClick,
    )
}

private fun countOf(count: Int): String = if (count == 1) "1 channel" else "$count channels"

internal const val LIVE_SETTINGS = "live-tv"
private const val LOGO_PX = 240
