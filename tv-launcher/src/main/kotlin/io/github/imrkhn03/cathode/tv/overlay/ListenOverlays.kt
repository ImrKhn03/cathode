package io.github.imrkhn03.cathode.tv.overlay

import androidx.compose.runtime.getValue
import kotlin.math.abs
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.TvIcon
import io.github.imrkhn03.cathode.stick.listen.KaraokeScreen

/** Subtitles as broadcasters set them: white on a dark band, two lines at most, low on the picture. */
@Composable
internal fun CaptionBand(lines: List<String>) {
    Column(
        Modifier
            .widthIn(max = 1100.dp)
            .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(10.dp))
            .padding(horizontal = 22.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (line in lines) {
            Label(line, style = CathodeType.Title.copy(fontSize = 30.sp, lineHeight = 40.sp), color = Color.White, maxLines = 1, align = TextAlign.Center)
        }
    }
}

/**
 * The whole song down the screen, the way a karaoke machine shows it: the line being sung large and lit in the
 * middle, the lines before and after it dimmer above and below, all rolling up as the song moves on.
 */
@Composable
internal fun KaraokeLyrics(screen: KaraokeScreen) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.8f))) {
        Row(
            Modifier.align(Alignment.TopCenter).padding(top = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TvIcon(TvGlyph.MIC, Modifier.size(18.dp), color = if (screen.singing) CathodeColors.Phosphor else CathodeColors.IvoryDim)
            Label(
                listOfNotNull(screen.title, screen.artist).joinToString("  ·  ").ifEmpty { "Karaoke" },
                style = CathodeType.Overline,
                color = CathodeColors.IvoryDim,
                maxLines = 1,
            )
            if (screen.singing) {
                Spacer(Modifier.width(4.dp))
                Spacer(Modifier.size(8.dp).background(CathodeColors.Red, CircleShape))
            }
        }
        if (screen.lines.isEmpty()) {
            Label(
                if (screen.title == null) "Play a song to see its words" else "No timed words found for this song",
                modifier = Modifier.align(Alignment.Center),
                style = CathodeType.Title,
                color = CathodeColors.IvoryDim,
                align = TextAlign.Center,
            )
        } else {
            SongLines(screen, Modifier.fillMaxSize().padding(top = 84.dp, bottom = 36.dp))
        }
    }
}

@Composable
private fun SongLines(screen: KaraokeScreen, modifier: Modifier) {
    val list = rememberLazyListState()
    BoxWithConstraints(modifier.edgeFade()) {
        val half = maxHeight / 2
        val centre = with(LocalDensity.current) { (half - SUNG_LINE_HEIGHT / 2).roundToPx() }
        LaunchedEffect(screen.current, screen.lines) {
            val line = screen.current.coerceAtLeast(0)
            if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) list.scrollToItem(line) else list.animateScrollToItem(line)
        }
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = with(LocalDensity.current) { centre.toDp() }, bottom = half),
            horizontalAlignment = Alignment.CenterHorizontally,
            userScrollEnabled = false,
        ) {
            itemsIndexed(screen.lines) { index, line ->
                val away = abs(index - screen.current)
                val sung = index == screen.current
                val size by animateFloatAsState(if (sung) SUNG_SP else WAITING_SP, tween(LINE_MS), label = "line size")
                val strength by animateFloatAsState(
                    when {
                        sung -> 1f
                        away == 1 -> 0.6f
                        away == 2 -> 0.42f
                        else -> 0.28f
                    },
                    tween(LINE_MS),
                    label = "line strength",
                )
                Label(
                    line.text.ifBlank { "♪" },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 120.dp, vertical = 9.dp),
                    style = CathodeType.Display.copy(
                        fontSize = size.sp,
                        lineHeight = (size * 1.18f).sp,
                        shadow = if (sung) Shadow(CathodeColors.Phosphor.copy(alpha = 0.55f), Offset.Zero, blurRadius = 28f) else null,
                    ),
                    color = CathodeColors.Ivory.copy(alpha = strength),
                    align = TextAlign.Center,
                    maxLines = 2,
                )
            }
        }
    }
}

/** Lines fade in at the bottom of the screen and out at the top, instead of being cut off there. */
private fun Modifier.edgeFade(): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    drawRect(
        Brush.verticalGradient(0f to Color.Transparent, 0.14f to Color.Black, 0.86f to Color.Black, 1f to Color.Transparent),
        blendMode = BlendMode.DstIn,
    )
}

private const val SUNG_SP = 56f
private const val WAITING_SP = 34f
private const val LINE_MS = 320
private val SUNG_LINE_HEIGHT = 84.dp
