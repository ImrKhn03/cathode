package io.github.imrkhn03.cathode.stick.media

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import io.github.imrkhn03.cathode.library.LocalMedia
import io.github.imrkhn03.cathode.library.LocalMediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A film or song on the phone as search and remotes name it: never a content address, only its kind and number. */
data class MediaRef(val kind: LocalMediaKind, val id: Long) {
    val uri: String get() = "$SCHEME:${kind.name.lowercase()}:$id"

    companion object {
        private const val SCHEME = "media"

        fun parse(uri: String): MediaRef? {
            val parts = uri.split(':')
            if (parts.size != 3 || parts[0] != SCHEME) return null
            val kind = when (parts[1]) {
                "video" -> LocalMediaKind.VIDEO
                "audio" -> LocalMediaKind.AUDIO
                else -> return null
            }
            val id = parts[2].toLongOrNull()?.takeIf { it > 0 } ?: return null
            return MediaRef(kind, id)
        }
    }
}

/** Finds films and music on the phone by title, and turns a [MediaRef] back into something the player can open. */
class LocalMediaFinder(private val context: Context) {
    suspend fun find(query: String): List<LocalMedia> = withContext(Dispatchers.IO) {
        val text = query.trim()
        if (text.isEmpty()) return@withContext emptyList()
        listOf(LocalMediaKind.VIDEO, LocalMediaKind.AUDIO).flatMap { kind -> search(kind, text) }
    }

    /** Where [MediaRef] points on this phone, or null when the item is gone. */
    class Resolved(val uri: Uri, val mime: String, val title: String?)

    fun resolve(ref: MediaRef): Resolved? {
        val uri = ContentUris.withAppendedId(collection(ref.kind), ref.id)
        return try {
            val mime = context.contentResolver.getType(uri) ?: return null
            val title = context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.TITLE), null, null, null)
                ?.use { rows -> if (rows.moveToFirst()) rows.getString(0) else null }
            Resolved(uri, mime, title?.takeIf { it.isNotBlank() })
        } catch (_: SecurityException) {
            null
        }
    }

    private fun search(kind: LocalMediaKind, text: String): List<LocalMedia> {
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.TITLE, MediaStore.MediaColumns.DURATION)
        val pattern = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        return try {
            context.contentResolver.query(
                collection(kind),
                projection,
                "${MediaStore.MediaColumns.TITLE} LIKE ? ESCAPE '\\'",
                arrayOf(pattern),
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
            )?.use { rows ->
                buildList {
                    while (rows.moveToNext() && size < MAX_PER_KIND) {
                        val id = rows.getLong(0)
                        val title = rows.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                        val duration = rows.getLong(2).takeIf { it > 0 }
                        add(LocalMedia(MediaRef(kind, id).uri, title, kind, duration))
                    }
                }
            }.orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    private fun collection(kind: LocalMediaKind): Uri = when (kind) {
        LocalMediaKind.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        else -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    }

    private companion object {
        const val MAX_PER_KIND = 20
    }
}
