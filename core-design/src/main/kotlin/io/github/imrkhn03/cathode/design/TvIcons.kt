package io.github.imrkhn03.cathode.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp

enum class TvGlyph { SEARCH, GEAR, WIFI, WIFI_OFF, REMOTE, MIC, PERSON, POWER, BLUETOOTH, MOON, TIMER, SPEAKER, MUTED, PLAY, PAUSE, GRID, SUN, CLOSE, CHECK, REWIND, FORWARD, CAPTIONS, GAUGE, NOTE, ALERT, SCREEN, FOLDER, BELL, CAMERA, HAND, SPARK }

/** The TV's icons: one 24-unit grid and one stroke weight, so they sit together as a set. */
@Composable
fun TvIcon(glyph: TvGlyph, modifier: Modifier = Modifier, color: Color = CathodeColors.Ivory) {
    Canvas(modifier.size(20.dp)) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) { draw(glyph, color) }
    }
}

private const val GEAR_TEETH = 8

private val line = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun DrawScope.stroke(color: Color, build: Path.() -> Unit) = drawPath(Path().apply(build), color, style = line)

private fun DrawScope.draw(glyph: TvGlyph, color: Color) {
    when (glyph) {
        TvGlyph.SEARCH -> {
            drawCircle(color, 6.5f, Offset(10.5f, 10.5f), style = line)
            drawLine(color, Offset(15.5f, 15.5f), Offset(20.5f, 20.5f), line.width, StrokeCap.Round)
        }
        TvGlyph.GEAR -> {
            stroke(color) {
                for (tooth in 0 until GEAR_TEETH) {
                    val turn = Math.PI * 2 * tooth / GEAR_TEETH
                    val corners = listOf(-0.30 to 7.2f, -0.17 to 9.8f, 0.17 to 9.8f, 0.30 to 7.2f)
                    for ((index, corner) in corners.withIndex()) {
                        val angle = turn + corner.first
                        val x = 12f + (corner.second * Math.cos(angle)).toFloat()
                        val y = 12f + (corner.second * Math.sin(angle)).toFloat()
                        if (tooth == 0 && index == 0) moveTo(x, y) else lineTo(x, y)
                    }
                }
                close()
            }
            drawCircle(color, 3f, Offset(12f, 12f), style = line)
        }
        TvGlyph.WIFI, TvGlyph.WIFI_OFF -> {
            drawArc(color, 225f, 90f, false, Offset(2f, 6f), Size(20f, 20f), style = line)
            drawArc(color, 225f, 90f, false, Offset(6f, 10f), Size(12f, 12f), style = line)
            drawCircle(color, 1.4f, Offset(12f, 18.5f))
            if (glyph == TvGlyph.WIFI_OFF) drawLine(color, Offset(4f, 4f), Offset(20f, 20f), line.width, StrokeCap.Round)
        }
        TvGlyph.REMOTE -> {
            stroke(color) {
                addRoundRect(RoundRect(8f, 2.5f, 16f, 21.5f, 3f, 3f))
            }
            drawCircle(color, 1.8f, Offset(12f, 8f), style = line)
            drawLine(color, Offset(12f, 14f), Offset(12f, 17f), line.width, StrokeCap.Round)
        }
        TvGlyph.MIC -> {
            stroke(color) { addRoundRect(RoundRect(9f, 3f, 15f, 14f, 3f, 3f)) }
            drawArc(color, 0f, 180f, false, Offset(5.5f, 5f), Size(13f, 13f), style = line)
            drawLine(color, Offset(12f, 18f), Offset(12f, 21f), line.width, StrokeCap.Round)
        }
        TvGlyph.PERSON -> {
            drawCircle(color, 3.6f, Offset(12f, 8.5f), style = line)
            drawArc(color, 180f, 180f, false, Offset(5f, 14f), Size(14f, 12f), style = line)
        }
        TvGlyph.POWER -> {
            drawArc(color, -60f, 300f, false, Offset(4.5f, 5f), Size(15f, 15f), style = line)
            drawLine(color, Offset(12f, 3f), Offset(12f, 11f), line.width, StrokeCap.Round)
        }
        TvGlyph.BLUETOOTH -> stroke(color) {
            moveTo(7f, 8f)
            lineTo(16.5f, 16.5f)
            lineTo(12f, 21f)
            lineTo(12f, 3f)
            lineTo(16.5f, 7.5f)
            lineTo(7f, 16f)
        }
        TvGlyph.MOON -> stroke(color) {
            moveTo(19.5f, 14.5f)
            cubicTo(13f, 16.5f, 7.5f, 11f, 9.5f, 4.5f)
            cubicTo(3f, 7f, 3f, 17f, 10f, 20f)
            cubicTo(14f, 21.5f, 18.5f, 19f, 19.5f, 14.5f)
        }
        TvGlyph.TIMER -> {
            drawCircle(color, 7.5f, Offset(12f, 13.5f), style = line)
            drawLine(color, Offset(12f, 13.5f), Offset(12f, 9.5f), line.width, StrokeCap.Round)
            drawLine(color, Offset(9.5f, 3f), Offset(14.5f, 3f), line.width, StrokeCap.Round)
        }
        TvGlyph.SPEAKER, TvGlyph.MUTED -> {
            stroke(color) {
                moveTo(4f, 9.5f)
                lineTo(8f, 9.5f)
                lineTo(13f, 5.5f)
                lineTo(13f, 18.5f)
                lineTo(8f, 14.5f)
                lineTo(4f, 14.5f)
                close()
            }
            if (glyph == TvGlyph.SPEAKER) {
                drawArc(color, -50f, 100f, false, Offset(11f, 7.5f), Size(9f, 9f), style = line)
            } else {
                drawLine(color, Offset(16.5f, 9.5f), Offset(21f, 14.5f), line.width, StrokeCap.Round)
                drawLine(color, Offset(21f, 9.5f), Offset(16.5f, 14.5f), line.width, StrokeCap.Round)
            }
        }
        TvGlyph.PLAY -> stroke(color) {
            moveTo(8f, 5f)
            lineTo(19f, 12f)
            lineTo(8f, 19f)
            close()
        }
        TvGlyph.PAUSE -> {
            drawLine(color, Offset(9f, 5.5f), Offset(9f, 18.5f), 2.6f, StrokeCap.Round)
            drawLine(color, Offset(15f, 5.5f), Offset(15f, 18.5f), 2.6f, StrokeCap.Round)
        }
        TvGlyph.GRID -> for (x in listOf(4.5f, 13.5f)) for (y in listOf(4.5f, 13.5f)) {
            stroke(color) { addRoundRect(RoundRect(x, y, x + 6f, y + 6f, 1.5f, 1.5f)) }
        }
        TvGlyph.SUN -> {
            drawCircle(color, 4f, Offset(12f, 12f), style = line)
            for (step in 0 until 8) {
                val angle = Math.toRadians(step * 45.0)
                val from = Offset(12f + (7f * Math.cos(angle)).toFloat(), 12f + (7f * Math.sin(angle)).toFloat())
                val to = Offset(12f + (9.5f * Math.cos(angle)).toFloat(), 12f + (9.5f * Math.sin(angle)).toFloat())
                drawLine(color, from, to, line.width, StrokeCap.Round)
            }
        }
        TvGlyph.CLOSE -> {
            drawLine(color, Offset(6f, 6f), Offset(18f, 18f), line.width, StrokeCap.Round)
            drawLine(color, Offset(18f, 6f), Offset(6f, 18f), line.width, StrokeCap.Round)
        }
        TvGlyph.CHECK -> stroke(color) {
            moveTo(5f, 12.5f)
            lineTo(10f, 17.5f)
            lineTo(19f, 7f)
        }
        TvGlyph.REWIND -> turningArrow(color)
        TvGlyph.FORWARD -> scale(-1f, 1f, Offset(12f, 12f)) { turningArrow(color) }
        TvGlyph.CAPTIONS -> {
            stroke(color) { addRoundRect(RoundRect(3f, 5.5f, 21f, 18.5f, 3f, 3f)) }
            drawLine(color, Offset(6.8f, 10.3f), Offset(9.5f, 10.3f), line.width, StrokeCap.Round)
            drawLine(color, Offset(12.8f, 10.3f), Offset(17.2f, 10.3f), line.width, StrokeCap.Round)
            drawLine(color, Offset(6.8f, 13.9f), Offset(13f, 13.9f), line.width, StrokeCap.Round)
            drawLine(color, Offset(16.3f, 13.9f), Offset(17.2f, 13.9f), line.width, StrokeCap.Round)
        }
        TvGlyph.GAUGE -> {
            drawArc(color, 160f, 220f, false, Offset(3.5f, 5f), Size(17f, 17f), style = line)
            drawLine(color, Offset(12f, 13.5f), Offset(15.8f, 9.2f), line.width, StrokeCap.Round)
            drawCircle(color, 1.3f, Offset(12f, 13.5f))
        }
        TvGlyph.NOTE -> {
            stroke(color) {
                moveTo(9.5f, 17f)
                lineTo(9.5f, 5.5f)
                lineTo(18.5f, 3.5f)
                lineTo(18.5f, 15f)
            }
            drawCircle(color, 2.5f, Offset(7f, 17f), style = line)
            drawCircle(color, 2.5f, Offset(16f, 15f), style = line)
        }
        TvGlyph.ALERT -> {
            stroke(color) {
                moveTo(12f, 3.8f)
                lineTo(21.2f, 19.8f)
                lineTo(2.8f, 19.8f)
                close()
            }
            drawLine(color, Offset(12f, 10f), Offset(12f, 14.2f), line.width, StrokeCap.Round)
            drawCircle(color, 1.1f, Offset(12f, 17f))
        }
        TvGlyph.SCREEN -> {
            stroke(color) { addRoundRect(RoundRect(3f, 4.5f, 21f, 16.5f, 2.2f, 2.2f)) }
            drawLine(color, Offset(12f, 16.5f), Offset(12f, 20f), line.width, StrokeCap.Round)
            drawLine(color, Offset(8.5f, 20f), Offset(15.5f, 20f), line.width, StrokeCap.Round)
        }
        TvGlyph.BELL -> {
            stroke(color) {
                moveTo(4.5f, 17f)
                lineTo(19.5f, 17f)
                moveTo(6.5f, 17f)
                cubicTo(7f, 15.2f, 7f, 13.4f, 7f, 10.8f)
                cubicTo(7f, 7.6f, 9.2f, 5.2f, 12f, 5.2f)
                cubicTo(14.8f, 5.2f, 17f, 7.6f, 17f, 10.8f)
                cubicTo(17f, 13.4f, 17f, 15.2f, 17.5f, 17f)
            }
            drawLine(color, Offset(12f, 3f), Offset(12f, 5.2f), line.width, StrokeCap.Round)
            drawArc(color, 0f, 180f, false, Offset(10f, 18.2f), Size(4f, 2.8f), style = line)
        }
        TvGlyph.CAMERA -> {
            stroke(color) { addRoundRect(RoundRect(2.8f, 6.5f, 15.5f, 17.5f, 2.4f, 2.4f)) }
            stroke(color) {
                moveTo(15.5f, 10.4f)
                lineTo(21.2f, 7.4f)
                lineTo(21.2f, 16.6f)
                lineTo(15.5f, 13.6f)
            }
        }
        TvGlyph.SPARK -> stroke(color) {
            moveTo(12f, 3f)
            cubicTo(12.6f, 8.6f, 15.4f, 11.4f, 21f, 12f)
            cubicTo(15.4f, 12.6f, 12.6f, 15.4f, 12f, 21f)
            cubicTo(11.4f, 15.4f, 8.6f, 12.6f, 3f, 12f)
            cubicTo(8.6f, 11.4f, 11.4f, 8.6f, 12f, 3f)
            close()
        }
        TvGlyph.HAND -> stroke(color) {
            moveTo(8f, 13.5f)
            lineTo(8f, 6.2f)
            moveTo(11f, 12f)
            lineTo(11f, 4.2f)
            moveTo(14f, 12f)
            lineTo(14f, 4.8f)
            moveTo(17f, 12.5f)
            lineTo(17f, 7.2f)
            lineTo(17f, 15f)
            cubicTo(17f, 18.6f, 14.8f, 21f, 12f, 21f)
            cubicTo(9.6f, 21f, 8.3f, 19.8f, 7.1f, 18f)
            lineTo(4.6f, 14.2f)
            cubicTo(4.1f, 13.3f, 4.8f, 12.3f, 5.8f, 12.7f)
            lineTo(8f, 14.2f)
        }
        TvGlyph.FOLDER -> stroke(color) {
            moveTo(3f, 18.5f)
            lineTo(3f, 5.5f)
            lineTo(9.5f, 5.5f)
            lineTo(11.5f, 8f)
            lineTo(21f, 8f)
            lineTo(21f, 18.5f)
            close()
        }
    }
}

/** Most of a circle with an arrowhead at the top, pointing back the way a tape rewinds. */
private fun DrawScope.turningArrow(color: Color) {
    drawArc(color, -90f, 290f, false, Offset(4.5f, 5.5f), Size(15f, 15f), style = line)
    stroke(color) {
        moveTo(14.6f, 2.6f)
        lineTo(11.6f, 5.5f)
        lineTo(14.6f, 8.4f)
    }
}
