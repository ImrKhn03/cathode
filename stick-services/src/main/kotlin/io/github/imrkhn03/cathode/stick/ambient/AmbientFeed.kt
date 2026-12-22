package io.github.imrkhn03.cathode.stick.ambient

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.provider.CalendarContract
import android.provider.MediaStore
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.AlbumItem
import io.github.imrkhn03.cathode.stick.core.Artwork
import io.github.imrkhn03.cathode.stick.core.Place
import io.github.imrkhn03.cathode.stick.core.Weather
import io.github.imrkhn03.cathode.stick.core.artSearchUrl
import io.github.imrkhn03.cathode.stick.core.parseArtworks
import io.github.imrkhn03.cathode.stick.core.parsePlaces
import io.github.imrkhn03.cathode.stick.core.parseWeather
import io.github.imrkhn03.cathode.stick.core.parseWebAlbum
import io.github.imrkhn03.cathode.stick.core.placeSearchUrl
import io.github.imrkhn03.cathode.stick.core.weatherUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** A picture ambient mode can show: where it is and what to say under it. */
data class Slide(val source: String, val title: String? = null, val credit: String? = null, val video: Boolean = false)

data class AgendaItem(val title: String, val startMs: Long, val allDay: Boolean)

/** Everything ambient mode reads from the phone and the web. Each call fails quietly with an empty answer. */
class AmbientFeed internal constructor(private val context: Context, private val runtime: StickRuntime) {
    private val net get() = runtime.features.net

    suspend fun weather(place: Place): Weather? = quietly { parseWeather(net.text(weatherUrl(place), MAX_JSON_BYTES)) }

    suspend fun places(name: String): List<Place> = quietly { parsePlaces(net.text(placeSearchUrl(name), MAX_JSON_BYTES)) } ?: emptyList()

    suspend fun art(page: Int): List<Slide> = quietly {
        parseArtworks(net.text(artSearchUrl(page), MAX_JSON_BYTES, userAgent = ART_AGENT)).map(::slideOf)
    } ?: emptyList()

    suspend fun webAlbum(url: String): List<Slide> = quietly {
        parseWebAlbum(net.text(url, MAX_ALBUM_PAGE_BYTES, homeHttp = true), url).map(::slideOf)
    } ?: emptyList()

    /** Pictures on this phone, newest first; [album] limits them to one album by its name. */
    suspend fun photos(album: String?): List<Slide> = withContext(Dispatchers.IO) {
        val slides = mutableListOf<Slide>()
        val selection = album?.let { "${MediaStore.Images.Media.BUCKET_DISPLAY_NAME} = ?" }
        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.BUCKET_DISPLAY_NAME),
                selection,
                album?.let { arrayOf(it) },
                "${MediaStore.Images.Media.DATE_TAKEN} DESC",
            )?.use { rows ->
                val id = rows.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val bucket = rows.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                while (rows.moveToNext() && slides.size < MAX_PHOTOS) {
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, rows.getLong(id))
                    slides += Slide(uri.toString(), title = rows.getString(bucket))
                }
            }
        } catch (_: SecurityException) {
            return@withContext emptyList()
        }
        slides
    }

    suspend fun albums(): List<String> = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media.BUCKET_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { rows ->
                val bucket = rows.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                buildSet { while (rows.moveToNext()) rows.getString(bucket)?.let(::add) }.sorted()
            } ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    /** What is on the phone's calendars from now until the end of tomorrow. */
    suspend fun agenda(nowMs: Long, untilMs: Long): List<AgendaItem> = withContext(Dispatchers.IO) {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .let { ContentUris.appendId(it, nowMs); ContentUris.appendId(it, untilMs); it }
            .build()
        try {
            context.contentResolver.query(
                uri,
                arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY),
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { rows ->
                buildList {
                    while (rows.moveToNext() && size < MAX_AGENDA) {
                        val title = rows.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                        add(AgendaItem(title, rows.getLong(1), rows.getInt(2) == 1))
                    }
                }
            } ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    /** A picture decoded no larger than the TV needs, from the phone or the web. Null when it cannot be had. */
    suspend fun picture(slide: Slide, widthPx: Int): Bitmap? = runtime.pictures.load(slide.source, widthPx)

    private suspend fun <T> quietly(block: suspend () -> T): T? = try {
        block()
    } catch (_: IOException) {
        null
    }

    private fun slideOf(art: Artwork) = Slide(art.imageUrl, title = art.title, credit = art.artist)

    private fun slideOf(item: AlbumItem) = Slide(item.url, video = item.video)

    private companion object {
        const val MAX_JSON_BYTES = 512 * 1024
        const val MAX_ALBUM_PAGE_BYTES = 2 * 1024 * 1024
        const val MAX_PHOTOS = 2_000
        const val MAX_AGENDA = 4
        const val ART_AGENT = "Cathode TV (open-source ambient mode)"
    }
}
