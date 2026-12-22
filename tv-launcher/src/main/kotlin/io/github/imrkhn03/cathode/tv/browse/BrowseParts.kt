package io.github.imrkhn03.cathode.tv.browse

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.FocusCard
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.TvIcon
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.tv.LocalCalm
import io.github.imrkhn03.cathode.tv.LocalStage
import io.github.imrkhn03.cathode.tv.art.colourFor
import io.github.imrkhn03.cathode.tv.glowOf

/**
 * The big text field at the top of Search and the Store. Focusing it opens the keyboard on a paired remote;
 * up and down leave it the way they leave any other row.
 */
@Composable
internal fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onSearch: () -> Unit = {},
) {
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = CathodeType.Title.copy(color = CathodeColors.Ivory),
        cursorBrush = SolidColor(CathodeColors.Phosphor),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                val direction = when (event.key) {
                    Key.DirectionUp -> FocusDirection.Up
                    Key.DirectionDown -> FocusDirection.Down
                    else -> return@onPreviewKeyEvent false
                }
                event.type == KeyEventType.KeyDown && focus.moveFocus(direction)
            }
            .semantics { contentDescription = placeholder },
        decorationBox = { field ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(if (focused) CathodeColors.GlassRaised else CathodeColors.Glass, RoundedCornerShape(16.dp))
                    .border(if (focused) 2.dp else 1.dp, if (focused) CathodeColors.Phosphor else CathodeColors.IvoryFaint, RoundedCornerShape(16.dp))
                    .padding(horizontal = 22.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvIcon(TvGlyph.SEARCH, Modifier.size(22.dp), color = if (focused) CathodeColors.Phosphor else CathodeColors.IvoryDim)
                Spacer(Modifier.width(16.dp))
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Label(placeholder, style = CathodeType.Title, color = CathodeColors.IvoryDim, maxLines = 1)
                    field()
                }
            }
        },
    )
}

/** A picture fetched from the web for a tile, or null while it loads or when there is none. */
@Composable
internal fun rememberPicture(stick: StickRuntime, url: String?, widthPx: Int): ImageBitmap? {
    val picture by produceState<ImageBitmap?>(null, url) {
        value = url?.let { stick.pictures.load(it, widthPx)?.asImageBitmap() }
    }
    return picture
}

/** A tall film or show poster with its name under the picture until one loads. */
@Composable
internal fun PosterTile(stick: StickRuntime, title: String, posterUrl: String?, note: String?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val stage = LocalStage.current
    val tint = colourFor(title)
    val poster = rememberPicture(stick, posterUrl, POSTER_PX)
    FocusCard(
        onClick = onClick,
        modifier = modifier.aspectRatio(2f / 3f).semantics { contentDescription = title },
        corner = 12.dp,
        glow = glowOf(tint),
        calm = LocalCalm.current,
        onFocus = { if (it) stage.tint = tint },
    ) {
        Box(Modifier.fillMaxSize().drawBehind { drawRect(Brush.verticalGradient(listOf(tint.copy(alpha = 0.6f), CathodeColors.Glass))) })
        if (poster != null) {
            Image(poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.Bottom) {
                Label(title, style = CathodeType.Strong, maxLines = 3)
                if (note != null) Label(note, style = CathodeType.Caption, color = CathodeColors.IvoryDim, maxLines = 1)
            }
        }
    }
}

/** A wide glass tile with a mark, a title and a line under it, for things that have no picture of their own. */
@Composable
internal fun TextTile(
    title: String,
    glyph: TvGlyph,
    modifier: Modifier = Modifier,
    detail: String? = null,
    picture: ImageBitmap? = null,
    tint: Color = CathodeColors.DeepPhosphor,
    badge: String? = null,
    onClick: () -> Unit,
) {
    val stage = LocalStage.current
    FocusCard(
        onClick = onClick,
        modifier = modifier.aspectRatio(16f / 9f).semantics { contentDescription = title },
        corner = 14.dp,
        glow = glowOf(tint),
        calm = LocalCalm.current,
        onFocus = { if (it) stage.tint = tint },
    ) { focused ->
        Box(Modifier.fillMaxSize().drawBehind { drawRect(Brush.linearGradient(listOf(tint.copy(alpha = 0.5f), CathodeColors.Glass))) })
        if (picture != null) {
            Image(picture, null, Modifier.align(Alignment.Center).fillMaxSize(0.5f), contentScale = ContentScale.Fit)
        } else {
            TvIcon(glyph, Modifier.align(Alignment.TopStart).padding(14.dp).size(24.dp), color = if (focused) CathodeColors.Ivory else CathodeColors.IvoryDim)
        }
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
                .padding(horizontal = 14.dp).padding(top = 16.dp, bottom = 10.dp),
        ) {
            Label(title, style = CathodeType.Strong, maxLines = if (detail == null) 2 else 1)
            if (detail != null) Label(detail, style = CathodeType.Caption, color = CathodeColors.IvoryDim, maxLines = 1)
        }
        if (badge != null) Badge(badge, Modifier.align(Alignment.TopEnd).padding(8.dp))
    }
}

@Composable
internal fun Badge(text: String, modifier: Modifier = Modifier, tone: Color = CathodeColors.Ivory) {
    Label(
        text,
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        style = CathodeType.Overline.copy(fontSize = CathodeType.Caption.fontSize * 0.8f),
        color = tone,
    )
}

/** A line of guidance under a tab's title, or in place of results that are not there yet. */
@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier) {
    Label(text, modifier = modifier.padding(horizontal = 50.dp, vertical = 6.dp), color = CathodeColors.IvoryDim)
}

@Composable
internal fun TabHeading(title: String, note: String?, modifier: Modifier = Modifier) {
    Row(modifier.padding(start = 50.dp, end = 48.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
        Label(title, style = CathodeType.Display.copy(fontSize = CathodeType.Hero.fontSize * 0.7f))
        if (note != null) {
            Spacer(Modifier.width(14.dp))
            Label(note, modifier = Modifier.padding(bottom = 5.dp), style = CathodeType.Caption, color = CathodeColors.IvoryDim)
        }
    }
}


private const val POSTER_PX = 342
