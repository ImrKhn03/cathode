package io.github.imrkhn03.cathode.tv.player

import androidx.annotation.OptIn
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.view.KeyEvent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.ContentFrame
import io.github.imrkhn03.cathode.design.Aurora
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.FocusSurface
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.TvIcon
import io.github.imrkhn03.cathode.design.focusWhenReady
import io.github.imrkhn03.cathode.design.glass
import io.github.imrkhn03.cathode.social.Lyrics
import io.github.imrkhn03.cathode.stick.core.formatPlayTime
import io.github.imrkhn03.cathode.stick.core.playbackSpeedWords

/** Everything the player shows, kept outside Compose so the activity's key handling can change it. */
internal class PlayerUi {
    var title by mutableStateOf<String?>(null)
    var artist by mutableStateOf<String?>(null)
    var artwork by mutableStateOf<ImageBitmap?>(null)
    var playing by mutableStateOf(false)
    var buffering by mutableStateOf(true)
    var positionMs by mutableLongStateOf(0L)
    var previewMs by mutableLongStateOf(0L)
    var bufferedMs by mutableLongStateOf(0L)
    var durationMs by mutableStateOf<Long?>(null)
    var seeking by mutableStateOf(false)
    var chrome by mutableStateOf(true)
    var peek by mutableStateOf(false)
    var audioOnly by mutableStateOf(false)
    var hasCaptions by mutableStateOf(false)
    var captionsOn by mutableStateOf(true)
    var cues by mutableStateOf("")
    var speed by mutableFloatStateOf(1f)
    var resumedAt by mutableStateOf<Long?>(null)
    var lyrics by mutableStateOf<Lyrics?>(null)
    var error by mutableStateOf<String?>(null)
    var upNext by mutableStateOf<UpNext?>(null)

    fun reset(newTitle: String?) {
        title = newTitle
        artist = null
        artwork = null
        positionMs = 0
        durationMs = null
        resumedAt = null
        lyrics = null
        error = null
        upNext = null
        cues = ""
        speed = 1f
    }
}

internal data class UpNext(val title: String, val secondsLeft: Int)

internal class PlayerActions(
    val playPause: () -> Unit,
    val seekBy: (Long) -> Unit,
    val startOver: () -> Unit,
    val captions: () -> Unit,
    val speed: () -> Unit,
    val showChrome: () -> Unit,
    val seekPreview: (KeyEvent) -> Boolean,
    val close: () -> Unit,
    val playNext: () -> Unit,
    val cancelNext: () -> Unit,
)

@OptIn(UnstableApi::class)
@Composable
internal fun PlayerScreen(player: Player, ui: PlayerUi, actions: PlayerActions) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (ui.audioOnly) {
            Listening(ui)
        } else {
            ContentFrame(player = player, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        Captions(ui, Modifier.align(Alignment.BottomCenter))
        if (ui.buffering && !ui.audioOnly && ui.error == null) Spinner(Modifier.align(Alignment.Center))
        AnimatedVisibility(
            visible = ui.chrome && ui.error == null,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(260)),
        ) { Chrome(ui, actions) }
        AnimatedVisibility(
            visible = ui.peek && !ui.chrome,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(300)),
        ) { Peek(ui) }
        ui.upNext?.let { UpNextCard(it, actions, Modifier.align(Alignment.BottomEnd)) }
        ui.error?.let { Failure(it, actions.close) }
    }
}

/** At the end of an episode: the next one starts by itself after a countdown, unless the viewer says not now. */
@Composable
private fun UpNextCard(next: UpNext, actions: PlayerActions, modifier: Modifier) {
    val now = remember { FocusRequester() }
    LaunchedEffect(Unit) { now.focusWhenReady() }
    Column(
        modifier.padding(end = 48.dp, bottom = 170.dp).width(380.dp).glass(corner = 22.dp).padding(horizontal = 26.dp, vertical = 22.dp),
    ) {
        Label("UP NEXT", style = CathodeType.Overline, color = CathodeColors.Phosphor)
        Spacer(Modifier.height(8.dp))
        Label(next.title, style = CathodeType.Title, maxLines = 2)
        Spacer(Modifier.height(4.dp))
        Label("Starts in ${next.secondsLeft} s", style = CathodeType.Caption, color = CathodeColors.IvoryDim)
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Pill("Play now", "", Modifier.focusRequester(now), onClick = actions.playNext)
            Pill("Not now", "", onClick = actions.cancelNext)
        }
    }
}

@Composable
private fun Chrome(ui: PlayerUi, actions: PlayerActions) {
    val start = remember { FocusRequester() }
    val play = remember { FocusRequester() }
    LaunchedEffect(Unit) { (if (ui.resumedAt != null) start else play).focusWhenReady() }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxWidth().height(120.dp)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent))),
        )
        Box(
            Modifier.fillMaxWidth().height(200.dp).align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.86f)))),
        )
        Column(Modifier.padding(horizontal = 48.dp, vertical = 30.dp)) {
            if (!ui.audioOnly) {
                Label(ui.title.orEmpty(), style = CathodeType.Title, maxLines = 1)
                ui.artist?.let { Label(it, style = CathodeType.Caption, color = CathodeColors.IvoryDim, maxLines = 1) }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 48.dp).padding(bottom = 28.dp)) {
            Timeline(ui, actions)
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ui.resumedAt?.let { at ->
                    Pill("Start over", "Picked up at ${formatPlayTime(at)}", Modifier.focusRequester(start), onClick = actions.startOver)
                }
                RoundButton(TvGlyph.REWIND, "Back 10 seconds") { actions.seekBy(-10_000) }
                RoundButton(if (ui.playing) TvGlyph.PAUSE else TvGlyph.PLAY, if (ui.playing) "Pause" else "Play", Modifier.focusRequester(play), big = true, onClick = actions.playPause)
                RoundButton(TvGlyph.FORWARD, "Forward 10 seconds") { actions.seekBy(10_000) }
                Spacer(Modifier.weight(1f))
                if (ui.hasCaptions) {
                    RoundButton(TvGlyph.CAPTIONS, if (ui.captionsOn) "Captions on" else "Captions off", lit = ui.captionsOn, onClick = actions.captions)
                }
                Pill(playbackSpeedWords(ui.speed), "Speed", onClick = actions.speed)
            }
        }
    }
}

@Composable
private fun Timeline(ui: PlayerUi, actions: PlayerActions) {
    var focused by remember { mutableStateOf(false) }
    val duration = ui.durationMs
    val played = if (duration == null) 0f else (ui.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    val buffered = if (duration == null) 0f else (ui.bufferedMs.toFloat() / duration).coerceIn(0f, 1f)
    val thickness by animateFloatAsState(if (focused) 8f else 4f, label = "timeline")
    Column(
        Modifier
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { actions.seekPreview(it.nativeKeyEvent) }
            .focusable(),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(18.dp), contentAlignment = Alignment.CenterStart) {
            val track = Modifier.height(thickness.dp).clip(CircleShape)
            Box(track.fillMaxWidth().background(CathodeColors.IvoryFaint))
            Box(track.fillMaxWidth(buffered).background(Color.White.copy(alpha = 0.22f)))
            Box(track.fillMaxWidth(played).background(if (focused || ui.seeking) CathodeColors.Phosphor else CathodeColors.Ivory))
            if (focused || ui.seeking) {
                Box(
                    Modifier.offset(x = maxWidth * played - 8.dp).size(16.dp).clip(CircleShape)
                        .background(CathodeColors.Ivory).border(3.dp, CathodeColors.Phosphor, CircleShape),
                )
            }
        }
        Row {
            Label(formatPlayTime(ui.positionMs), style = CathodeType.Caption, color = if (ui.seeking) CathodeColors.Phosphor else CathodeColors.Ivory)
            Spacer(Modifier.weight(1f))
            Label(
                duration?.let { "-" + formatPlayTime(it - ui.positionMs) } ?: "Live",
                style = CathodeType.Caption,
                color = CathodeColors.IvoryDim,
            )
        }
    }
}

@Composable
private fun Peek(ui: PlayerUi) {
    val duration = ui.durationMs
    Column(Modifier.fillMaxWidth().padding(horizontal = 48.dp).padding(bottom = 30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Label(
            formatPlayTime(ui.positionMs) + (duration?.let { " / " + formatPlayTime(it) } ?: ""),
            style = CathodeType.Title,
            modifier = Modifier.glass(corner = 14.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Spacer(Modifier.height(10.dp))
        val played = if (duration == null) 0f else (ui.positionMs.toFloat() / duration).coerceIn(0f, 1f)
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(CathodeColors.IvoryFaint)) {
            Box(Modifier.fillMaxWidth(played).height(4.dp).background(CathodeColors.Phosphor))
        }
    }
}

@Composable
private fun RoundButton(
    glyph: TvGlyph,
    description: String,
    modifier: Modifier = Modifier,
    big: Boolean = false,
    lit: Boolean = false,
    onClick: () -> Unit,
) {
    val size = if (big) 56.dp else 44.dp
    FocusSurface(
        onClick = onClick,
        modifier = modifier.size(size).semantics { contentDescription = description },
        shape = CircleShape,
        color = if (lit) CathodeColors.DeepPhosphor else Color.White.copy(alpha = 0.12f),
        focusedColor = CathodeColors.Ivory,
        focusedScale = 1.1f,
    ) { focused ->
        TvIcon(
            glyph,
            Modifier.align(Alignment.Center).size(if (big) 26.dp else 20.dp),
            color = if (focused) CathodeColors.TubeBlack else CathodeColors.Ivory,
        )
    }
}

@Composable
private fun Pill(title: String, detail: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.height(44.dp),
        shape = RoundedCornerShape(22.dp),
        color = Color.White.copy(alpha = 0.12f),
        focusedColor = CathodeColors.Ivory,
    ) { focused ->
        Row(Modifier.align(Alignment.Center).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(title, style = CathodeType.Strong, color = if (focused) CathodeColors.TubeBlack else CathodeColors.Ivory, maxLines = 1)
            if (focused) {
                Spacer(Modifier.width(8.dp))
                Label(detail, style = CathodeType.Caption, color = CathodeColors.TubeBlack.copy(alpha = 0.7f), maxLines = 1)
            }
        }
    }
}

@Composable
private fun Captions(ui: PlayerUi, modifier: Modifier) {
    if (ui.cues.isBlank()) return
    val lift by animateFloatAsState(if (ui.chrome) 150f else 40f, label = "captions")
    Label(
        ui.cues,
        style = CathodeType.Title,
        align = TextAlign.Center,
        modifier = modifier
            .padding(bottom = lift.dp, start = 80.dp, end = 80.dp)
            .background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(6.dp))
            .padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

/** Music has no picture, so the screen becomes the record sleeve, the title and the line being sung. */
@Composable
private fun Listening(ui: PlayerUi) {
    Box(Modifier.fillMaxSize()) {
        Aurora(CathodeColors.DeepPhosphor, Modifier.fillMaxSize(), strength = 0.8f)
        Row(
            Modifier.fillMaxSize().padding(horizontal = 72.dp).padding(bottom = 120.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(220.dp).clip(RoundedCornerShape(18.dp)).background(CathodeColors.Glass),
                contentAlignment = Alignment.Center,
            ) {
                val art = ui.artwork
                if (art != null) {
                    Image(art, ui.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    TvIcon(TvGlyph.NOTE, Modifier.size(72.dp), color = CathodeColors.IvoryDim)
                }
            }
            Spacer(Modifier.width(40.dp))
            Column(Modifier.weight(1f)) {
                Label("NOW PLAYING", style = CathodeType.Overline, color = CathodeColors.Phosphor)
                Spacer(Modifier.height(8.dp))
                Label(ui.title.orEmpty(), style = CathodeType.Hero, maxLines = 2)
                ui.artist?.let { Label(it, style = CathodeType.Title, color = CathodeColors.IvoryDim, maxLines = 1) }
                ui.lyrics?.let { lyrics ->
                    Spacer(Modifier.height(26.dp))
                    LyricLines(lyrics, ui.positionMs)
                }
            }
        }
    }
}

@Composable
private fun LyricLines(lyrics: Lyrics, positionMs: Long) {
    val index = lyrics.indexAt(positionMs)
    AnimatedContent(
        targetState = index,
        transitionSpec = {
            (slideInVertically { it / 2 } + fadeIn(tween(260))) togetherWith (slideOutVertically { -it / 2 } + fadeOut(tween(200)))
        },
        label = "lyrics",
    ) { at ->
        Column {
            Label(lyrics.lines.getOrNull(at)?.text ?: "♪", style = CathodeType.Title, maxLines = 2)
            Spacer(Modifier.height(6.dp))
            Label(lyrics.lines.getOrNull(at + 1)?.text.orEmpty(), style = CathodeType.Body, color = CathodeColors.IvoryDim, maxLines = 2)
        }
    }
}

@Composable
private fun Spinner(modifier: Modifier) {
    val turn by rememberInfiniteTransition(label = "spinner").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "turn",
    )
    Canvas(modifier.size(46.dp)) {
        val width = 3.dp.toPx()
        drawCircle(CathodeColors.IvoryFaint, style = Stroke(width))
        drawArc(CathodeColors.Ivory, startAngle = turn, sweepAngle = 90f, useCenter = false, style = Stroke(width, cap = StrokeCap.Round))
    }
}

@Composable
private fun Failure(message: String, close: () -> Unit) {
    val back = remember { FocusRequester() }
    LaunchedEffect(Unit) { back.focusWhenReady() }
    Box(Modifier.fillMaxSize().background(CathodeColors.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(440.dp).glass(corner = 24.dp).padding(horizontal = 36.dp, vertical = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TvIcon(TvGlyph.ALERT, Modifier.size(34.dp), color = CathodeColors.Amber)
            Spacer(Modifier.height(14.dp))
            Label("Can't play this", style = CathodeType.Title)
            Spacer(Modifier.height(8.dp))
            Label(message, color = CathodeColors.IvoryDim, align = TextAlign.Center)
            Spacer(Modifier.height(22.dp))
            Pill("Back", "", Modifier.focusRequester(back), onClick = close)
        }
    }
}
