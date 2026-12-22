package io.github.imrkhn03.cathode.design

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/**
 * Anything the D-pad can land on that is not a picture: rows, buttons, chips. Focus lifts it on a spring,
 * brightens the fill and outlines it in light; OK on the remote clicks it.
 */
@Composable
fun FocusSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
    color: Color = CathodeColors.Glass,
    focusedColor: Color = lerp(color, CathodeColors.Ivory, 0.16f),
    focusedScale: Float = 1.04f,
    onFocus: (Boolean) -> Unit = {},
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val lift by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium),
        label = "surface lift",
    )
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
            }
            .clip(shape)
            .background(lerp(color, focusedColor, lift.coerceIn(0f, 1f)))
            .drawWithContent {
                drawContent()
                val outline: Outline = shape.createOutline(size, layoutDirection, this)
                val shown = lift.coerceIn(0f, 1f)
                drawOutline(
                    outline = outline,
                    brush = Brush.linearGradient(
                        listOf(
                            lerp(Color.White.copy(alpha = 0.10f), Color.White, shown),
                            lerp(Color.White.copy(alpha = 0.03f), CathodeColors.Phosphor, shown),
                        ),
                        end = Offset(size.width, size.height),
                    ),
                    style = Stroke((1f + shown).dp.toPx()),
                )
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        content = { content(focused) },
    )
}
