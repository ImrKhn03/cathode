package io.github.imrkhn03.cathode.design

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** A frosted panel: a translucent fill that lets the backdrop glow through, with one thin edge of light. */
fun Modifier.glass(corner: Dp = 18.dp, fill: Color = CathodeColors.Glass, opacity: Float = 0.72f): Modifier =
    clip(RoundedCornerShape(corner))
        .background(
            Brush.verticalGradient(
                listOf(fill.copy(alpha = (opacity + 0.08f).coerceAtMost(1f)), fill.copy(alpha = opacity)),
            ),
        )
        .drawWithContent {
            drawContent()
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.03f)),
                ),
                cornerRadius = CornerRadius(corner.toPx()),
                style = Stroke(1.dp.toPx()),
            )
        }
