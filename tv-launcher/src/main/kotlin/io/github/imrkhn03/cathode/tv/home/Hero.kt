package io.github.imrkhn03.cathode.tv.home

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.FocusCard
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.TvIcon
import io.github.imrkhn03.cathode.tv.LocalCalm
import io.github.imrkhn03.cathode.tv.LocalStage
import io.github.imrkhn03.cathode.tv.art.paintField
import io.github.imrkhn03.cathode.tv.glowOf
import kotlinx.coroutines.delay

/** One thing the banner at the top of Home can offer. [framed] pictures are artwork; the rest are app icons. */
internal class HeroSlide(
    val key: String,
    val overline: String,
    val title: String,
    val line: String,
    val tint: Color,
    val picture: ImageBitmap?,
    val wash: ImageBitmap?,
    val framed: Boolean,
    val action: String,
    val open: () -> Unit,
)

@Composable
internal fun Hero(slides: List<HeroSlide>, modifier: Modifier = Modifier) {
    if (slides.isEmpty()) return
    var turn by rememberSaveable { mutableIntStateOf(0) }
    var focused by remember { mutableStateOf(false) }
    val index = turn.mod(slides.size)
    val slide = slides[index]
    val stage = LocalStage.current
    val calm = LocalCalm.current
    LaunchedEffect(slides.size, focused, calm) {
        if (slides.size < 2 || calm) return@LaunchedEffect
        while (true) {
            delay(if (focused) FOCUSED_TURN_MS else TURN_MS)
            turn++
        }
    }
    LaunchedEffect(slide.key, focused) {
        if (focused) stage.tint = slide.tint
    }
    FocusCard(
        onClick = slide.open,
        modifier = modifier
            .fillMaxWidth()
            .height(258.dp)
            .onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown || slides.size < 2) return@onPreviewKeyEvent false
                when (it.key) {
                    Key.DirectionRight -> turn++
                    Key.DirectionLeft -> turn--
                    else -> return@onPreviewKeyEvent false
                }
                true
            },
        corner = 26.dp,
        glow = glowOf(slide.tint),
        focusedScale = 1.018f,
        calm = calm,
        onFocus = { focused = it },
    ) { lit ->
        Crossfade(slide, animationSpec = tween(if (calm) 0 else FADE_MS), label = "hero") { shown ->
            HeroFace(shown, lit)
        }
        if (slides.size > 1) {
            Row(
                Modifier.align(Alignment.BottomEnd).padding(end = 30.dp, bottom = 22.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                slides.indices.forEach { Dot(active = it == index) }
            }
        }
    }
}

@Composable
private fun HeroFace(slide: HeroSlide, lit: Boolean) {
    Box(
        Modifier.fillMaxSize().drawBehind {
            paintField(slide.tint, slide.wash, washAlpha = 0.55f)
            drawRect(
                Brush.horizontalGradient(
                    0f to CathodeColors.TubeBlack.copy(alpha = 0.82f),
                    0.45f to CathodeColors.TubeBlack.copy(alpha = 0.5f),
                    0.8f to Color.Transparent,
                ),
            )
        },
    ) {
        Box(Modifier.fillMaxSize().drawBehind { scanlines() })
        slide.picture?.let { picture ->
            if (slide.framed) {
                Image(
                    picture,
                    null,
                    Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 64.dp)
                        .size(174.dp)
                        .drawBehind { dropShadow() }
                        .clip(RoundedCornerShape(16.dp)),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Box(Modifier.align(Alignment.CenterEnd).padding(end = 70.dp).size(190.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.fillMaxSize().drawBehind { rings() })
                    Image(picture, null, Modifier.size(124.dp).drawBehind { dropShadow() })
                }
            }
        }
        Column(Modifier.align(Alignment.CenterStart).padding(start = 38.dp).width(480.dp)) {
            Label(slide.overline, style = CathodeType.Overline, color = CathodeColors.Phosphor)
            Spacer(Modifier.height(10.dp))
            Label(slide.title, style = CathodeType.Hero.copy(fontSize = 46.sp, lineHeight = 50.sp), maxLines = 2)
            Spacer(Modifier.height(8.dp))
            Label(slide.line, color = CathodeColors.Ivory.copy(alpha = 0.78f), maxLines = 2)
            Spacer(Modifier.height(20.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (lit) CathodeColors.Ivory else Color.White.copy(alpha = 0.14f))
                    .padding(start = 14.dp, end = 18.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TvIcon(TvGlyph.PLAY, Modifier.size(14.dp), color = if (lit) CathodeColors.TubeBlack else CathodeColors.Ivory)
                Label(
                    slide.action,
                    style = CathodeType.Strong,
                    color = if (lit) CathodeColors.TubeBlack else CathodeColors.Ivory,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Faint horizontal lines across the banner: the one place the picture admits it is a tube. */
private fun DrawScope.scanlines() {
    val gap = 3.dp.toPx()
    var y = 0f
    while (y < size.height) {
        drawLine(Color.White.copy(alpha = 0.035f), Offset(0f, y), Offset(size.width, y), 1f)
        y += gap
    }
}

private fun DrawScope.rings() {
    val reach = size.minDimension / 2f
    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.26f), Color.Transparent), radius = reach * 1.5f), radius = reach * 1.5f)
    for (ring in 1..3) {
        drawCircle(
            Color.White.copy(alpha = 0.22f / ring),
            radius = reach * (0.62f + ring * 0.2f),
            style = Stroke(1.dp.toPx()),
        )
    }
}

private fun DrawScope.dropShadow() {
    val spread = size.minDimension * 0.72f
    drawCircle(
        Brush.radialGradient(
            listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent),
            center = center + Offset(0f, size.height * 0.12f),
            radius = spread,
        ),
        radius = spread,
        center = center + Offset(0f, size.height * 0.12f),
    )
}

@Composable
private fun Dot(active: Boolean) {
    val width by animateDpAsState(if (active) 18.dp else 6.dp, label = "dot")
    Box(
        Modifier
            .size(width = width, height = 6.dp)
            .clip(RoundedCornerShape(50))
            .background(if (active) CathodeColors.Ivory else Color.White.copy(alpha = 0.3f)),
    )
}

private const val TURN_MS = 8_000L
private const val FOCUSED_TURN_MS = 14_000L
private const val FADE_MS = 700
