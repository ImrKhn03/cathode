package io.github.imrkhn03.cathode.tv.overlay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.TvIcon
import io.github.imrkhn03.cathode.vision.GestureState

/**
 * What the phone's own camera and microphone are doing. Over another app the mark shows for as long as
 * either is open; over the TV's own screens their top bar carries it, so the mark shows only for a hand.
 */
internal data class SensorsInUse(
    val camera: Boolean,
    val microphone: Boolean,
    val gesture: GestureState,
    val launcherInFront: Boolean,
    val palmGestures: Boolean = true,
) {
    val any: Boolean get() = camera || microphone
    val shown: Boolean get() = (any && !launcherInFront) || gesture.hand
}

/**
 * A small mark in the corner whenever the camera or microphone is open, so no one in the room is watched or
 * heard without seeing it. A raised hand grows it into a hint, with a ring that fills as a held palm pauses.
 */
@Composable
internal fun SensorBadge(sensors: SensorsInUse) {
    val hold by animateFloatAsState(sensors.gesture.holdProgress, tween(120), label = "hold")
    Row(
        Modifier.floating(corner = 50.dp, opacity = 0.78f).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(8.dp).background(CathodeColors.Amber, CircleShape))
        if (sensors.camera) TvIcon(TvGlyph.CAMERA, Modifier.size(18.dp), color = CathodeColors.Ivory)
        if (sensors.microphone) TvIcon(TvGlyph.MIC, Modifier.size(18.dp), color = CathodeColors.Ivory)
        AnimatedVisibility(
            sensors.gesture.hand,
            enter = expandHorizontally(tween(220)) + fadeIn(tween(220)),
            exit = shrinkHorizontally(tween(260)) + fadeOut(tween(200)),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(6.dp))
                Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        val ring = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round)
                        drawArc(CathodeColors.Ivory.copy(alpha = 0.18f), 0f, 360f, false, style = ring)
                        drawArc(CathodeColors.Phosphor, -90f, 360f * hold, false, style = ring)
                    }
                    TvIcon(TvGlyph.HAND, Modifier.size(16.dp), color = if (sensors.gesture.pinching) CathodeColors.Phosphor else CathodeColors.Ivory)
                }
                Spacer(Modifier.width(10.dp))
                Label(
                    if (sensors.gesture.pinching || !sensors.palmGestures) "Pinch to point" else "Hold to pause · sweep for next",
                    style = CathodeType.Caption,
                    color = CathodeColors.IvoryDim,
                    maxLines = 1,
                )
            }
        }
    }
}
