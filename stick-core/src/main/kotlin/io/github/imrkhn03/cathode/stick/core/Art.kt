package io.github.imrkhn03.cathode.stick.core

/** The colour a tile takes when an icon has no colour of its own. */
const val NEUTRAL_TILE_COLOR: Int = 0xFF39465A.toInt()

/**
 * The colour an app's icon is known by: the hue that carries the most vivid pixels, not the average,
 * which turns a red mark on white into pink. Pixels are ARGB. Icons without real colour get the neutral.
 */
fun brandColor(pixels: IntArray): Int {
    val weight = FloatArray(HUE_BUCKETS)
    val red = FloatArray(HUE_BUCKETS)
    val green = FloatArray(HUE_BUCKETS)
    val blue = FloatArray(HUE_BUCKETS)
    var opaque = 0
    var vivid = 0
    for (pixel in pixels) {
        if ((pixel ushr 24) < OPAQUE_ALPHA) continue
        opaque++
        val r = (pixel shr 16 and 0xFF) / 255f
        val g = (pixel shr 8 and 0xFF) / 255f
        val b = (pixel and 0xFF) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val saturation = if (max == 0f) 0f else (max - min) / max
        if (saturation < MIN_SATURATION || max < MIN_VALUE) continue
        vivid++
        val bucket = (hue(r, g, b, max, min) / (360f / HUE_BUCKETS)).toInt().coerceIn(0, HUE_BUCKETS - 1)
        val share = saturation * max
        weight[bucket] += share
        red[bucket] += r * share
        green[bucket] += g * share
        blue[bucket] += b * share
    }
    if (opaque == 0 || vivid < opaque * MIN_VIVID_SHARE) return NEUTRAL_TILE_COLOR
    val best = weight.indices.maxBy { weight[it] }
    return argb(red[best] / weight[best], green[best] / weight[best], blue[best] / weight[best])
}

private fun hue(r: Float, g: Float, b: Float, max: Float, min: Float): Float {
    val span = max - min
    if (span == 0f) return 0f
    val raw = when (max) {
        r -> (g - b) / span % 6f
        g -> (b - r) / span + 2f
        else -> (r - g) / span + 4f
    } * 60f
    return if (raw < 0f) raw + 360f else raw
}

private fun argb(r: Float, g: Float, b: Float): Int =
    (0xFF shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)

private fun channel(value: Float): Int = (value * 255f + 0.5f).toInt().coerceIn(0, 255)

private const val HUE_BUCKETS = 12
private const val OPAQUE_ALPHA = 128
private const val MIN_SATURATION = 0.35f
private const val MIN_VALUE = 0.25f
private const val MIN_VIVID_SHARE = 0.04f
