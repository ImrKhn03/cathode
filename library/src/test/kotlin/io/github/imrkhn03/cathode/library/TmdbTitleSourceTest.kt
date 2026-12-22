package io.github.imrkhn03.cathode.library

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class TmdbTitleSourceTest {
    private val requests = mutableListOf<HttpRequestData>()

    private fun tmdb(
        auth: TmdbAuth? = TmdbAuth.Bearer(V4_TOKEN),
        status: HttpStatusCode = HttpStatusCode.OK,
        body: String,
    ): TmdbTitleSource {
        val engine = MockEngine { request ->
            requests += request
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json;charset=utf-8"))
        }
        return TmdbTitleSource(HttpClient(engine), { auth })
    }

    private suspend fun failure(call: suspend () -> Any?): TitleSourceException =
        try {
            call()
            throw AssertionError("Expected the catalogue to refuse")
        } catch (e: TitleSourceException) {
            e
        }

    @Test
    fun `multi search asks tmdb once and splits films, shows and people`() = runTest {
        val found = tmdb(body = MULTI_SEARCH).search("matrix")

        val request = requests.single()
        assertEquals("api.themoviedb.org", request.url.host)
        assertEquals("/3/search/multi", request.url.encodedPath)
        assertEquals("matrix", request.url.parameters["query"])
        assertEquals("false", request.url.parameters["include_adult"])
        assertEquals(
            TitleSummary(
                id = TitleId(TitleKind.FILM, 603),
                title = "The Matrix",
                year = 1999,
                overview = "Set in the 22nd century, a hacker learns the truth.",
                posterUrl = "https://image.tmdb.org/t/p/w500/f89U3ADr1oiB1s9GkdPOEpXUk5H.jpg",
                backdropUrl = "https://image.tmdb.org/t/p/w1280/fNG7i7RqMErkcqhohV2a6cV1Ehy.jpg",
                rating = 8.2,
                popularity = 96.5,
            ),
            found.titles[0],
        )
        assertEquals(TitleId(TitleKind.SHOW, 1399), found.titles[1].id)
        assertEquals("Game of Thrones", found.titles[1].title)
        assertEquals(2011, found.titles[1].year)
        assertEquals(2, found.titles.size)
        val person = found.people.single()
        assertEquals("Keanu Reeves", person.name)
        assertEquals("Acting", person.department)
        assertEquals("https://image.tmdb.org/t/p/w185/4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg", person.photoUrl)
        assertEquals(listOf(TitleId(TitleKind.FILM, 603)), person.knownFor.map { it.id })
    }

    @Test
    fun `a title nobody has voted on has no rating and missing art has no url`() = runTest {
        val unrated = tmdb(body = MULTI_SEARCH_UNRATED).search("obscure").titles.single()

        assertNull(unrated.rating)
        assertNull(unrated.posterUrl)
        assertNull(unrated.backdropUrl)
        assertNull(unrated.year)
        assertNull(unrated.overview)
    }

    @Test
    fun `a v4 token travels as a bearer header and never in the url`() = runTest {
        tmdb(auth = TmdbAuth.Bearer(V4_TOKEN), body = MULTI_SEARCH).search("matrix")

        val request = requests.single()
        assertEquals("Bearer $V4_TOKEN", request.headers[HttpHeaders.Authorization])
        assertNull(request.url.parameters["api_key"])
        assertFalse(request.url.toString().contains(V4_TOKEN))
    }

    @Test
    fun `a v3 key travels as the api_key parameter without a bearer header`() = runTest {
        tmdb(auth = TmdbAuth.ApiKey(V3_KEY), body = MULTI_SEARCH).search("matrix")

        val request = requests.single()
        assertEquals(V3_KEY, request.url.parameters["api_key"])
        assertNull(request.headers[HttpHeaders.Authorization])
    }

    @Test
    fun `a pasted secret is recognised as a v3 key or a v4 token`() {
        assertTrue(TmdbAuth.parse(" $V3_KEY ") is TmdbAuth.ApiKey)
        assertTrue(TmdbAuth.parse(V4_TOKEN) is TmdbAuth.Bearer)
        assertNull(TmdbAuth.parse(""))
        assertNull(TmdbAuth.parse("not a key"))
        assertNull(TmdbAuth.parse(V3_KEY.dropLast(1)))
    }

    @Test
    fun `without a key nothing is sent`() = runTest {
        val refused = failure { tmdb(auth = null, body = MULTI_SEARCH).search("matrix") }

        assertEquals(TitleFailure.NO_KEY, refused.failure)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `a film page carries synopsis, rating, cast, trailers and similar titles`() = runTest {
        val film = tmdb(body = MOVIE_DETAILS).details(TitleId(TitleKind.FILM, 603))

        val request = requests.single()
        assertEquals("/3/movie/603", request.url.encodedPath)
        assertEquals("credits,videos,similar", request.url.parameters["append_to_response"])
        assertEquals("The Matrix", film.summary.title)
        assertEquals(1999, film.summary.year)
        assertEquals("Set in the 22nd century, a hacker learns the truth.", film.summary.overview)
        assertEquals(8.2, film.summary.rating!!, 0.0001)
        assertEquals("https://image.tmdb.org/t/p/w1280/fNG7i7RqMErkcqhohV2a6cV1Ehy.jpg", film.summary.backdropUrl)
        assertEquals("https://image.tmdb.org/t/p/w500/f89U3ADr1oiB1s9GkdPOEpXUk5H.jpg", film.summary.posterUrl)
        assertEquals("Welcome to the Real World.", film.tagline)
        assertEquals(listOf("Action", "Science Fiction"), film.genres)
        assertEquals(136, film.runtimeMinutes)
        assertEquals(
            listOf(
                CastMember(6384, "Keanu Reeves", "Neo", "https://image.tmdb.org/t/p/w185/4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg"),
                CastMember(2975, "Laurence Fishburne", "Morpheus", null),
            ),
            film.cast,
        )
        assertEquals(
            listOf(
                Trailer("Official Trailer", "https://www.youtube.com/watch?v=vKQi3bBA1y8", official = true),
                Trailer("Teaser", "https://www.youtube.com/watch?v=m8e-FF8MsqU", official = false),
            ),
            film.trailers,
        )
        assertEquals(listOf(TitleId(TitleKind.FILM, 604)), film.similar.map { it.id })
        assertEquals("The Matrix Reloaded", film.similar.single().title)
        assertTrue(film.seasons.isEmpty())
    }

    @Test
    fun `a show page lists its seasons and similar shows`() = runTest {
        val show = tmdb(body = TV_DETAILS).details(TitleId(TitleKind.SHOW, 1399))

        assertEquals("/3/tv/1399", requests.single().url.encodedPath)
        assertEquals("Game of Thrones", show.summary.title)
        assertEquals(2011, show.summary.year)
        assertEquals(60, show.runtimeMinutes)
        assertEquals(
            listOf(
                SeasonSummary(0, "Specials", 3, "2010-12-05", null),
                SeasonSummary(1, "Season 1", 10, "2011-04-17", "https://image.tmdb.org/t/p/w500/s1.jpg"),
            ),
            show.seasons,
        )
        assertEquals(listOf(TitleId(TitleKind.SHOW, 94997)), show.similar.map { it.id })
    }

    @Test
    fun `a season lists its episodes in order`() = runTest {
        val season = tmdb(body = SEASON_DETAILS).season(showId = 1399, number = 1)

        assertEquals("/3/tv/1399/season/1", requests.single().url.encodedPath)
        assertEquals("Season 1", season.name)
        assertEquals(1399, season.showId)
        assertEquals(
            listOf(
                Episode(1, "Winter Is Coming", "Jon Arryn is dead.", "2011-04-17", 62, "https://image.tmdb.org/t/p/w300/e1.jpg", 8.1),
                Episode(2, "The Kingsroad", null, "2011-04-24", null, null, null),
            ),
            season.episodes,
        )
    }

    @Test
    fun `trending keeps films and shows and leaves people out`() = runTest {
        val trending = tmdb(body = MULTI_SEARCH).trending(TrendingWindow.DAY)

        assertEquals("/3/trending/all/day", requests.single().url.encodedPath)
        assertEquals(listOf("The Matrix", "Game of Thrones"), trending.map { it.title })
    }

    @Test
    fun `where to watch defaults to india and credits justwatch`() = runTest {
        val watch = tmdb(body = WATCH_PROVIDERS).watchProviders(TitleId(TitleKind.FILM, 603))

        assertEquals("/3/movie/603/watch/providers", requests.single().url.encodedPath)
        assertEquals("IN", watch.region)
        assertTrue(watch.attribution.contains("JustWatch"))
        assertEquals(
            listOf(
                WatchProvider(8, "Netflix", "https://image.tmdb.org/t/p/w92/netflix.jpg", listOf(WatchOffer.STREAM)),
                WatchProvider(119, "Amazon Prime Video", "https://image.tmdb.org/t/p/w92/prime.jpg", listOf(WatchOffer.STREAM, WatchOffer.RENT)),
                WatchProvider(2, "Apple TV", null, listOf(WatchOffer.RENT, WatchOffer.BUY)),
            ),
            watch.providers,
        )
    }

    @Test
    fun `a region with no services still carries the attribution`() = runTest {
        val watch = tmdb(body = WATCH_PROVIDERS).watchProviders(TitleId(TitleKind.FILM, 603), region = "jp")

        assertEquals("JP", watch.region)
        assertTrue(watch.providers.isEmpty())
        assertEquals(JUSTWATCH_ATTRIBUTION, watch.attribution)
    }

    @Test
    fun `play on gives the service name and the title to search for, not a link`() {
        val netflix = WatchProvider(8, "Netflix", offers = listOf(WatchOffer.STREAM))

        assertEquals(PlayOn(providerId = 8, provider = "Netflix", query = "The Matrix"), playOn(netflix, MATRIX))
    }

    @Test
    fun `http failures are told apart`() = runTest {
        val cases = mapOf(
            HttpStatusCode.Unauthorized to TitleFailure.UNAUTHORIZED,
            HttpStatusCode.NotFound to TitleFailure.NOT_FOUND,
            HttpStatusCode.TooManyRequests to TitleFailure.RATE_LIMITED,
            HttpStatusCode.BadGateway to TitleFailure.UNAVAILABLE,
        )
        for ((status, expected) in cases) {
            val refused = failure { tmdb(status = status, body = TMDB_ERROR).details(TitleId(TitleKind.FILM, 603)) }
            assertEquals(expected, refused.failure)
        }
    }

    @Test
    fun `a reply that is not the expected json is a bad response`() = runTest {
        for (body in listOf("<html>Bad gateway</html>", "", """{"results":"nope"}""", """{"results":[{"media_type":"movie"}]}""")) {
            assertEquals(TitleFailure.BAD_RESPONSE, failure { tmdb(body = body).search("matrix") }.failure)
        }
    }

    @Test
    fun `the key never appears in an error, even when the transport quotes the url`() = runTest {
        val leaky = MockEngine { request -> throw IOException("GET ${request.url} failed") }
        val source = TmdbTitleSource(HttpClient(leaky), { TmdbAuth.ApiKey(V3_KEY) })

        val unreachable = failure { source.search("matrix") }
        val unauthorized = failure {
            tmdb(auth = TmdbAuth.ApiKey(V3_KEY), status = HttpStatusCode.Unauthorized, body = TMDB_ERROR).search("matrix")
        }

        assertEquals(TitleFailure.UNAVAILABLE, unreachable.failure)
        for (error in listOf(unreachable, unauthorized)) {
            assertFalse(error.stackTraceToString().contains(V3_KEY))
            assertNull(error.cause)
        }
        assertFalse(TmdbAuth.ApiKey(V3_KEY).toString().contains(V3_KEY))
        assertFalse(TmdbAuth.Bearer(V4_TOKEN).toString().contains(V4_TOKEN))
    }

    @Test
    fun `title ids are written as kind and number`() {
        assertEquals("film:603", TitleId(TitleKind.FILM, 603).toString())
        assertEquals(TitleId(TitleKind.SHOW, 1399), TitleId.parse("show:1399"))
        for (text in listOf("", "film", "film:", "film:0", "film:-3", "film:+3", "movie:603", "film:6o3", "show:1 ", "film:" + "9".repeat(30))) {
            assertNull(text, TitleId.parse(text))
        }
    }

    private companion object {
        const val V3_KEY = "0123456789abcdef0123456789abcdef"
        const val V4_TOKEN = "eyJhbGciOiJIUzI1NiJ9.eyJhdWQiOiJ0ZXN0In0.c2lnbmF0dXJl"

        const val TMDB_ERROR = """{"success":false,"status_code":7,"status_message":"Invalid API key: You must be granted a valid key."}"""

        const val MULTI_SEARCH = """
        {
          "page": 1,
          "results": [
            {
              "adult": false,
              "backdrop_path": "/fNG7i7RqMErkcqhohV2a6cV1Ehy.jpg",
              "id": 603,
              "title": "The Matrix",
              "original_language": "en",
              "original_title": "The Matrix",
              "overview": "Set in the 22nd century, a hacker learns the truth.",
              "poster_path": "/f89U3ADr1oiB1s9GkdPOEpXUk5H.jpg",
              "media_type": "movie",
              "genre_ids": [28, 878],
              "popularity": 96.5,
              "release_date": "1999-03-31",
              "video": false,
              "vote_average": 8.2,
              "vote_count": 25000
            },
            {
              "adult": false,
              "gender": 2,
              "id": 6384,
              "known_for_department": "Acting",
              "name": "Keanu Reeves",
              "original_name": "Keanu Reeves",
              "popularity": 60.1,
              "profile_path": "/4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg",
              "media_type": "person",
              "known_for": [
                {"id": 603, "title": "The Matrix", "media_type": "movie", "release_date": "1999-03-31", "vote_average": 8.2, "vote_count": 25000}
              ]
            },
            {
              "adult": false,
              "backdrop_path": "/suopoADq0k8YZr4dQXcU6pToj6s.jpg",
              "id": 1399,
              "name": "Game of Thrones",
              "original_name": "Game of Thrones",
              "overview": "Seven noble families fight for control of Westeros.",
              "poster_path": "/1XS1oqL89opfnbLl8WnZY1O1uJx.jpg",
              "media_type": "tv",
              "first_air_date": "2011-04-17",
              "vote_average": 8.4,
              "vote_count": 23000,
              "origin_country": ["US"]
            },
            {"id": 2344, "name": "The Matrix Collection", "media_type": "collection"}
          ],
          "total_pages": 1,
          "total_results": 4
        }
        """

        const val MULTI_SEARCH_UNRATED = """
        {"page":1,"results":[{"id":991,"title":"Obscure","media_type":"movie","overview":"","poster_path":null,
          "backdrop_path":null,"release_date":"","vote_average":0.0,"vote_count":0}],"total_pages":1,"total_results":1}
        """

        const val MOVIE_DETAILS = """
        {
          "adult": false,
          "backdrop_path": "/fNG7i7RqMErkcqhohV2a6cV1Ehy.jpg",
          "belongs_to_collection": {"id": 2344, "name": "The Matrix Collection"},
          "budget": 63000000,
          "genres": [{"id": 28, "name": "Action"}, {"id": 878, "name": "Science Fiction"}],
          "homepage": "http://www.warnerbros.com/matrix",
          "id": 603,
          "imdb_id": "tt0133093",
          "overview": "Set in the 22nd century, a hacker learns the truth.",
          "popularity": 96.5,
          "poster_path": "/f89U3ADr1oiB1s9GkdPOEpXUk5H.jpg",
          "release_date": "1999-03-31",
          "runtime": 136,
          "status": "Released",
          "tagline": "Welcome to the Real World.",
          "title": "The Matrix",
          "vote_average": 8.2,
          "vote_count": 25000,
          "credits": {
            "cast": [
              {"id": 2975, "name": "Laurence Fishburne", "character": "Morpheus", "profile_path": null, "order": 1},
              {"id": 6384, "name": "Keanu Reeves", "character": "Neo", "profile_path": "/4D0PpNI0kmP58hgrwGC3wCjxhnm.jpg", "order": 0}
            ],
            "crew": [{"id": 9340, "name": "Lana Wachowski", "job": "Director", "department": "Directing"}]
          },
          "videos": {
            "results": [
              {"iso_639_1": "en", "name": "Behind the scenes", "key": "aaaaaaaaaaa", "site": "YouTube", "size": 1080, "type": "Featurette", "official": true, "id": "v0"},
              {"iso_639_1": "en", "name": "Teaser", "key": "m8e-FF8MsqU", "site": "YouTube", "size": 1080, "type": "Teaser", "official": false, "id": "v1"},
              {"iso_639_1": "en", "name": "Official Trailer", "key": "vKQi3bBA1y8", "site": "YouTube", "size": 1080, "type": "Trailer", "official": true, "id": "v2"},
              {"iso_639_1": "en", "name": "Trailer elsewhere", "key": "zzz", "site": "Dailymotion", "size": 720, "type": "Trailer", "official": true, "id": "v3"}
            ]
          },
          "similar": {
            "page": 1,
            "results": [
              {"id": 604, "title": "The Matrix Reloaded", "release_date": "2003-05-15", "vote_average": 7.0, "vote_count": 10000, "poster_path": "/reloaded.jpg"}
            ],
            "total_pages": 1,
            "total_results": 1
          }
        }
        """

        const val TV_DETAILS = """
        {
          "backdrop_path": "/suopoADq0k8YZr4dQXcU6pToj6s.jpg",
          "episode_run_time": [60],
          "first_air_date": "2011-04-17",
          "genres": [{"id": 10765, "name": "Sci-Fi & Fantasy"}],
          "id": 1399,
          "name": "Game of Thrones",
          "number_of_episodes": 73,
          "number_of_seasons": 8,
          "overview": "Seven noble families fight for control of Westeros.",
          "poster_path": "/1XS1oqL89opfnbLl8WnZY1O1uJx.jpg",
          "seasons": [
            {"air_date": "2011-04-17", "episode_count": 10, "id": 3624, "name": "Season 1", "overview": "", "poster_path": "/s1.jpg", "season_number": 1, "vote_average": 8.3},
            {"air_date": "2010-12-05", "episode_count": 3, "id": 3627, "name": "Specials", "overview": "", "poster_path": null, "season_number": 0, "vote_average": 0.0}
          ],
          "tagline": "Winter Is Coming",
          "vote_average": 8.4,
          "vote_count": 23000,
          "credits": {"cast": [], "crew": []},
          "videos": {"results": []},
          "similar": {"page": 1, "results": [{"id": 94997, "name": "House of the Dragon", "first_air_date": "2022-08-21"}]}
        }
        """

        const val SEASON_DETAILS = """
        {
          "_id": "5256c89f19c2956ff6046d47",
          "air_date": "2011-04-17",
          "name": "Season 1",
          "overview": "Trouble is brewing in the Seven Kingdoms.",
          "id": 3624,
          "poster_path": "/s1.jpg",
          "season_number": 1,
          "episodes": [
            {"air_date": "2011-04-24", "episode_number": 2, "id": 63057, "name": "The Kingsroad", "overview": "", "runtime": null, "season_number": 1, "still_path": null, "vote_average": 0.0, "vote_count": 0},
            {"air_date": "2011-04-17", "episode_number": 1, "id": 63056, "name": "Winter Is Coming", "overview": "Jon Arryn is dead.", "runtime": 62, "season_number": 1, "still_path": "/e1.jpg", "vote_average": 8.1, "vote_count": 300}
          ]
        }
        """

        const val WATCH_PROVIDERS = """
        {
          "id": 603,
          "results": {
            "IN": {
              "link": "https://www.themoviedb.org/movie/603-the-matrix/watch?locale=IN",
              "flatrate": [
                {"logo_path": "/prime.jpg", "provider_id": 119, "provider_name": "Amazon Prime Video", "display_priority": 2},
                {"logo_path": "/netflix.jpg", "provider_id": 8, "provider_name": "Netflix", "display_priority": 0}
              ],
              "rent": [
                {"logo_path": null, "provider_id": 2, "provider_name": "Apple TV", "display_priority": 4},
                {"logo_path": "/prime.jpg", "provider_id": 119, "provider_name": "Amazon Prime Video", "display_priority": 2}
              ],
              "buy": [
                {"logo_path": null, "provider_id": 2, "provider_name": "Apple TV", "display_priority": 4}
              ]
            },
            "US": {
              "link": "https://www.themoviedb.org/movie/603-the-matrix/watch?locale=US",
              "flatrate": [{"logo_path": "/max.jpg", "provider_id": 1899, "provider_name": "Max", "display_priority": 1}]
            }
          }
        }
        """
    }
}
