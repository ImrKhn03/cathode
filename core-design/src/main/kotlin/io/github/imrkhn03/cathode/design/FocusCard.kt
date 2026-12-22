package io.github.imrkhn03.cathode.design

import android.graphics.BlurMaskFilter
import android.graphics.Paint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/**
 * A picture card the D-pad can land on. Focus lifts it on a spring, tips it back slightly, throws a glow
 * in [glow] behind it and runs one sweep of light across the face.
 *
 * Lists clip their children, so a row of these needs content padding of about 24 dp for the glow to show.
 */
@Composable
fun FocusCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    corner: Dp = 12.dp,
    glow: Color = CathodeColors.Phosphor,
    focusedScale: Float = 1.09f,
    calm: Boolean = false,
    onFocus: (Boolean) -> Unit = {},
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val lift by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = if (calm) tween(0) else spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow),
        label = "card lift",
    )
    val sweep = remember { Animatable(1f) }
    val halo = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    LaunchedEffect(focused, calm) {
        if (focused && !calm) {
            sweep.snapTo(0f)
            sweep.animateTo(1f, tween(SWEEP_MS, easing = LinearOutSlowInEasing))
        }
    }
    val shape = RoundedCornerShape(corner)
    Box(
        modifier = modifier
            .zIndex(if (focused) 1f else 0f)
            .onFocusChanged {
                focused = it.isFocused
                onFocus(it.isFocused)
            }
            .graphicsLayer {
                val scale = 1f + (focusedScale - 1f) * lift
                scaleX = scale
                scaleY = scale
                translationY = -3.dp.toPx() * lift
                rotationX = if (calm) 0f else TILT_DEGREES * lift
                cameraDistance = 18f * density
            }
            .drawBehind {
                if (lift < 0.02f) return@drawBehind
                val blur = 18.dp.toPx()
                val radius = corner.toPx()
                halo.color = glow.copy(alpha = 0.68f * lift.coerceIn(0f, 1f)).toArgb()
                if (halo.maskFilter == null) halo.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.drawRoundRect(0f, blur * 0.3f, size.width, size.height + blur * 0.3f, radius, radius, halo)
                }
            }
            .clip(shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .drawWithContent {
                drawContent()
                val radius = CornerRadius(corner.toPx())
                if (sweep.value < 1f) {
                    val band = size.width * 0.35f
                    val x = -band + (size.width + band * 2) * sweep.value
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.22f), Color.Transparent),
                            start = Offset(x - band, 0f),
                            end = Offset(x + band, size.height),
                        ),
                        blendMode = BlendMode.Plus,
                    )
                }
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent), endY = size.height * 0.5f),
                    cornerRadius = radius,
                    style = Stroke(1.dp.toPx()),
                )
                if (lift > 0.02f) {
                    val width = RING.toPx()
                    val inset = width / 2f
                    drawRoundRect(
                        brush = Brush.linearGradient(listOf(Color.White, lerp(glow, Color.White, 0.55f)), end = Offset(size.width, size.height)),
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - width, size.height - width),
                        cornerRadius = CornerRadius((corner.toPx() - inset).coerceAtLeast(0f)),
                        style = Stroke(width),
                        alpha = lift.coerceIn(0f, 1f),
                    )
                }
            },
        content = { content(focused) },
    )
}

private const val SWEEP_MS = 650
private const val TILT_DEGREES = 2.2f

/** Thick enough to find from the sofa, as both Google's and Apple's TV guidance ask of focus. */
private val RING = 3.dp
