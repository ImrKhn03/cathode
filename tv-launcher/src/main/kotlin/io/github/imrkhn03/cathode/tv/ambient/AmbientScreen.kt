package io.github.imrkhn03.cathode.tv.ambient

import androidx.annotation.OptIn
import androidx.compose.runtime.mutableIntStateOf
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.ContentFrame
import io.github.imrkhn03.cathode.design.Aurora
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.TvIcon
import io.github.imrkhn03.cathode.design.glass
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.ambient.AgendaItem
import io.github.imrkhn03.cathode.stick.ambient.Slide
import io.github.imrkhn03.cathode.stick.core.AmbientSettings
import io.github.imrkhn03.cathode.stick.core.AmbientSource
import io.github.imrkhn03.cathode.stick.core.ClockFace
import io.github.imrkhn03.cathode.stick.core.Weather
import io.github.imrkhn03.cathode.stick.core.nightLevel
import io.github.imrkhn03.cathode.stick.core.pixelShift
import io.github.imrkhn03.cathode.stick.core.skyOf
import io.github.imrkhn03.cathode.stick.core.skyWords
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Date
import kotlin.math.roundToInt
import kotlin.random.Random

private const val SHADER = "shader:"
private val SHADER_TINTS = listOf(Color(0xFF0B6E5B), Color(0xFF3B2A7A), Color(0xFF7A2A4F), Color(0xFF1E4D8C), Color(0xFF6B4A12))

private sealed interface Scene {
    data class Picture(val slide: Slide, val image: ImageBitmap) : Scene
    data class Video(val slide: Slide) : Scene
    data class Light(val tint: Color) : Scene
}

@Composable
internal fun AmbientScreen(stick: StickRuntime, lux: () -> Float?, leaving: () -> Boolean) {
    val settings by stick.features.ambientSettings.value.collectAsState()
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1_000L - System.currentTimeMillis() % 1_000L)
            value = System.currentTimeMillis()
        }
    }
    val started = remember { System.currentTimeMillis() }
    val shown by animateFloatAsState(if (leaving()) 0f else 1f, tween(if (leaving()) 260 else 900), label = "ambient")
    val dim by animateFloatAsState(if (settings.nightDimming) nightLevel(lux()) else 0f, tween(4_000), label = "night")

    Box(Modifier.fillMaxSize().background(Color.Black).graphicsLayer { alpha = shown }) {
        Slideshow(stick, settings)
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.7f)),
            ),
        )
        val shift = pixelShift((now - started) / SHIFT_EVERY_MS)
        Box(Modifier.fillMaxSize().offset(shift.x.dp, shift.y.dp).padding(horizontal = 52.dp, vertical = 40.dp)) {
            Information(stick, settings, now, Modifier.align(Alignment.BottomStart))
            NowPlaying(stick, settings, Modifier.align(Alignment.TopEnd))
        }
        if (dim > 0f) {
            Box(Modifier.fillMaxSize().background(Color(0xFF2A1400).copy(alpha = 0.16f * dim)))
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f * dim)))
        }
    }
}

@Composable
private fun Slideshow(stick: StickRuntime, settings: AmbientSettings) {
    val widthPx = with(LocalDensity.current) { 960.dp.roundToPx() }.coerceAtLeast(1280)
    val slides by produceState<List<Slide>?>(null, settings.sources, settings.photoAlbum, settings.webAlbumUrl) {
        value = gather(stick, settings)
    }
    var scene by remember { mutableStateOf<Scene?>(null) }
    var advance by remember { mutableIntStateOf(0) }
    LaunchedEffect(slides, advance) {
        val list = slides ?: return@LaunchedEffect
        val order = list.indices.shuffled(Random(System.nanoTime()))
        var at = 0
        suspend fun nextScene(): Scene {
            repeat(list.size.coerceAtMost(MAX_MISSES)) {
                val slide = list[order[at % order.size]]
                at++
                load(stick, slide, widthPx)?.let { return it }
            }
            return Scene.Light(SHADER_TINTS[at % SHADER_TINTS.size])
        }
        var coming = async { nextScene() }
        while (true) {
            val next = coming.await()
            scene = next
            if (next is Scene.Video) return@LaunchedEffect
            coming = async { nextScene() }
            delay(settings.slideSeconds * 1_000L)
        }
    }
    Crossfade(scene, animationSpec = tween(1_800), label = "slides") { current ->
        when (current) {
            null -> Aurora(CathodeColors.DeepPhosphor, Modifier.fillMaxSize())
            is Scene.Light -> Aurora(current.tint, Modifier.fillMaxSize(), strength = 1f)
            is Scene.Picture -> Drift(current, settings.slideSeconds)
            is Scene.Video -> AmbientVideo(current.slide.source, maxMs = settings.slideSeconds * 3_000L) { advance++ }
        }
    }
}

/** A slow push in across the slide's time on screen, so a still picture never sits perfectly still. */
@Composable
private fun Drift(scene: Scene.Picture, seconds: Int) {
    var moving by remember { mutableStateOf(false) }
    LaunchedEffect(scene) { moving = true }
    val travel by animateFloatAsState(if (moving) 1f else 0f, tween(seconds * 1_000 + 2_000, easing = LinearEasing), label = "drift")
    val leftward = remember(scene) { Random.nextBoolean() }
    Box(Modifier.fillMaxSize()) {
        Image(
            scene.image,
            scene.slide.title,
            Modifier.fillMaxSize().graphicsLayer {
                val scale = 1.02f + 0.07f * travel
                scaleX = scale
                scaleY = scale
                translationX = (if (leftward) -1 else 1) * size.width * 0.02f * travel
            },
            contentScale = ContentScale.Crop,
        )
        val title = scene.slide.title
        if (title != null || scene.slide.credit != null) {
            Column(Modifier.align(Alignment.BottomEnd).padding(horizontal = 52.dp, vertical = 40.dp).widthIn(max = 320.dp), horizontalAlignment = Alignment.End) {
                title?.let { Label(it, style = CathodeType.Caption, color = CathodeColors.Ivory, maxLines = 2) }
                scene.slide.credit?.let { Label(it, style = CathodeType.Caption, color = CathodeColors.IvoryDim, maxLines = 1) }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun AmbientVideo(url: String, maxMs: Long, onDone: () -> Unit) {
    val context = LocalContext.current
    val player = remember(url) {
        ExoPlayer.Builder(context).build().apply {
            volume = 0f
            setMediaItem(MediaItem.fromUri(url))
            prepare()
            play()
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) onDone()
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) = onDone()
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(player) {
        delay(maxMs)
        onDone()
    }
    ContentFrame(player = player, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
}

/** Pictures are fetched while the slide before them is on screen, so a slow network never holds the show up. */
private suspend fun load(stick: StickRuntime, slide: Slide, widthPx: Int): Scene? = when {
    slide.source.startsWith(SHADER) -> Scene.Light(SHADER_TINTS[slide.source.removePrefix(SHADER).toInt() % SHADER_TINTS.size])
    slide.video -> Scene.Video(slide)
    else -> stick.ambientFeed.picture(slide, widthPx)?.let { Scene.Picture(slide, it.asImageBitmap()) }
}

private suspend fun gather(stick: StickRuntime, settings: AmbientSettings): List<Slide> = withContext(Dispatchers.IO) {
    val feed = stick.ambientFeed
    val lists = settings.sources.map { source ->
        when (source) {
            AmbientSource.SHADER -> SHADER_TINTS.indices.map { Slide("$SHADER$it") }
            AmbientSource.PHOTOS -> feed.photos(settings.photoAlbum)
            AmbientSource.ART -> feed.art(page = Random.nextInt(1, ART_PAGES + 1))
            AmbientSource.WEB_ALBUM -> settings.webAlbumUrl?.let { feed.webAlbum(it) }.orEmpty()
        }
    }
    lists.flatten().ifEmpty { SHADER_TINTS.indices.map { Slide("$SHADER$it") } }
}

@Composable
private fun Information(stick: StickRuntime, settings: AmbientSettings, now: Long, modifier: Modifier) {
    val context = LocalContext.current
    val weather by produceState<Weather?>(null, settings.weather) {
        val place = settings.weather ?: return@produceState
        while (true) {
            stick.ambientFeed.weather(place)?.let { value = it }
            delay(WEATHER_EVERY_MS)
        }
    }
    val agenda by produceState(emptyList<AgendaItem>(), settings.agenda) {
        if (!settings.agenda) return@produceState
        while (true) {
            val start = System.currentTimeMillis()
            value = stick.ambientFeed.agenda(start, endOfTomorrow(start))
            delay(AGENDA_EVERY_MS)
        }
    }
    val date = Date(now)
    Column(modifier) {
        when (settings.clock) {
            ClockFace.LARGE -> {
                Label(DateFormat.getTimeFormat(context).format(date), style = CathodeType.Clock)
                Label(DateFormat.format("EEEE, d MMMM", date).toString(), style = CathodeType.Title, color = CathodeColors.IvoryDim)
            }
            ClockFace.MINIMAL -> Label(DateFormat.getTimeFormat(context).format(date), style = CathodeType.Display)
            ClockFace.OFF -> Unit
        }
        weather?.let { current ->
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvIcon(TvGlyph.SUN, Modifier.size(18.dp), color = CathodeColors.Amber)
                Spacer(Modifier.width(8.dp))
                val high = current.highC
                val low = current.lowC
                val range = if (high != null && low != null) "  ·  ${high.roundToInt()}° / ${low.roundToInt()}°" else ""
                Label(
                    "${current.temperatureC.roundToInt()}°  ${skyWords(skyOf(current.code))}$range",
                    style = CathodeType.Body,
                    color = CathodeColors.Ivory,
                )
            }
            settings.weather?.name?.let { Label(it.substringBefore(','), style = CathodeType.Caption, color = CathodeColors.IvoryDim) }
        }
        if (agenda.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Column(Modifier.glass(corner = 14.dp, opacity = 0.5f).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (item in agenda) {
                    Row {
                        Label(
                            if (item.allDay) "All day" else DateFormat.getTimeFormat(context).format(Date(item.startMs)),
                            style = CathodeType.Caption,
                            color = CathodeColors.Phosphor,
                            modifier = Modifier.width(64.dp),
                        )
                        Label(item.title, style = CathodeType.Caption, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun NowPlaying(stick: StickRuntime, settings: AmbientSettings, modifier: Modifier) {
    val playing by stick.media.nowPlaying.collectAsState()
    val current = playing?.takeIf { settings.nowPlaying && it.playing && !it.title.isNullOrBlank() }
    val art by produceState<ImageBitmap?>(null, current?.title, current?.artId) {
        value = withContext(Dispatchers.Default) { stick.media.artBitmap()?.asImageBitmap() }
    }
    AnimatedVisibility(current != null, modifier = modifier, enter = fadeIn(tween(600)), exit = fadeOut(tween(600))) {
        val shown = current ?: return@AnimatedVisibility
        Row(Modifier.glass(corner = 18.dp, opacity = 0.62f).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)).background(CathodeColors.Glass), contentAlignment = Alignment.Center) {
                val picture = art
                if (picture != null) {
                    Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    TvIcon(TvGlyph.NOTE, Modifier.size(28.dp), color = CathodeColors.IvoryDim)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.widthIn(max = 240.dp)) {
                Label(shown.title.orEmpty(), style = CathodeType.Strong, maxLines = 1)
                shown.artist?.let { Label(it, style = CathodeType.Caption, color = CathodeColors.IvoryDim, maxLines = 1) }
            }
        }
    }
}

private fun endOfTomorrow(nowMs: Long): Long = Calendar.getInstance().apply {
    timeInMillis = nowMs
    add(Calendar.DAY_OF_YEAR, 1)
    set(Calendar.HOUR_OF_DAY, 23)
    set(Calendar.MINUTE, 59)
}.timeInMillis

private const val SHIFT_EVERY_MS = 60_000L
private const val WEATHER_EVERY_MS = 30 * 60_000L
private const val AGENDA_EVERY_MS = 10 * 60_000L
private const val ART_PAGES = 10
private const val MAX_MISSES = 8
