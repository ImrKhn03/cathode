@file:OptIn(ExperimentalFoundationApi::class)

package io.github.imrkhn03.cathode.tv.home

import androidx.core.net.toUri
import androidx.core.graphics.toColorInt
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.FocusCard
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.TvIcon
import io.github.imrkhn03.cathode.protocol.AppEntry
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.tv.LocalCalm
import io.github.imrkhn03.cathode.tv.LocalStage
import io.github.imrkhn03.cathode.tv.RowPivot
import io.github.imrkhn03.cathode.adapters.AppAdapter
import io.github.imrkhn03.cathode.tv.art.BrandPicture
import io.github.imrkhn03.cathode.tv.art.TilePicture
import io.github.imrkhn03.cathode.tv.art.colourFor
import io.github.imrkhn03.cathode.tv.art.rememberStoreFace
import io.github.imrkhn03.cathode.tv.art.rememberTileFace
import io.github.imrkhn03.cathode.tv.glowOf
import kotlinx.coroutines.launch

@Composable
internal fun AppTile(stick: StickRuntime, app: AppEntry, modifier: Modifier = Modifier) {
    val face by rememberTileFace(stick, app.packageName)
    val stage = LocalStage.current
    val tint = face?.tint ?: CathodeColors.DeepPhosphor
    FocusCard(
        onClick = { stick.scope.launch { stick.device.launch(app.packageName) } },
        modifier = modifier.aspectRatio(16f / 9f),
        corner = 14.dp,
        glow = glowOf(tint),
        calm = LocalCalm.current,
        onFocus = {
            if (it) {
                stage.tint = tint
                stage.app = app
            } else if (stage.app == app) {
                stage.app = null
            }
        },
    ) {
        TilePicture(face, description = app.label)
    }
}

/** An app from the catalogue that is not installed yet. OK opens its store page on the TV. */
@Composable
internal fun SuggestionTile(stick: StickRuntime, adapter: AppAdapter, modifier: Modifier = Modifier) {
    val stage = LocalStage.current
    val brand = remember(adapter) {
        adapter.brandColor?.let { runCatching { Color(it.toColorInt()) }.getOrNull() }
    }
    val face by rememberStoreFace(stick, adapter.packageName, brand)
    val tint = face?.tint ?: brand ?: colourFor(adapter.name)
    FocusCard(
        onClick = {
            stick.displays.launchOnTv(Intent(Intent.ACTION_VIEW, "market://details?id=${adapter.packageName}".toUri()))
        },
        modifier = modifier.aspectRatio(16f / 9f),
        corner = 14.dp,
        glow = glowOf(tint),
        calm = LocalCalm.current,
        onFocus = { if (it) stage.tint = tint },
    ) {
        Crossfade(face, animationSpec = tween(320), label = "logo") { loaded ->
            if (loaded != null) TilePicture(loaded, description = adapter.name) else BrandPicture(adapter.name, tint)
        }
        Label(
            "GET",
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .background(Color.Black.copy(alpha = 0.32f), RoundedCornerShape(50))
                .padding(horizontal = 8.dp, vertical = 3.dp),
            style = CathodeType.Overline.copy(fontSize = 9.sp),
        )
    }
}

/** A tile that is a door to somewhere else in the launcher, drawn in glass instead of a brand colour. */
@Composable
internal fun DoorTile(title: String, glyph: TvGlyph, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val stage = LocalStage.current
    FocusCard(
        onClick = onClick,
        modifier = modifier.aspectRatio(16f / 9f),
        corner = 14.dp,
        calm = LocalCalm.current,
        onFocus = { if (it) stage.tint = CathodeColors.DeepPhosphor },
    ) { focused ->
        Row(
            Modifier.fillMaxSize().drawBehind {
                drawRect(Brush.verticalGradient(listOf(CathodeColors.GlassRaised, CathodeColors.Glass)))
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        ) {
            TvIcon(glyph, color = if (focused) CathodeColors.Phosphor else CathodeColors.IvoryDim)
            Label(title, style = CathodeType.Strong, color = if (focused) CathodeColors.Ivory else CathodeColors.IvoryDim)
        }
    }
}

@Composable
internal fun ShelfTitle(title: String, modifier: Modifier = Modifier, note: String? = null) {
    Row(modifier.padding(start = 50.dp, end = 48.dp), verticalAlignment = Alignment.Bottom) {
        Label(title, style = CathodeType.Title.copy(fontSize = CathodeType.Strong.fontSize))
        if (note != null) {
            Spacer(Modifier.width(10.dp))
            Label(note, style = CathodeType.Caption, color = CathodeColors.IvoryDim)
        }
    }
}

/** One titled row of tiles. D-pad enters it at the first tile, then remembers where it was left. */
@Composable
internal fun <T> Shelf(
    title: String,
    items: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    note: String? = null,
    tileWidth: Dp = 184.dp,
    extra: (@Composable (Modifier) -> Unit)? = null,
    door: (@Composable (Modifier) -> Unit)? = null,
    tile: @Composable (T, Modifier) -> Unit,
) {
    val first = remember { FocusRequester() }
    Column(modifier) {
        ShelfTitle(title, note = note)
        CompositionLocalProvider(LocalBringIntoViewSpec provides RowPivot) {
            LazyRow(
                modifier = Modifier.focusRestorer(first),
                contentPadding = PaddingValues(horizontal = 48.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                itemsIndexed(items, key = { _, item -> key(item) }) { index, item ->
                    tile(item, Modifier.width(tileWidth).then(if (index == 0) Modifier.focusRequester(first) else Modifier))
                }
                if (extra != null) {
                    item(key = "extra") {
                        extra(Modifier.width(tileWidth).then(if (items.isEmpty()) Modifier.focusRequester(first) else Modifier))
                    }
                }
                if (door != null) item(key = "door") { door(Modifier.width(tileWidth)) }
            }
        }
    }
}
