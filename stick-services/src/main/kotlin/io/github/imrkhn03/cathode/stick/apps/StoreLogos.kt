package io.github.imrkhn03.cathode.stick.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.imrkhn03.cathode.stick.core.storeIconUrl
import io.github.imrkhn03.cathode.stick.core.storePageUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Icons of apps that are not installed yet, read from their Play Store page the first time a tile needs
 * one and kept on the phone. Nothing is bundled, so no brand artwork ships with Cathode.
 */
class StoreLogos(context: Context) {
    private val folder = File(context.cacheDir, FOLDER)
    private val locks = ConcurrentHashMap<String, Mutex>()

    suspend fun logo(packageName: String): Bitmap? {
        val page = storePageUrl(packageName) ?: return null
        return locks.getOrPut(packageName) { Mutex() }.withLock {
            withContext(Dispatchers.IO) { cached(packageName) ?: fetched(packageName, page) }
        }
    }

    private fun cached(packageName: String): Bitmap? = File(folder, "$packageName.png").takeIf { it.exists() }?.let {
        BitmapFactory.decodeFile(it.path)
    }

    private fun fetched(packageName: String, page: String): Bitmap? {
        val missing = File(folder, "$packageName.none")
        if (missing.exists() && System.currentTimeMillis() - missing.lastModified() < RETRY_AFTER_MS) return null
        folder.mkdirs()
        val bytes = try {
            val head = read(page, MAX_PAGE_BYTES) { storeIconUrl(it, ICON_PX) != null }
            storeIconUrl(head.decodeToString(), ICON_PX)?.let { read(it, MAX_ICON_BYTES) { false } }
        } catch (_: IOException) {
            return null
        }
        val bitmap = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        if (bitmap == null) {
            missing.writeText("")
            return null
        }
        val draft = File(folder, "$packageName.part")
        draft.writeBytes(bytes)
        if (!draft.renameTo(File(folder, "$packageName.png"))) draft.delete()
        missing.delete()
        return bitmap
    }

    private fun read(address: String, maxBytes: Int, enough: (String) -> Boolean): ByteArray {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Accept-Language", "en")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
            if (connection.url.protocol != "https") throw IOException("Redirected away from https")
            return connection.inputStream.use { limited(it, maxBytes, enough) }
        } finally {
            connection.disconnect()
        }
    }

    /** Reads up to [maxBytes], or only until [enough] holds, since the icon is named near the top of a large page. */
    private fun limited(input: InputStream, maxBytes: Int, enough: (String) -> Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        while (out.size() < maxBytes) {
            val read = input.read(buffer, 0, minOf(buffer.size, maxBytes - out.size()))
            if (read < 0) break
            out.write(buffer, 0, read)
            if (enough(out.toString(Charsets.ISO_8859_1.name()))) break
        }
        return out.toByteArray()
    }

    private companion object {
        const val FOLDER = "store-logos"
        const val ICON_PX = 256
        const val MAX_PAGE_BYTES = 2 * 1024 * 1024
        const val MAX_ICON_BYTES = 512 * 1024
        const val BUFFER_BYTES = 32 * 1024
        const val TIMEOUT_MS = 15_000
        const val RETRY_AFTER_MS = 24 * 60 * 60 * 1000L
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 13) Cathode"
    }
}
