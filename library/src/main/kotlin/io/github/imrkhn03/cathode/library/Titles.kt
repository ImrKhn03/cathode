package io.github.imrkhn03.cathode.library

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

const val DEFAULT_REGION = "IN"

/** TMDB's terms require this credit wherever watch-provider data is shown. */
const val JUSTWATCH_ATTRIBUTION = "Where-to-watch data provided by JustWatch"

@Serializable
enum class TitleKind { FILM, SHOW }

/** Written as `film:603` or `show:1399` wherever it crosses a boundary. */
@Serializable(with = TitleIdSerializer::class)
data class TitleId(val kind: TitleKind, val id: Long) {
    override fun toString(): String = "${kind.name.lowercase()}:$id"

    companion object {
        fun parse(text: String): TitleId? {
            val kind = when (text.substringBefore(':')) {
                "film" -> TitleKind.FILM
                "show" -> TitleKind.SHOW
                else -> return null
            }
            val digits = text.substringAfter(':', missingDelimiterValue = "")
            if (digits.isEmpty() || digits.length > MAX_ID_DIGITS || !digits.all { it in '0'..'9' }) return null
            return digits.toLong().takeIf { it > 0 }?.let { TitleId(kind, it) }
        }

        private const val MAX_ID_DIGITS = 18
    }
}

object TitleIdSerializer : KSerializer<TitleId> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("TitleId", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: TitleId) = encoder.encodeString(value.toString())

    override fun deserialize(decoder: Decoder): TitleId {
        val text = decoder.decodeString()
        return TitleId.parse(text) ?: throw SerializationException("Not a title id")
    }
}

@Serializable
data class TitleSummary(
    val id: TitleId,
    val title: String,
    val year: Int? = null,
    val overview: String? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val rating: Double? = null,
    val popularity: Double = 0.0,
)

@Serializable
data class PersonSummary(
    val id: Long,
    val name: String,
    val department: String? = null,
    val photoUrl: String? = null,
    val knownFor: List<TitleSummary> = emptyList(),
)

data class TitleSearch(val titles: List<TitleSummary>, val people: List<PersonSummary>)

@Serializable
data class CastMember(
    val personId: Long,
    val name: String,
    val character: String? = null,
    val photoUrl: String? = null,
)

@Serializable
data class Trailer(val name: String, val url: String, val official: Boolean = false)

@Serializable
data class SeasonSummary(
    val number: Int,
    val name: String,
    val episodeCount: Int = 0,
    val airDate: String? = null,
    val posterUrl: String? = null,
)

@Serializable
data class Episode(
    val number: Int,
    val name: String,
    val overview: String? = null,
    val airDate: String? = null,
    val runtimeMinutes: Int? = null,
    val stillUrl: String? = null,
    val rating: Double? = null,
)

@Serializable
data class Season(
    val showId: Long,
    val number: Int,
    val name: String,
    val overview: String? = null,
    val posterUrl: String? = null,
    val episodes: List<Episode> = emptyList(),
)

@Serializable
data class TitleDetails(
    val summary: TitleSummary,
    val tagline: String? = null,
    val genres: List<String> = emptyList(),
    val runtimeMinutes: Int? = null,
    val cast: List<CastMember> = emptyList(),
    val trailers: List<Trailer> = emptyList(),
    val seasons: List<SeasonSummary> = emptyList(),
    val similar: List<TitleSummary> = emptyList(),
)

@Serializable
enum class WatchOffer { STREAM, FREE, ADS, RENT, BUY }

@Serializable
data class WatchProvider(
    val id: Int,
    val name: String,
    val logoUrl: String? = null,
    val offers: List<WatchOffer> = emptyList(),
)

@Serializable
data class WatchProviders(
    val region: String,
    val providers: List<WatchProvider>,
    val attribution: String = JUSTWATCH_ATTRIBUTION,
)

/** What a "Play on" button hands to the service's adapter: there is no playback link, only a search to run. */
@Serializable
data class PlayOn(val providerId: Int, val provider: String, val query: String)

fun playOn(provider: WatchProvider, title: TitleSummary): PlayOn =
    PlayOn(providerId = provider.id, provider = provider.name, query = title.title)

@Serializable
data class TitlePage(
    val details: TitleDetails,
    val whereToWatch: WatchProviders? = null,
    val playOn: List<PlayOn> = emptyList(),
    val inWatchlist: Boolean = false,
)

enum class TrendingWindow { DAY, WEEK }

enum class TitleFailure { NO_KEY, UNAUTHORIZED, NOT_FOUND, RATE_LIMITED, UNAVAILABLE, BAD_RESPONSE }

class TitleSourceException(val failure: TitleFailure, message: String) : Exception(message)

/** Throws [TitleSourceException] when the catalogue cannot answer. */
interface TitleSource {
    suspend fun search(query: String): TitleSearch

    suspend fun details(id: TitleId): TitleDetails

    suspend fun season(showId: Long, number: Int): Season

    suspend fun trending(window: TrendingWindow = TrendingWindow.WEEK): List<TitleSummary>

    suspend fun watchProviders(id: TitleId, region: String = DEFAULT_REGION): WatchProviders
}
