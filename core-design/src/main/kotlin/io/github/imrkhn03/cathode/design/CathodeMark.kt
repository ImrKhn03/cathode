package io.github.imrkhn03.cathode.design

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser

private const val VIEW_WIDTH = 120f
private const val VIEW_HEIGHT = 96f
private const val TUBE = "M22 8C45 4 75 4 98 8C106 9.4 110.6 14 112 22C115 38 115 58 112 74C110.6 82 106 86.6 98 88" +
    "C75 92 45 92 22 88C14 86.6 9.4 82 8 74C5 58 5 38 8 22C9.4 14 14 9.4 22 8Z"
private const val GLOW = "M26 48Q60 37 94 48Q60 59 26 48Z"
private const val LINE = "M22 48Q60 42.4 98 48Q60 53.6 22 48Z"
private const val CORE = "M40 48Q60 46.2 80 48Q60 49.8 40 48Z"

private fun path(data: String): Path = PathParser().parsePathString(data).toPath()

/**
 * The Cathode mark: a tube face with one lit scan line. [lit] runs from 0 (dark tube) to 1 (line fully
 * drawn), which is what the wake animation plays. Keep the box at 5:4.
 */
@Composable
fun CathodeMark(modifier: Modifier = Modifier, lit: Float = 1f, tube: Color = CathodeColors.Ivory) {
    val tubePath = remember { path(TUBE) }
    val glowPath = remember { path(GLOW) }
    val linePath = remember { path(LINE) }
    val corePath = remember { path(CORE) }
    Canvas(modifier) {
        scale(size.width / VIEW_WIDTH, size.height / VIEW_HEIGHT, pivot = Offset.Zero) {
            drawPath(tubePath, tube, style = Stroke(width = 5f, join = StrokeJoin.Round))
            if (lit <= 0f) return@scale
            scale(scaleX = lit, scaleY = 1f, pivot = Offset(VIEW_WIDTH / 2, VIEW_HEIGHT / 2)) {
                drawPath(
                    glowPath,
                    Brush.radialGradient(
                        listOf(CathodeColors.Phosphor.copy(alpha = 0.55f * lit), Color.Transparent),
                        center = Offset(VIEW_WIDTH / 2, VIEW_HEIGHT / 2),
                        radius = 38f,
                    ),
                )
                drawPath(linePath, CathodeColors.Phosphor)
                drawPath(corePath, Color.White.copy(alpha = lit))
            }
        }
    }
}
