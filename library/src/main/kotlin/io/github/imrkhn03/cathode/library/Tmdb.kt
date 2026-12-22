package io.github.imrkhn03.cathode.library

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.appendPathSegments
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Neither kind prints its secret, so a key cannot reach a log through string formatting. */
sealed interface TmdbAuth {
    class Bearer(internal val token: String) : TmdbAuth {
        override fun toString(): String = "TmdbAuth.Bearer"
    }

    class ApiKey(internal val key: String) : TmdbAuth {
        override fun toString(): String = "TmdbAuth.ApiKey"
    }

    companion object {
        /** A v3 key is 32 hex characters and a v4 token is a three-part JWT. Null for anything else. */
        fun parse(secret: String): TmdbAuth? {
            val text = secret.trim()
            return when {
                V3_KEY.matches(text) -> ApiKey(text)
                V4_TOKEN.matches(text) -> Bearer(text)
                else -> null
            }
        }

        private val V3_KEY = Regex("[0-9a-fA-F]{32}")
        private val V4_TOKEN = Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")
    }
}

/**
 * [auth] is read on every request, so a key typed into settings takes effect at once. A v3 key has to
 * travel in the query string, so errors never carry the request URL or the exception that held it.
 */
class TmdbTitleSource(
    private val client: HttpClient,
    private val auth: () -> TmdbAuth?,
    private val language: String = "en-US",
    private val baseUrl: String = "https://api.themoviedb.org/3",
    private val imageBase: String = "https://image.tmdb.org/t/p/",
) : TitleSource {

    override suspend fun search(query: String): TitleSearch {
        val page = fetch(
            PageDto.serializer(),
            listOf("search", "multi"),
            "query" to query,
            "include_adult" to "false",
            "page" to "1",
        )
        return TitleSearch(
            titles = page.results.mapNotNull { it.toSummary(null) },
            people = page.results.filter { it.mediaType == "person" }.mapNotNull { it.toPerson() },
        )
    }

    override suspend fun details(id: TitleId): TitleDetails {
        val dto = fetch(
            DetailsDto.serializer(),
            listOf(id.kind.path, id.id.toString()),
            "append_to_response" to "credits,videos,similar",
        )
        val title = (dto.title ?: dto.name)?.takeIf { it.isNotBlank() } ?: throw unreadable()
        return TitleDetails(
            summary = TitleSummary(
                id = id,
                title = title,
                year = year(dto.releaseDate ?: dto.firstAirDate),
                overview = dto.overview.orNullIfBlank(),
                posterUrl = image(POSTER_SIZE, dto.posterPath),
                backdropUrl = image(BACKDROP_SIZE, dto.backdropPath),
                rating = rating(dto.voteAverage, dto.voteCount),
                popularity = dto.popularity ?: 0.0,
            ),
            tagline = dto.tagline.orNullIfBlank(),
            genres = dto.genres.map { it.name },
            runtimeMinutes = (dto.runtime ?: dto.episodeRunTime.firstOrNull())?.takeIf { it > 0 },
            cast = dto.credits?.cast.orEmpty().sortedBy { it.order }.take(MAX_CAST).map {
                CastMember(it.id, it.name, it.character.orNullIfBlank(), image(PROFILE_SIZE, it.profilePath))
            },
            trailers = dto.videos?.results.orEmpty()
                .filter { it.type in TRAILER_TYPES }
                .sortedWith(compareByDescending<VideoDto> { it.type == "Trailer" }.thenByDescending { it.official })
                .mapNotNull { video -> videoUrl(video)?.let { Trailer(video.name, it, video.official) } }
                .take(MAX_TRAILERS),
            seasons = dto.seasons.sortedBy { it.seasonNumber }.map {
                SeasonSummary(
                    number = it.seasonNumber,
                    name = it.name.orNullIfBlank() ?: "Season ${it.seasonNumber}",
                    episodeCount = it.episodeCount ?: 0,
                    airDate = it.airDate.orNullIfBlank(),
                    posterUrl = image(POSTER_SIZE, it.posterPath),
                )
            },
            similar = dto.similar?.results.orEmpty().mapNotNull { it.toSummary(id.kind) },
        )
    }

    override suspend fun season(showId: Long, number: Int): Season {
        val dto = fetch(SeasonDetailsDto.serializer(), listOf("tv", showId.toString(), "season", number.toString()))
        return Season(
            showId = showId,
            number = number,
            name = dto.name.orNullIfBlank() ?: "Season $number",
            overview = dto.overview.orNullIfBlank(),
            posterUrl = image(POSTER_SIZE, dto.posterPath),
            episodes = dto.episodes.sortedBy { it.episodeNumber }.map {
                Episode(
                    number = it.episodeNumber,
                    name = it.name.orNullIfBlank() ?: "Episode ${it.episodeNumber}",
                    overview = it.overview.orNullIfBlank(),
                    airDate = it.airDate.orNullIfBlank(),
                    runtimeMinutes = it.runtime?.takeIf { minutes -> minutes > 0 },
                    stillUrl = image(STILL_SIZE, it.stillPath),
                    rating = rating(it.voteAverage, it.voteCount),
                )
            },
        )
    }

    override suspend fun trending(window: TrendingWindow): List<TitleSummary> =
        fetch(PageDto.serializer(), listOf("trending", "all", window.name.lowercase()))
            .results.mapNotNull { it.toSummary(null) }

    override suspend fun watchProviders(id: TitleId, region: String): WatchProviders {
        val code = region.uppercase()
        val offers = fetch(
            ProvidersDto.serializer(),
            listOf(id.kind.path, id.id.toString(), "watch", "providers"),
        ).results[code]
        val listed = listOf(
            WatchOffer.STREAM to offers?.flatrate,
            WatchOffer.FREE to offers?.free,
            WatchOffer.ADS to offers?.ads,
            WatchOffer.RENT to offers?.rent,
            WatchOffer.BUY to offers?.buy,
        ).flatMap { (offer, providers) -> providers.orEmpty().sortedBy { it.displayPriority }.map { it to offer } }
        return WatchProviders(
            region = code,
            providers = listed.groupBy({ it.first.providerId }, { it }).values.map { entries ->
                val provider = entries.first().first
                WatchProvider(
                    id = provider.providerId,
                    name = provider.providerName,
                    logoUrl = image(LOGO_SIZE, provider.logoPath),
                    offers = entries.map { it.second },
                )
            },
        )
    }

    private suspend fun <T> fetch(
        shape: DeserializationStrategy<T>,
        path: List<String>,
        vararg query: Pair<String, String>,
    ): T {
        val credentials = auth() ?: throw TitleSourceException(TitleFailure.NO_KEY, "No TMDB key has been set")
        val (status, body) = try {
            val response = client.get(baseUrl) {
                expectSuccess = false
                url {
                    appendPathSegments(path)
                    parameters.append("language", language)
                    query.forEach { (name, value) -> parameters.append(name, value) }
                    if (credentials is TmdbAuth.ApiKey) parameters.append("api_key", credentials.key)
                }
                header(HttpHeaders.Accept, "application/json")
                if (credentials is TmdbAuth.Bearer) header(HttpHeaders.Authorization, "Bearer ${credentials.token}")
            }
            response.status to response.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw TitleSourceException(TitleFailure.UNAVAILABLE, "TMDB could not be reached (${e::class.simpleName})")
        }
        if (!status.isSuccess()) throw refusal(status)
        return try {
            json.decodeFromString(shape, body)
        } catch (_: SerializationException) {
            throw unreadable()
        }
    }

    private fun refusal(status: HttpStatusCode): TitleSourceException = when (status) {
        HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden ->
            TitleSourceException(TitleFailure.UNAUTHORIZED, "TMDB did not accept the key")
        HttpStatusCode.NotFound -> TitleSourceException(TitleFailure.NOT_FOUND, "TMDB has no such title")
        HttpStatusCode.TooManyRequests ->
            TitleSourceException(TitleFailure.RATE_LIMITED, "TMDB is limiting requests, try again shortly")
        else -> TitleSourceException(TitleFailure.UNAVAILABLE, "TMDB answered with HTTP ${status.value}")
    }

    private fun unreadable() = TitleSourceException(TitleFailure.BAD_RESPONSE, "TMDB sent a reply that could not be read")

    private fun MediaDto.toSummary(parentKind: TitleKind?): TitleSummary? {
        val kind = when (mediaType) {
            "movie" -> TitleKind.FILM
            "tv" -> TitleKind.SHOW
            null -> parentKind
            else -> null
        } ?: return null
        val text = (title ?: name)?.takeIf { it.isNotBlank() } ?: return null
        if (id <= 0) return null
        return TitleSummary(
            id = TitleId(kind, id),
            title = text,
            year = year(releaseDate ?: firstAirDate),
            overview = overview.orNullIfBlank(),
            posterUrl = image(POSTER_SIZE, posterPath),
            backdropUrl = image(BACKDROP_SIZE, backdropPath),
            rating = rating(voteAverage, voteCount),
            popularity = popularity ?: 0.0,
        )
    }

    private fun MediaDto.toPerson(): PersonSummary? {
        val text = name?.takeIf { it.isNotBlank() } ?: return null
        return PersonSummary(
            id = id,
            name = text,
            department = department.orNullIfBlank(),
            photoUrl = image(PROFILE_SIZE, profilePath),
            knownFor = knownFor.mapNotNull { it.toSummary(null) },
        )
    }

    private fun image(size: String, path: String?): String? =
        path?.takeIf { it.startsWith('/') }?.let { "$imageBase$size$it" }

    private fun videoUrl(video: VideoDto): String? = when (video.site) {
        "YouTube" -> "https://www.youtube.com/watch?v=${video.key}"
        "Vimeo" -> "https://vimeo.com/${video.key}"
        else -> null
    }

    private companion object {
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
        val TRAILER_TYPES = setOf("Trailer", "Teaser")
        const val POSTER_SIZE = "w500"
        const val BACKDROP_SIZE = "w1280"
        const val PROFILE_SIZE = "w185"
        const val STILL_SIZE = "w300"
        const val LOGO_SIZE = "w92"
        const val MAX_CAST = 20
        const val MAX_TRAILERS = 8
    }
}

private val TitleKind.path: String
    get() = when (this) {
        TitleKind.FILM -> "movie"
        TitleKind.SHOW -> "tv"
    }

private fun String?.orNullIfBlank(): String? = this?.takeIf { it.isNotBlank() }

private fun year(date: String?): Int? = date?.take(4)?.takeIf { it.length == 4 }?.toIntOrNull()

/** TMDB reports 0.0 for a title nobody has voted on, which is not a rating. */
private fun rating(average: Double?, votes: Int?): Double? = average?.takeIf { (votes ?: 0) > 0 }

@Serializable
private data class PageDto(val results: List<MediaDto> = emptyList())

@Serializable
private data class MediaDto(
    val id: Long,
    @SerialName("media_type") val mediaType: String? = null,
    val title: String? = null,
    val name: String? = null,
    val overview: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    @SerialName("profile_path") val profilePath: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
    @SerialName("vote_count") val voteCount: Int? = null,
    val popularity: Double? = null,
    @SerialName("known_for_department") val department: String? = null,
    @SerialName("known_for") val knownFor: List<MediaDto> = emptyList(),
)

@Serializable
private data class DetailsDto(
    val title: String? = null,
    val name: String? = null,
    val overview: String? = null,
    val tagline: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
    @SerialName("vote_count") val voteCount: Int? = null,
    val popularity: Double? = null,
    val runtime: Int? = null,
    @SerialName("episode_run_time") val episodeRunTime: List<Int> = emptyList(),
    val genres: List<GenreDto> = emptyList(),
    val seasons: List<SeasonDto> = emptyList(),
    val credits: CreditsDto? = null,
    val videos: VideosDto? = null,
    val similar: PageDto? = null,
)

@Serializable
private data class GenreDto(val name: String)

@Serializable
private data class CreditsDto(val cast: List<CastDto> = emptyList())

@Serializable
private data class CastDto(
    val id: Long,
    val name: String,
    val character: String? = null,
    @SerialName("profile_path") val profilePath: String? = null,
    val order: Int = Int.MAX_VALUE,
)

@Serializable
private data class VideosDto(val results: List<VideoDto> = emptyList())

@Serializable
private data class VideoDto(
    val key: String,
    val name: String,
    val site: String,
    val type: String,
    val official: Boolean = false,
)

@Serializable
private data class SeasonDto(
    @SerialName("season_number") val seasonNumber: Int,
    val name: String? = null,
    @SerialName("episode_count") val episodeCount: Int? = null,
    @SerialName("air_date") val airDate: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
)

@Serializable
private data class SeasonDetailsDto(
    val name: String? = null,
    val overview: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    val episodes: List<EpisodeDto> = emptyList(),
)

@Serializable
private data class EpisodeDto(
    @SerialName("episode_number") val episodeNumber: Int,
    val name: String? = null,
    val overview: String? = null,
    @SerialName("air_date") val airDate: String? = null,
    val runtime: Int? = null,
    @SerialName("still_path") val stillPath: String? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
    @SerialName("vote_count") val voteCount: Int? = null,
)

@Serializable
private data class ProvidersDto(val results: Map<String, RegionOffersDto> = emptyMap())

@Serializable
private data class RegionOffersDto(
    val flatrate: List<ProviderDto> = emptyList(),
    val free: List<ProviderDto> = emptyList(),
    val ads: List<ProviderDto> = emptyList(),
    val rent: List<ProviderDto> = emptyList(),
    val buy: List<ProviderDto> = emptyList(),
)

@Serializable
private data class ProviderDto(
    @SerialName("provider_id") val providerId: Int,
    @SerialName("provider_name") val providerName: String,
    @SerialName("logo_path") val logoPath: String? = null,
    @SerialName("display_priority") val displayPriority: Int = Int.MAX_VALUE,
)
