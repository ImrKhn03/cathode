package io.github.imrkhn03.cathode.tv.overlay

import android.graphics.BlurMaskFilter
import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.automation.Toast
import io.github.imrkhn03.cathode.automation.ToastOrigin
import io.github.imrkhn03.cathode.automation.ToastPriority
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.TvIcon
import io.github.imrkhn03.cathode.design.glass
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.percentOf
import io.github.imrkhn03.cathode.stick.input.PointerController
import io.github.imrkhn03.cathode.stick.overlay.VolumeLevel
import io.github.imrkhn03.cathode.tv.PairingOverlay
import io.github.imrkhn03.cathode.vision.GestureState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
internal fun OverlayContent(stick: StickRuntime) {
    val selected by stick.focus.shown.collectAsState()
    val volume by stick.osd.volume.collectAsState()
    val request by stick.pairing.request.collectAsState()
    val toast by stick.features.toasts.current.collectAsState()
    val card by OverlayCards.card.collectAsState()
    val captions by stick.features.captions.lines.collectAsState()
    val karaoke by stick.features.karaoke.shown.collectAsState()
    val doorbell by stick.features.home.doorbell.collectAsState()
    val sensors by remember(stick) { sensorsInUse(stick) }.collectAsState(SensorsInUse(false, false, GestureState(), launcherInFront = false))
    val launcherInFront by produceState(stick.launcher.inFront, request != null) {
        while (request != null) {
            value = stick.launcher.inFront
            delay(FRONT_POLL_MS)
        }
    }

    Box(Modifier.fillMaxSize()) {
        FocusRing(selected)
        Kept(karaoke, enter = fadeIn(tween(320)), exit = fadeOut(tween(320)), modifier = Modifier.fillMaxSize()) { KaraokeLyrics(it) }
        Kept(
            captions.takeIf { it.isNotEmpty() && karaoke == null },
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(300)),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp),
        ) { CaptionBand(it) }
        Kept(request.takeUnless { launcherInFront }, fadeIn(tween(220)), fadeOut(tween(260))) { PairingOverlay(it) }
        Kept(
            volume,
            enter = slideInVertically(soft()) { -it * 2 } + fadeIn(tween(160)),
            exit = slideOutVertically(tween(260)) { -it * 2 } + fadeOut(tween(220)),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 30.dp),
        ) { VolumePill(it) }
        Kept(
            doorbell?.takeIf { it.snapshotUrl != null },
            enter = slideInHorizontally(soft()) { it / 2 } + scaleIn(soft(), initialScale = 0.94f) + fadeIn(tween(220)),
            exit = slideOutHorizontally(tween(280)) { it / 2 } + fadeOut(tween(240)),
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 30.dp, end = 36.dp),
        ) { DoorbellPopup(stick, it) }
        Kept(
            toast,
            enter = slideInHorizontally(soft()) { it / 2 } + fadeIn(tween(200)),
            exit = slideOutHorizontally(tween(260)) { it / 2 } + fadeOut(tween(220)),
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 30.dp, end = 36.dp),
        ) { ToastCard(it) }
        Kept(
            card,
            enter = slideInVertically(soft()) { it / 2 } + scaleIn(soft(), initialScale = 0.94f) + fadeIn(tween(200)),
            exit = slideOutVertically(tween(260)) { it / 2 } + scaleOut(tween(260), targetScale = 0.96f) + fadeOut(tween(220)),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 38.dp),
        ) { VoiceCard(it) }
        Kept(
            sensors.takeIf { it.shown },
            enter = fadeIn(tween(240)),
            exit = fadeOut(tween(300)),
            modifier = Modifier.align(Alignment.TopStart).padding(top = 30.dp, start = 36.dp),
        ) { SensorBadge(it) }
        Pointer(stick.pointer)
    }
}

internal fun sensorsInUse(stick: StickRuntime): Flow<SensorsInUse> {
    val features = stick.features
    val camera = combine(features.camera.status, features.camera.settings) { status, settings -> status.running to settings.gestures }
    return combine(camera, features.voice.wake.wake, features.camera.gesture, stick.launcher.showing) { (running, palms), wake, gesture, front ->
        SensorsInUse(camera = running, microphone = wake.micOpen, gesture = gesture, launcherInFront = front, palmGestures = palms)
    }.distinctUntilChanged()
}

/** Keeps drawing the last value while it animates away, so a pill does not empty before it has left. */
@Composable
private fun <T : Any> Kept(
    value: T?,
    enter: EnterTransition,
    exit: ExitTransition,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    val last = remember { arrayOfNulls<Any>(1) }
    if (value != null) last[0] = value
    AnimatedVisibility(value != null, modifier, enter, exit) {
        @Suppress("UNCHECKED_CAST")
        (value ?: last[0] as T?)?.let { content(it) }
    }
}

@Composable
private fun VolumePill(volume: VolumeLevel) {
    val percent = percentOf(volume.level, volume.max)
    val filled by animateFloatAsState(
        targetValue = if (volume.max > 0) volume.level.toFloat() / volume.max else 0f,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
        label = "volume",
    )
    val silent = volume.muted || volume.level == 0
    Row(
        Modifier.floating(corner = 50.dp).padding(start = 18.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvIcon(
            if (silent) TvGlyph.MUTED else TvGlyph.SPEAKER,
            Modifier.size(22.dp),
            color = if (volume.muted) CathodeColors.Amber else CathodeColors.Ivory,
        )
        Spacer(Modifier.width(14.dp))
        Meter(filled, lit = !volume.muted, modifier = Modifier.width(220.dp))
        Spacer(Modifier.width(14.dp))
        val boosted = volume.boostDb > 0 && !volume.muted
        Label(
            when {
                volume.muted -> "Muted"
                boosted -> "Max +${volume.boostDb} dB"
                else -> "$percent"
            },
            modifier = Modifier.width(if (volume.muted) 52.dp else if (boosted) 96.dp else 30.dp),
            style = CathodeType.Strong,
            color = if (volume.muted) CathodeColors.Amber else if (boosted) CathodeColors.Phosphor else CathodeColors.Ivory,
            maxLines = 1,
            align = TextAlign.End,
        )
    }
}

/** A level bar: a faint track, a lit run and a bright cap where the level stands. */
@Composable
internal fun Meter(filled: Float, lit: Boolean, modifier: Modifier = Modifier, height: Dp = 6.dp) {
    Box(modifier.height(height).clip(CircleShape).background(Color.White.copy(alpha = 0.14f))) {
        Box(
            Modifier
                .fillMaxWidth(filled.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(
                    if (lit) {
                        Brush.horizontalGradient(listOf(CathodeColors.DeepPhosphor, CathodeColors.Phosphor))
                    } else {
                        Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.34f)))
                    },
                    CircleShape,
                ),
        )
    }
}

@Composable
private fun ToastCard(toast: Toast) {
    Row(
        Modifier.widthIn(min = 220.dp, max = 340.dp).floating(corner = 18.dp).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        toastGlyph(toast).let { glyph ->
            Box(
                Modifier.size(38.dp).background(CathodeColors.Phosphor.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                TvIcon(glyph, color = CathodeColors.Phosphor)
            }
        }
        Column(Modifier.weight(1f, fill = false)) {
            Label(toast.title, style = CathodeType.Strong, maxLines = 2)
            toast.body?.let { Label(it, style = CathodeType.Caption, color = CathodeColors.IvoryDim, maxLines = 3) }
        }
    }
}

@Composable
private fun VoiceCard(card: OverlayCard) {
    Row(
        Modifier.widthIn(min = 320.dp, max = 560.dp).floating(corner = 24.dp).padding(horizontal = 22.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
            if (card.live) Ripples()
            Box(
                Modifier.size(44.dp).background(CathodeColors.Phosphor.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                TvIcon(card.glyph, Modifier.size(22.dp), color = CathodeColors.Phosphor)
            }
        }
        Column(Modifier.weight(1f, fill = false)) {
            card.overline?.let {
                Label(it.uppercase(), style = CathodeType.Overline, color = CathodeColors.Phosphor, maxLines = 1)
                Spacer(Modifier.height(4.dp))
            }
            Label(card.title, style = CathodeType.Title, maxLines = 2)
            card.body?.let {
                Spacer(Modifier.height(3.dp))
                Label(it, color = CathodeColors.IvoryDim, maxLines = 3)
            }
        }
    }
}

@Composable
private fun Ripples() {
    val beat by rememberInfiniteTransition(label = "listening").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(RIPPLE_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "ripple",
    )
    Canvas(Modifier.fillMaxSize()) {
        val breath = 0.5f - 0.5f * cos(2 * PI.toFloat() * beat)
        val glow = size.minDimension * (0.62f + 0.06f * breath)
        drawCircle(
            Brush.radialGradient(listOf(CathodeColors.Phosphor.copy(alpha = 0.10f + 0.08f * breath), Color.Transparent), radius = glow),
            radius = glow,
        )
        for (ring in 0 until RIPPLES) {
            val grown = (beat + ring.toFloat() / RIPPLES) % 1f
            drawCircle(
                CathodeColors.Phosphor.copy(alpha = 0.45f * sin(PI.toFloat() * grown)),
                radius = size.minDimension * (0.40f + 0.34f * grown),
                style = Stroke(1.5.dp.toPx()),
            )
        }
    }
}

@Composable
private fun Pointer(pointer: PointerController) {
    val cursor by pointer.cursor.collectAsState()
    val exact by pointer.followsMouse.collectAsState()
    val spot = remember { Animatable(cursor?.let { Offset(it.x, it.y) } ?: Offset(0.5f, 0.5f), Offset.VectorConverter) }
    val shown by animateFloatAsState(
        targetValue = if (cursor != null) 1f else 0f,
        animationSpec = if (cursor != null) spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium) else tween(POINTER_FADE_MS),
        label = "pointer",
    )
    var movedAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(cursor) {
        val target = cursor?.let { Offset(it.x, it.y) } ?: return@LaunchedEffect
        val now = SystemClock.uptimeMillis()
        val sinceLast = now - movedAt
        movedAt = now
        when {
            exact || shown < 0.05f -> spot.snapTo(target)
            // A hand seen by the camera moves the cursor only a few times a second. Travelling to each reading
            // over the time until the next one is due turns those steps into one steady glide.
            sinceLast in SPARSE_MOVES_MS -> spot.animateTo(target, tween(sinceLast.toInt(), easing = LinearEasing))
            else -> spot.animateTo(target, spring(dampingRatio = 1f, stiffness = POINTER_STIFFNESS))
        }
    }
    if (shown <= 0.01f) return
    val shadow = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    Canvas(Modifier.fillMaxSize()) {
        val unit = 1.3.dp.toPx()
        val at = cursor?.takeIf { exact }?.let { Offset(it.x, it.y) } ?: spot.value
        val tip = Offset(at.x * (size.width - 1f), at.y * (size.height - 1f))
        val arrow = arrowPath(unit)
        val rounded = PathEffect.cornerPathEffect(1.6f * unit)
        val opacity = shown.coerceIn(0f, 1f)
        withTransform({
            translate(tip.x, tip.y)
            scale(0.6f + 0.4f * shown, 0.6f + 0.4f * shown, Offset.Zero)
        }) {
            shadow.color = Color.Black.copy(alpha = 0.55f * opacity).toArgb()
            shadow.pathEffect = android.graphics.CornerPathEffect(1.6f * unit)
            if (shadow.maskFilter == null) shadow.maskFilter = BlurMaskFilter(4.dp.toPx(), BlurMaskFilter.Blur.NORMAL)
            translate(1.dp.toPx(), 3.dp.toPx()) {
                drawIntoCanvas { it.nativeCanvas.drawPath(arrow.asAndroidPath(), shadow) }
            }
            drawPath(
                arrow,
                CathodeColors.TubeBlack,
                alpha = opacity,
                style = Stroke(2.6f * unit, join = StrokeJoin.Round, pathEffect = rounded),
            )
            drawPath(arrow, CathodeColors.Ivory, alpha = opacity, style = Stroke(0.2f * unit, pathEffect = rounded))
            drawPath(arrow, CathodeColors.Ivory, alpha = opacity)
        }
    }
}

private fun arrowPath(unit: Float) = Path().apply {
    moveTo(0f, 0f)
    lineTo(0f, 17f * unit)
    lineTo(4.6f * unit, 13f * unit)
    lineTo(7.6f * unit, 19.6f * unit)
    lineTo(10.2f * unit, 18.4f * unit)
    lineTo(7.2f * unit, 12f * unit)
    lineTo(12.8f * unit, 12f * unit)
    close()
}

/** Glass that has to stay readable over any app: nearly opaque, with a soft shadow to lift it off the picture. */
internal fun Modifier.floating(corner: Dp, opacity: Float = 0.9f): Modifier = softShadow(corner).glass(corner = corner, opacity = opacity)

internal fun Modifier.softShadow(corner: Dp, strength: Float = 0.5f): Modifier = drawBehind {
    val blur = 22.dp.toPx()
    val radius = corner.toPx().coerceAtMost(size.minDimension / 2f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.Black.copy(alpha = strength).toArgb()
        maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
    }
    drawIntoCanvas { canvas ->
        canvas.nativeCanvas.drawRoundRect(0f, blur * 0.35f, size.width, size.height + blur * 0.35f, radius, radius, paint)
    }
}

private fun <T> soft() = spring<T>(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow)

private const val FRONT_POLL_MS = 400L
private const val POINTER_FADE_MS = 420
private const val POINTER_STIFFNESS = 3_000f
private val SPARSE_MOVES_MS = 45L..300L
private const val RIPPLE_MS = 2_400
private const val RIPPLES = 3

private fun toastGlyph(toast: Toast): TvGlyph = when {
    toast.priority == ToastPriority.URGENT -> TvGlyph.ALERT
    toast.origin == ToastOrigin.PHONE -> TvGlyph.REMOTE
    else -> TvGlyph.NOTE
}
