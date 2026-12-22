@file:OptIn(ExperimentalFoundationApi::class)

package io.github.imrkhn03.cathode.tv.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.TvIcon
import io.github.imrkhn03.cathode.design.glass
import io.github.imrkhn03.cathode.protocol.AppEntry
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.tv.GridPivot
import io.github.imrkhn03.cathode.tv.entrance
import io.github.imrkhn03.cathode.tv.fadeTop

/** A tab that is a wall of apps. [hidden] apps sit dimmed under their own heading so they can be brought back. */
@Composable
internal fun AppGridScreen(
    stick: StickRuntime,
    title: String,
    apps: List<AppEntry>,
    entry: FocusRequester,
    emptyTitle: String,
    emptyLine: String,
    hidden: List<AppEntry> = emptyList(),
) {
    if (apps.isEmpty() && hidden.isEmpty()) {
        EmptyState(emptyTitle, emptyLine, TvGlyph.GRID)
        return
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides GridPivot) {
        val grid = rememberLazyGridState()
        LazyVerticalGrid(
            columns = GridCells.Fixed(COLUMNS),
            state = grid,
            modifier = Modifier.fillMaxSize().fadeTop(grid.canScrollBackward).focusRestorer(entry),
            contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 12.dp, bottom = 90.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "title", span = { GridItemSpan(maxLineSpan) }) { GridTitle(title, countOf(apps.size)) }
            itemsIndexed(apps, key = { _, app -> app.packageName }) { index, app ->
                AppTile(
                    stick,
                    app,
                    Modifier.entrance(index / COLUMNS).fillMaxWidth().then(if (index == 0) Modifier.focusRequester(entry) else Modifier),
                )
            }
            if (hidden.isNotEmpty()) {
                item(key = "hidden", span = { GridItemSpan(maxLineSpan) }) {
                    GridTitle("Hidden", "Press and hold OK on one to show it again", Modifier.padding(top = 14.dp))
                }
                itemsIndexed(hidden, key = { _, app -> "hidden:${app.packageName}" }) { index, app ->
                    AppTile(
                        stick,
                        app,
                        Modifier
                            .fillMaxWidth()
                            .graphicsLayer { alpha = 0.55f }
                            .then(if (apps.isEmpty() && index == 0) Modifier.focusRequester(entry) else Modifier),
                    )
                }
            }
        }
    }
}

private fun countOf(count: Int): String = if (count == 1) "1 app" else "$count apps"

@Composable
private fun GridTitle(title: String, note: String, modifier: Modifier = Modifier) {
    Row(modifier.padding(start = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.Bottom) {
        Label(title, style = CathodeType.Display.copy(fontSize = CathodeType.Hero.fontSize * 0.7f))
        Spacer(Modifier.width(14.dp))
        Label(note, modifier = Modifier.padding(bottom = 5.dp), style = CathodeType.Caption, color = CathodeColors.IvoryDim)
    }
}

@Composable
internal fun EmptyState(title: String, line: String, glyph: TvGlyph, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(bottom = 60.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(440.dp).glass(corner = 24.dp).padding(horizontal = 40.dp, vertical = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TvIcon(glyph, Modifier.size(30.dp), color = CathodeColors.Phosphor)
            Spacer(Modifier.height(16.dp))
            Label(title, style = CathodeType.Title, align = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Label(line, color = CathodeColors.IvoryDim, align = TextAlign.Center)
        }
    }
}

private const val COLUMNS = 5
