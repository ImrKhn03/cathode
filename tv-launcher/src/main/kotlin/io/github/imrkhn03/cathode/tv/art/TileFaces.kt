package io.github.imrkhn03.cathode.tv.art

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.scale
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.brandColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Everything a tile is painted from: the app's own picture, its brand colour and a soft wash of its colours. */
/** [square] marks a full-bleed store icon, which the tile rounds itself, unlike an installed app's already shaped icon. */
internal class TileFace(
    val picture: ImageBitmap,
    val banner: Boolean,
    val tint: Color,
    val wash: ImageBitmap,
    val square: Boolean = false,
)

internal object TileFaces {
    private val cache = LruCache<String, TileFace>(CACHE_SIZE)

    fun cached(packageName: String): TileFace? = cache.get(packageName)

    /** The face of an app that is not installed yet, built from its store icon; [tint] is the catalogue's brand colour. */
    suspend fun loadFromStore(stick: StickRuntime, packageName: String, tint: Color?): TileFace? {
        val key = "store:$packageName"
        cache.get(key)?.let { return it }
        val icon = stick.storeLogos.logo(packageName) ?: return null
        return withContext(Dispatchers.Default) {
            val colour = tint ?: tintOf(icon)
            TileFace(icon.asImageBitmap(), banner = false, colour, washOf(icon, colour.toArgb()).asImageBitmap(), square = true)
                .also { cache.put(key, it) }
        }
    }

    suspend fun load(stick: StickRuntime, packageName: String): TileFace? {
        cache.get(packageName)?.let { return it }
        return withContext(Dispatchers.IO) {
            val art = stick.apps.tileArt(packageName) ?: return@withContext null
            TileFace(art.bitmap.asImageBitmap(), art.banner, Color(art.tint), washOf(art.bitmap, art.tint).asImageBitmap())
                .also { cache.put(packageName, it) }
        }
    }

    private const val CACHE_SIZE = 200
}

/**
 * A picture squeezed to a handful of pixels and stretched back out: its colours without its shapes.
 * White, grey and black patches take a light or dark shade of [tint], so a logo on white stays colourful.
 */
internal fun washOf(source: Bitmap, tint: Int): Bitmap {
    val insetX = (source.width * CORE_INSET).toInt()
    val insetY = (source.height * CORE_INSET).toInt()
    val core = Bitmap.createBitmap(source, insetX, insetY, source.width - insetX * 2, source.height - insetY * 2)
    val tiny = core.scale(WASH_COLUMNS, WASH_ROWS).copy(Bitmap.Config.ARGB_8888, true)
    val pixels = IntArray(WASH_COLUMNS * WASH_ROWS)
    tiny.getPixels(pixels, 0, WASH_COLUMNS, 0, 0, WASH_COLUMNS, WASH_ROWS)
    val hsv = FloatArray(3)
    val tintHsv = FloatArray(3).also { android.graphics.Color.colorToHSV(tint, it) }
    for (index in pixels.indices) {
        android.graphics.Color.colorToHSV(pixels[index], hsv)
        val faded = hsv[1] < DULL_SATURATION || android.graphics.Color.alpha(pixels[index]) < 128
        if (!faded) continue
        hsv[0] = tintHsv[0]
        hsv[1] = tintHsv[1] * (1f - hsv[2] * 0.45f)
        hsv[2] = (0.35f + hsv[2] * 0.6f).coerceAtMost(1f)
        pixels[index] = android.graphics.Color.HSVToColor(hsv)
    }
    tiny.setPixels(pixels, 0, WASH_COLUMNS, 0, 0, WASH_COLUMNS, WASH_ROWS)
    return tiny.scale(WASH_COLUMNS * 4, WASH_ROWS * 4).scale(96, 54)
}

internal fun tintOf(picture: Bitmap): Color {
    val small = picture.scale(TINT_SAMPLE, TINT_SAMPLE)
    val pixels = IntArray(TINT_SAMPLE * TINT_SAMPLE)
    small.getPixels(pixels, 0, TINT_SAMPLE, 0, 0, TINT_SAMPLE, TINT_SAMPLE)
    return Color(brandColor(pixels))
}

@Composable
internal fun rememberStoreFace(stick: StickRuntime, packageName: String, tint: Color?): State<TileFace?> =
    produceState(TileFaces.cached("store:$packageName"), packageName) {
        if (value == null) value = TileFaces.loadFromStore(stick, packageName, tint)
    }

@Composable
internal fun rememberTileFace(stick: StickRuntime, packageName: String): State<TileFace?> =
    produceState(TileFaces.cached(packageName), packageName) {
        if (value == null) value = TileFaces.load(stick, packageName) ?: TileFaces.loadFromStore(stick, packageName, null)
    }

/**
 * A 16:9 face for any app: its TV banner when it has one, otherwise a banner painted from its icon and
 * name, so a phone app sits on the shelf like a TV app instead of an icon in a box.
 */
@Composable
internal fun TilePicture(face: TileFace?, modifier: Modifier = Modifier, name: String? = null, description: String? = name) {
    Box(modifier.fillMaxSize().background(CathodeColors.Glass), contentAlignment = Alignment.Center) {
        if (face == null) return@Box
        if (face.banner) {
            Image(face.picture, description, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            return@Box
        }
        Box(Modifier.fillMaxSize().drawBehind { paintField(face.tint, face.wash, washAlpha = 0.34f) })
        Row(
            Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            val size = if (name == null) 62.dp else 40.dp
            val shaped = if (face.square) Modifier.size(size).drawBehind { iconShadow() }.clip(RoundedCornerShape(size * 0.22f)) else Modifier.size(size).drawBehind { iconShadow() }
            Image(face.picture, description.takeIf { name == null }, shaped)
            if (name != null) Wordmark(name, Modifier.weight(1f, fill = false))
        }
    }
}

/** The face of an app that is not on the phone yet: its brand colour and its name. */
@Composable
internal fun BrandPicture(name: String, tint: Color, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxSize().drawBehind { paintField(tint, null, washAlpha = 0f) },
        contentAlignment = Alignment.Center,
    ) {
        Wordmark(name, Modifier.padding(horizontal = 14.dp))
    }
}

@Composable
private fun Wordmark(name: String, modifier: Modifier = Modifier) {
    Label(
        name,
        modifier = modifier,
        style = CathodeType.Strong.copy(
            fontSize = 16.sp,
            lineHeight = 18.sp,
            letterSpacing = (-0.2).sp,
            shadow = Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 2f), 6f),
        ),
        maxLines = 2,
    )
}

private fun DrawScope.iconShadow() {
    val spread = size.minDimension * 0.78f
    val middle = center + Offset(0f, size.height * 0.14f)
    drawCircle(
        Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.42f), Color.Transparent), center = middle, radius = spread),
        radius = spread,
        center = middle,
    )
}

/** A colour for an app the catalogue gives none: steady for the same name, never grey. */
internal fun colourFor(name: String): Color = Color.hsv((name.hashCode().mod(360)).toFloat(), 0.62f, 0.72f)

/** The colour field behind an icon: brand colour falling into shadow, a wash of the icon, a light from above. */
internal fun DrawScope.paintField(tint: Color, wash: ImageBitmap?, washAlpha: Float) {
    drawRect(
        Brush.linearGradient(
            listOf(lerp(tint, Color.White, 0.04f), lerp(tint, CathodeColors.TubeBlack, 0.6f)),
            end = Offset(size.width, size.height),
        ),
    )
    if (wash != null) {
        drawImage(
            image = wash,
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            alpha = washAlpha,
            filterQuality = FilterQuality.Medium,
        )
    }
    drawRect(
        Brush.radialGradient(
            listOf(Color.White.copy(alpha = 0.13f), Color.Transparent),
            center = Offset(size.width * 0.16f, 0f),
            radius = size.width * 0.8f,
        ),
    )
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.3f))))
}

private const val CORE_INSET = 0.2f
private const val WASH_COLUMNS = 5
private const val WASH_ROWS = 3
private const val DULL_SATURATION = 0.28f
private const val TINT_SAMPLE = 32
