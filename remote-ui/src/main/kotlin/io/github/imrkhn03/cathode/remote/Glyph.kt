package io.github.imrkhn03.cathode.remote

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class Glyph {
    UP, DOWN, LEFT, RIGHT, BACK, HOME, RECENTS, VOLUME_UP, VOLUME_DOWN, MUTE, PLAY_PAUSE, REWIND, FORWARD, POWER,
    KEYBOARD, APPS, PAD, BACKSPACE, ENTER, CLOSE, PREVIOUS, NEXT, MORE, PLAYING, MIC, SETTINGS, SPARK,
}

/** The remote's icons, drawn on a 24-unit grid so they stay crisp at any size. */
@Composable
fun GlyphIcon(glyph: Glyph, modifier: Modifier = Modifier, color: Color = LocalContentColor.current) {
    Canvas(modifier.size(24.dp)) { Pen(this, color).draw(glyph) }
}

private class Pen(private val scope: DrawScope, private val color: Color) {
    private val unit = scope.size.minDimension / 24f
    private val stroke = Stroke(width = 2f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)

    private fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
        scope.drawLine(color, Offset(x1 * unit, y1 * unit), Offset(x2 * unit, y2 * unit), 2f * unit, StrokeCap.Round)
    }

    private fun shape(vararg points: Float, filled: Boolean, closed: Boolean = true) {
        val path = Path().apply {
            moveTo(points[0] * unit, points[1] * unit)
            for (index in 2 until points.size step 2) lineTo(points[index] * unit, points[index + 1] * unit)
            if (closed) close()
        }
        scope.drawPath(path, color, style = if (filled) Fill else stroke)
    }

    private fun box(x: Float, y: Float, width: Float, height: Float, radius: Float, filled: Boolean) {
        scope.drawRoundRect(
            color = color,
            topLeft = Offset(x * unit, y * unit),
            size = Size(width * unit, height * unit),
            cornerRadius = CornerRadius(radius * unit),
            style = if (filled) Fill else stroke,
        )
    }

    private fun speaker() = shape(3f, 9.5f, 7f, 9.5f, 11.5f, 5.5f, 11.5f, 18.5f, 7f, 14.5f, 3f, 14.5f, filled = true)

    fun draw(glyph: Glyph) {
        when (glyph) {
            Glyph.UP -> shape(6f, 15f, 12f, 9f, 18f, 15f, filled = false, closed = false)
            Glyph.DOWN -> shape(6f, 9f, 12f, 15f, 18f, 9f, filled = false, closed = false)
            Glyph.LEFT -> shape(15f, 6f, 9f, 12f, 15f, 18f, filled = false, closed = false)
            Glyph.RIGHT -> shape(9f, 6f, 15f, 12f, 9f, 18f, filled = false, closed = false)
            Glyph.BACK -> {
                shape(11f, 6f, 5f, 12f, 11f, 18f, filled = false, closed = false)
                line(5f, 12f, 19f, 12f)
            }
            Glyph.HOME -> {
                shape(4f, 11.5f, 12f, 4.5f, 20f, 11.5f, filled = false, closed = false)
                shape(6.5f, 10f, 6.5f, 19f, 17.5f, 19f, 17.5f, 10f, filled = false, closed = false)
            }
            Glyph.RECENTS -> box(5f, 5f, 14f, 14f, 2.5f, filled = false)
            Glyph.VOLUME_UP -> {
                speaker()
                line(15.5f, 12f, 21.5f, 12f)
                line(18.5f, 9f, 18.5f, 15f)
            }
            Glyph.VOLUME_DOWN -> {
                speaker()
                line(15.5f, 12f, 21.5f, 12f)
            }
            Glyph.MUTE -> {
                speaker()
                line(15.5f, 9f, 21.5f, 15f)
                line(21.5f, 9f, 15.5f, 15f)
            }
            Glyph.PLAY_PAUSE -> {
                shape(4f, 6f, 12f, 12f, 4f, 18f, filled = true)
                line(15.5f, 6.5f, 15.5f, 17.5f)
                line(20f, 6.5f, 20f, 17.5f)
            }
            Glyph.REWIND -> {
                shape(12f, 6f, 4f, 12f, 12f, 18f, filled = true)
                shape(20f, 6f, 12f, 12f, 20f, 18f, filled = true)
            }
            Glyph.FORWARD -> {
                shape(4f, 6f, 12f, 12f, 4f, 18f, filled = true)
                shape(12f, 6f, 20f, 12f, 12f, 18f, filled = true)
            }
            Glyph.POWER -> {
                scope.drawArc(
                    color = color,
                    startAngle = -60f,
                    sweepAngle = 300f,
                    useCenter = false,
                    topLeft = Offset(5f * unit, 6f * unit),
                    size = Size(14f * unit, 14f * unit),
                    style = stroke,
                )
                line(12f, 3.5f, 12f, 11.5f)
            }
            Glyph.KEYBOARD -> {
                box(3f, 6f, 18f, 12f, 2f, filled = false)
                line(7f, 10f, 7f, 10f)
                line(12f, 10f, 12f, 10f)
                line(17f, 10f, 17f, 10f)
                line(8f, 14.5f, 16f, 14.5f)
            }
            Glyph.APPS -> {
                box(5f, 5f, 6f, 6f, 1.5f, filled = true)
                box(13f, 5f, 6f, 6f, 1.5f, filled = true)
                box(5f, 13f, 6f, 6f, 1.5f, filled = true)
                box(13f, 13f, 6f, 6f, 1.5f, filled = true)
            }
            Glyph.PAD -> {
                scope.drawCircle(color, radius = 8f * unit, style = stroke)
                scope.drawCircle(color, radius = 2.5f * unit)
            }
            Glyph.BACKSPACE -> {
                shape(9f, 6f, 21f, 6f, 21f, 18f, 9f, 18f, 3f, 12f, filled = false)
                line(12.5f, 9.5f, 17.5f, 14.5f)
                line(17.5f, 9.5f, 12.5f, 14.5f)
            }
            Glyph.ENTER -> {
                shape(19f, 6f, 19f, 13f, 6f, 13f, filled = false, closed = false)
                shape(9f, 10f, 6f, 13f, 9f, 16f, filled = false, closed = false)
            }
            Glyph.CLOSE -> {
                line(6f, 6f, 18f, 18f)
                line(18f, 6f, 6f, 18f)
            }
            Glyph.PREVIOUS -> {
                line(6f, 6f, 6f, 18f)
                shape(19f, 6f, 9f, 12f, 19f, 18f, filled = true)
            }
            Glyph.NEXT -> {
                line(18f, 6f, 18f, 18f)
                shape(5f, 6f, 15f, 12f, 5f, 18f, filled = true)
            }
            Glyph.MORE -> {
                scope.drawCircle(color, radius = 1.8f * unit, center = Offset(5f * unit, 12f * unit))
                scope.drawCircle(color, radius = 1.8f * unit, center = Offset(12f * unit, 12f * unit))
                scope.drawCircle(color, radius = 1.8f * unit, center = Offset(19f * unit, 12f * unit))
            }
            Glyph.PLAYING -> {
                box(3f, 5f, 18f, 12f, 2f, filled = false)
                shape(10.5f, 8.5f, 14.5f, 11f, 10.5f, 13.5f, filled = true)
                line(8f, 20f, 16f, 20f)
            }
            Glyph.MIC -> {
                box(9.5f, 3.5f, 5f, 10f, 2.5f, filled = true)
                shape(6f, 11f, 6f, 12f, 8f, 16f, 12f, 17f, 16f, 16f, 18f, 12f, 18f, 11f, filled = false, closed = false)
                line(12f, 17f, 12f, 20.5f)
            }
            Glyph.SPARK -> {
                val path = Path().apply {
                    moveTo(12f * unit, 3f * unit)
                    cubicTo(12.6f * unit, 8.6f * unit, 15.4f * unit, 11.4f * unit, 21f * unit, 12f * unit)
                    cubicTo(15.4f * unit, 12.6f * unit, 12.6f * unit, 15.4f * unit, 12f * unit, 21f * unit)
                    cubicTo(11.4f * unit, 15.4f * unit, 8.6f * unit, 12.6f * unit, 3f * unit, 12f * unit)
                    cubicTo(8.6f * unit, 11.4f * unit, 11.4f * unit, 8.6f * unit, 12f * unit, 3f * unit)
                    close()
                }
                scope.drawPath(path, color, style = Fill)
            }
            Glyph.SETTINGS -> {
                scope.drawCircle(color, radius = 5.5f * unit, style = stroke)
                scope.drawCircle(color, radius = 1.75f * unit)
                for (tooth in 0 until GEAR_TEETH) {
                    val angle = tooth * 2 * PI / GEAR_TEETH
                    val across = cos(angle).toFloat()
                    val down = sin(angle).toFloat()
                    line(12f + 7.5f * across, 12f + 7.5f * down, 12f + 9.5f * across, 12f + 9.5f * down)
                }
            }
        }
    }
}

private const val GEAR_TEETH = 8
