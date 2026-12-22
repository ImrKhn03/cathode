package io.github.imrkhn03.cathode.stick.media

import android.graphics.Bitmap
import androidx.core.graphics.scale
import io.github.imrkhn03.cathode.smarthome.Rgb

/**
 * A few colours from a picture, in reading order round its edge, for lights behind the TV to glow in.
 * Near-black and near-white patches say little about a picture's mood, so they are left out.
 */
fun edgePalette(picture: Bitmap): List<Rgb> {
    val small = picture.scale(GRID, GRID)
    val ring = buildList {
        for (x in 0 until GRID) add(small.getPixel(x, 0))
        for (y in 1 until GRID) add(small.getPixel(GRID - 1, y))
        for (x in GRID - 2 downTo 0) add(small.getPixel(x, GRID - 1))
        for (y in GRID - 2 downTo 1) add(small.getPixel(0, y))
    }
    if (small !== picture) small.recycle()
    return ring
        .map { Rgb((it shr 16) and 0xFF, (it shr 8) and 0xFF, it and 0xFF) }
        .filter { val brightest = maxOf(it.r, it.g, it.b); brightest in 24..240 }
}

private const val GRID = 4
