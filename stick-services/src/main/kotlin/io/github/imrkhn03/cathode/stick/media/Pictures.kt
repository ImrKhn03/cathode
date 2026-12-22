package io.github.imrkhn03.cathode.stick.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.net.toUri
import io.github.imrkhn03.cathode.stick.features.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Pictures from the phone or the web, decoded no wider than asked, with downloads kept in a small disk cache. */
class Pictures internal constructor(private val context: Context, private val net: () -> Net) {
    private val cache by lazy { File(context.cacheDir, "pictures").apply { mkdirs() } }

    /** Null when the picture cannot be had. */
    suspend fun load(source: String, widthPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        try {
            if (source.startsWith("content://")) {
                decode(widthPx) { context.contentResolver.openInputStream(source.toUri()) }
            } else {
                val file = File(cache, "p-${source.hashCode().toUInt()}-${source.length}.img")
                if (!file.isFile) net().download(source, file, MAX_PICTURE_BYTES, homeHttp = true)
                file.setLastModified(System.currentTimeMillis())
                trim()
                decode(widthPx) { file.inputStream() }
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private fun decode(widthPx: Int, open: () -> InputStream?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= widthPx) sample *= 2
        val sampledWidth = bounds.outWidth / sample
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            if (sampledWidth > widthPx) {
                inScaled = true
                inDensity = sampledWidth
                inTargetDensity = widthPx
            }
        }
        return open()?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    private fun trim() {
        cache.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(MAX_CACHED).forEach { it.delete() }
    }

    private companion object {
        const val MAX_PICTURE_BYTES = 12L * 1024 * 1024
        const val MAX_CACHED = 160
    }
}
