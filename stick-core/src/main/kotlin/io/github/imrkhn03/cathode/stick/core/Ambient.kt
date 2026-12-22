package io.github.imrkhn03.cathode.stick.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder
import kotlin.math.ln

@Serializable
enum class AmbientSource { SHADER, PHOTOS, ART, WEB_ALBUM }

@Serializable
enum class ClockFace { LARGE, MINIMAL, OFF }

@Serializable
data class Place(val name: String, val latitude: Double, val longitude: Double)

/** What ambient mode shows. [photoAlbum] is an album on this phone, all of them when null. */
@Serializable
data class AmbientSettings(
    val sources: List<AmbientSource> = listOf(AmbientSource.ART, AmbientSource.SHADER),
    val slideSeconds: Int = 40,
    val clock: ClockFace = ClockFace.LARGE,
    val weather: Place? = null,
    val agenda: Boolean = false,
    val nowPlaying: Boolean = true,
    val nightDimming: Boolean = true,
    val photoAlbum: String? = null,
    val webAlbumUrl: String? = null,
)

fun AmbientSettings.validated(): AmbientSettings {
    require(sources.isNotEmpty()) { "Pick at least one thing to show" }
    require(slideSeconds in MIN_SLIDE_SECONDS..MAX_SLIDE_SECONDS) { "Pictures change every $MIN_SLIDE_SECONDS to $MAX_SLIDE_SECONDS seconds" }
    weather?.let {
        require(it.name.isNotBlank() && it.name.length <= MAX_PLACE_NAME) { "The place needs a short name" }
        require(it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0) { "That place is not on the map" }
    }
    require(photoAlbum == null || photoAlbum.length <= MAX_PLACE_NAME) { "That album name is too long" }
    webAlbumUrl?.let { require(albumAddressAllowed(it)) { "A web album must be https, or http on the home network" } }
    require(AmbientSource.WEB_ALBUM !in sources || webAlbumUrl != null) { "Add the web album's address first" }
    return copy(sources = sources.distinct())
}

/** Secure anywhere, plain http only to something on the home network, which is where a NAS lives. */
fun albumAddressAllowed(url: String): Boolean {
    val uri = try {
        URI(url.trim())
    } catch (_: URISyntaxException) {
        return false
    }
    val host = uri.host?.takeIf { it.isNotBlank() } ?: return false
    return when (uri.scheme?.lowercase()) {
        "https" -> true
        "http" -> isPrivateHost(host)
        else -> false
    }
}

data class Weather(val temperatureC: Double, val code: Int, val highC: Double?, val lowC: Double?)

enum class Sky { CLEAR, PARTLY_CLOUDY, CLOUDY, FOG, DRIZZLE, RAIN, SNOW, STORM }

fun weatherUrl(place: Place): String =
    "https://api.open-meteo.com/v1/forecast?latitude=${place.latitude}&longitude=${place.longitude}" +
        "&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min&forecast_days=1&timezone=auto"

fun placeSearchUrl(name: String): String =
    "https://geocoding-api.open-meteo.com/v1/search?count=6&language=en&format=json&name=" +
        URLEncoder.encode(name.trim(), Charsets.UTF_8)

fun parseWeather(json: String): Weather? = runCatching {
    val root = Json.parseToJsonElement(json).jsonObject
    val current = root["current"]!!.jsonObject
    val daily = root["daily"]?.jsonObject
    Weather(
        temperatureC = current["temperature_2m"]!!.jsonPrimitive.doubleOrNull!!,
        code = current["weather_code"]!!.jsonPrimitive.intOrNull!!,
        highC = daily?.get("temperature_2m_max")?.firstNumber(),
        lowC = daily?.get("temperature_2m_min")?.firstNumber(),
    )
}.getOrNull()

/** Places matching a search, named the way people say them: town, region, country. */
fun parsePlaces(json: String): List<Place> = runCatching {
    Json.parseToJsonElement(json).jsonObject["results"]?.jsonArray.orEmpty().mapNotNull { item ->
        val place = item.jsonObject
        val name = place.text("name") ?: return@mapNotNull null
        val latitude = place["latitude"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
        val longitude = place["longitude"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
        val label = listOfNotNull(name, place.text("admin1")?.takeIf { it != name }, place.text("country")).joinToString(", ")
        Place(label.take(MAX_PLACE_NAME), latitude, longitude)
    }
}.getOrDefault(emptyList())

/** The WMO weather code in a few words. */
fun skyOf(code: Int): Sky = when (code) {
    0, 1 -> Sky.CLEAR
    2 -> Sky.PARTLY_CLOUDY
    3 -> Sky.CLOUDY
    45, 48 -> Sky.FOG
    in 51..57 -> Sky.DRIZZLE
    in 61..67, in 80..82 -> Sky.RAIN
    in 71..77, 85, 86 -> Sky.SNOW
    in 95..99 -> Sky.STORM
    else -> Sky.CLOUDY
}

fun skyWords(sky: Sky): String = when (sky) {
    Sky.CLEAR -> "Clear"
    Sky.PARTLY_CLOUDY -> "Partly cloudy"
    Sky.CLOUDY -> "Cloudy"
    Sky.FOG -> "Fog"
    Sky.DRIZZLE -> "Drizzle"
    Sky.RAIN -> "Rain"
    Sky.SNOW -> "Snow"
    Sky.STORM -> "Thunderstorm"
}

data class Artwork(val title: String, val artist: String?, val imageUrl: String)

/** A page of paintings from the Cleveland Museum of Art's open-access collection, which is CC0. */
fun artSearchUrl(page: Int): String =
    "https://openaccess-api.clevelandart.org/api/artworks/?cc0=1&has_image=1&type=Painting" +
        "&limit=$ART_PAGE_SIZE&skip=${(page.coerceIn(1, MAX_ART_PAGE) - 1) * ART_PAGE_SIZE}" +
        "&fields=id,title,creators,images,share_license_status"

/** Only paintings wider than tall: a TV fills its screen with them, where a tall one would lose most of itself. */
fun parseArtworks(json: String): List<Artwork> = runCatching {
    Json.parseToJsonElement(json).jsonObject["data"]?.jsonArray.orEmpty().mapNotNull { item ->
        val art = item.jsonObject
        if (art.text("share_license_status") != "CC0") return@mapNotNull null
        val print = (art["images"] as? JsonObject)?.get("print") as? JsonObject ?: return@mapNotNull null
        val url = print.text("url")?.takeIf { it.startsWith(ART_CDN) } ?: return@mapNotNull null
        val width = print.text("width")?.toIntOrNull() ?: return@mapNotNull null
        val height = print.text("height")?.toIntOrNull() ?: return@mapNotNull null
        if (width < height) return@mapNotNull null
        val maker = ((art["creators"] as? JsonArray)?.firstOrNull() as? JsonObject)?.text("description")
        Artwork(
            title = art.text("title") ?: "Untitled",
            artist = maker?.substringBefore(" (")?.trim()?.takeIf { it.isNotEmpty() },
            imageUrl = url,
        )
    }
}.getOrDefault(emptyList())

data class AlbumItem(val url: String, val video: Boolean)

/**
 * The pictures and videos a web album lists. It may be a plain list of links, one per line, or a folder
 * page such as a NAS or a web server shows, whose links are read and resolved against [pageUrl].
 */
fun parseWebAlbum(text: String, pageUrl: String): List<AlbumItem> {
    val base = try {
        URI(pageUrl.trim())
    } catch (_: URISyntaxException) {
        return emptyList()
    }
    val candidates = HREF.findAll(text).map { it.groupValues[1] } + text.lineSequence().map { it.trim() }
    return candidates
        .mapNotNull { raw -> resolved(base, raw.replace("&amp;", "&")) }
        .filter(::albumAddressAllowed)
        .mapNotNull { url ->
            val extension = URI(url).path.orEmpty().substringAfterLast('.', "").lowercase()
            when (extension) {
                in IMAGE_EXTENSIONS -> AlbumItem(url, video = false)
                in VIDEO_EXTENSIONS -> AlbumItem(url, video = true)
                else -> null
            }
        }
        .distinctBy { it.url }
        .take(MAX_ALBUM_ITEMS)
        .toList()
}

/**
 * How far to dim the room's picture, from 0 (not at all) to 1 (as far as it goes), by the light falling on
 * the phone. Dimming starts below an ordinary lamp-lit room and is full in the dark.
 */
fun nightLevel(lux: Float?): Float {
    if (lux == null || lux.isNaN() || lux >= BRIGHT_LUX) return 0f
    if (lux <= DARK_LUX) return 1f
    return (1 - (ln(lux.toDouble()) - ln(DARK_LUX.toDouble())) / (ln(BRIGHT_LUX.toDouble()) - ln(DARK_LUX.toDouble()))).toFloat()
}

private fun resolved(base: URI, raw: String): String? {
    if (raw.isBlank() || raw.startsWith("#") || raw.startsWith("?")) return null
    return try {
        base.resolve(URI(raw.replace(" ", "%20"))).toString()
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: URISyntaxException) {
        null
    }
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun kotlinx.serialization.json.JsonElement.firstNumber(): Double? =
    (this as? JsonArray)?.firstOrNull()?.jsonPrimitive?.doubleOrNull

private const val MIN_SLIDE_SECONDS = 10
private const val MAX_SLIDE_SECONDS = 600
private const val MAX_PLACE_NAME = 80
private const val ART_PAGE_SIZE = 60
private const val MAX_ART_PAGE = 50
private const val ART_CDN = "https://openaccess-cdn.clevelandart.org/"
private const val MAX_ALBUM_ITEMS = 2_000
private const val BRIGHT_LUX = 40f
private const val DARK_LUX = 2f
private val HREF = Regex("""href\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "avif")
private val VIDEO_EXTENSIONS = setOf("mp4", "mov", "m4v", "webm", "mkv")
