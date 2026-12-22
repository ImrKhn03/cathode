package io.github.imrkhn03.cathode.tv.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.stick.core.FocusBox
import kotlinx.coroutines.launch

/**
 * The selection ring Cathode draws over other apps, which mostly show nothing of their own when the arrows move
 * through them. It glides from item to item, and jumps instead when it has been away.
 */
@Composable
internal fun FocusRing(box: FocusBox?) {
    var last by remember { mutableStateOf(box) }
    if (box != null) last = box
    val target = last ?: return
    val shown by animateFloatAsState(if (box != null) 1f else 0f, tween(if (box != null) APPEAR_MS else LEAVE_MS), label = "ring")
    val left = remember { Animatable(target.left.toFloat()) }
    val top = remember { Animatable(target.top.toFloat()) }
    val right = remember { Animatable(target.right.toFloat()) }
    val bottom = remember { Animatable(target.bottom.toFloat()) }
    LaunchedEffect(target) {
        val jump = shown < 0.05f
        for ((edge, to) in listOf(left to target.left, top to target.top, right to target.right, bottom to target.bottom)) {
            launch { if (jump) edge.snapTo(to.toFloat()) else edge.animateTo(to.toFloat(), GLIDE) }
        }
    }
    if (shown <= 0.01f) return
    Canvas(Modifier.fillMaxSize()) {
        val around = Rect(left.value, top.value, right.value, bottom.value).inflate(GAP.toPx())
        val corner = CORNER.toPx()
        band(around, corner, HALO, CathodeColors.Phosphor.copy(alpha = 0.16f * shown))
        band(around, corner, EDGE, Color.Black.copy(alpha = 0.55f * shown))
        drawRoundRect(
            brush = Brush.linearGradient(listOf(Color.White, CathodeColors.Phosphor), around.topLeft, around.bottomRight),
            topLeft = around.topLeft,
            size = around.size,
            cornerRadius = CornerRadius(corner),
            style = Stroke(RING.toPx()),
            alpha = shown,
        )
    }
}

/** A stroke centred on the ring's line: wide and faint for the glow, narrow and dark for an edge that reads on white. */
private fun DrawScope.band(around: Rect, corner: Float, width: Dp, color: Color) {
    drawRoundRect(color, around.topLeft, Size(around.width, around.height), CornerRadius(corner), Stroke(width.toPx()))
}

private val GLIDE = spring<Float>(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)
private const val APPEAR_MS = 140
private const val LEAVE_MS = 260
private val GAP = 4.dp
private val CORNER = 10.dp
private val RING = 3.dp
private val EDGE = 6.dp
private val HALO = 12.dp
