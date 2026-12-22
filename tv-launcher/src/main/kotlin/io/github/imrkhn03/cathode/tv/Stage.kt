@file:OptIn(ExperimentalFoundationApi::class)

package io.github.imrkhn03.cathode.tv

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.protocol.AppEntry
import kotlinx.coroutines.delay

/** What the screen as a whole knows about the thing in focus: its colour lights the backdrop. */
internal class Stage {
    var tint by mutableStateOf(CathodeColors.DeepPhosphor)
    var app by mutableStateOf<AppEntry?>(null)
}

internal val LocalStage = staticCompositionLocalOf { Stage() }
internal val LocalCalm = staticCompositionLocalOf { false }

/** Scrolls so the focused item rests a fixed way along the list instead of hugging the far edge. */
internal fun pivot(fraction: Float): BringIntoViewSpec = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val wanted = fraction * containerSize
        val overflows = size <= containerSize && containerSize - wanted < size
        return offset - if (overflows) containerSize - size else wanted
    }
}

internal val RowPivot = pivot(0.05f)
internal val ShelfPivot = pivot(0.13f)
internal val GridPivot = pivot(0.3f)

/** Softens the top edge of a list once something has scrolled under the top bar. */
@Composable
internal fun Modifier.fadeTop(scrolled: Boolean, height: Dp = 64.dp): Modifier {
    val depth by animateFloatAsState(if (scrolled) 1f else 0f, label = "top fade")
    if (depth == 0f) return this
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 1f - depth), Color.Black),
                    endY = height.toPx(),
                ),
                blendMode = BlendMode.DstIn,
            )
        }
}

@Composable
internal fun Modifier.entrance(index: Int): Modifier {
    if (LocalCalm.current) return this
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(index.coerceAtMost(MAX_STAGGER) * STAGGER_MS)
        shown.animateTo(1f, tween(ENTRANCE_MS, easing = LinearOutSlowInEasing))
    }
    return graphicsLayer {
        alpha = shown.value
        translationY = (1f - shown.value) * 22.dp.toPx()
    }
}

/** A glow reads best a little lighter than the brand colour it comes from. */
internal fun glowOf(tint: Color): Color = lerp(tint, Color.White, 0.3f)

private const val MAX_STAGGER = 5
private const val STAGGER_MS = 60L
private const val ENTRANCE_MS = 460
