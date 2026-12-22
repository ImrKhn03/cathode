package io.github.imrkhn03.cathode.library

import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.protocol.NowPlaying
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import java.time.LocalDate
import java.time.ZoneOffset

class MemoryStore : BlobStore {
    private var bytes: ByteArray? = null
    var writes = 0
        private set

    override fun read(): ByteArray? = bytes

    override fun write(bytes: ByteArray) {
        this.bytes = bytes
        writes++
    }

    fun text(): String? = bytes?.decodeToString()
}

class TestClock(var now: Long = MONDAY) {
    fun advance(ms: Long) {
        now += ms
    }
}

class FakeTitles : TitleSource {
    var failure: TitleFailure? = null
    var providersFail = false
    val searched = mutableListOf<String>()
    val catalogue = listOf(MATRIX, STRANGER_THINGS, DUNE).associateBy { it.id }
    var people = listOf(PersonSummary(id = 6384, name = "Keanu Reeves", department = "Acting"))
    var trending = listOf(DUNE, STRANGER_THINGS)

    override suspend fun search(query: String): TitleSearch {
        check()
        searched += query
        return TitleSearch(
            titles = catalogue.values.filter { it.title.contains(query, ignoreCase = true) },
            people = people.filter { it.name.contains(query, ignoreCase = true) },
        )
    }

    override suspend fun details(id: TitleId): TitleDetails {
        check()
        val summary = catalogue[id] ?: throw TitleSourceException(TitleFailure.NOT_FOUND, "TMDB has no such title")
        return TitleDetails(summary = summary, genres = listOf("Science Fiction"))
    }

    override suspend fun season(showId: Long, number: Int): Season {
        check()
        return Season(showId = showId, number = number, name = "Season $number", episodes = listOf(Episode(1, "Pilot")))
    }

    override suspend fun trending(window: TrendingWindow): List<TitleSummary> {
        check()
        return trending
    }

    override suspend fun watchProviders(id: TitleId, region: String): WatchProviders {
        check()
        if (providersFail) throw TitleSourceException(TitleFailure.UNAVAILABLE, "TMDB could not be reached")
        return WatchProviders(region, listOf(WatchProvider(8, "Netflix", offers = listOf(WatchOffer.STREAM))))
    }

    private fun check() {
        failure?.let { throw TitleSourceException(it, "TMDB said no") }
    }
}

class TestLibrary(searchSources: List<SearchSource> = emptyList()) {
    val clock = TestClock()
    val titles = FakeTitles()
    val profileStore = MemoryStore()
    val watchlistStore = MemoryStore()
    val historyStore = MemoryStore()
    val layoutStore = MemoryStore()
    val adapters = MemoryStore()
    val library = Library(
        stores = LibraryStores(profileStore, watchlistStore, historyStore, layoutStore),
        titles = titles,
        searchSources = searchSources,
        settings = mapOf("adapters" to adapters),
        nowMs = { clock.now },
        zone = ZoneOffset.UTC,
        pinHasher = FAST_HASHER,
    )
    val profiles get() = library.profiles
    val libraryFeature get() = library.features.first { it.name == "library" }
    val profilesFeature get() = library.features.first { it.name == "profiles" }

    fun addKid(pin: String = "4821"): Profile {
        profiles.setPin(pin)
        val draft = ProfileDraft("Zoya", ProfileKind.KIDS, setOf("com.netflix.mediaclient"), dailyLimitMinutes = 60)
        return (profiles.create(draft) as ProfileEdit.Saved).profile
    }
}

fun playing(
    title: String?,
    positionMs: Long,
    durationMs: Long? = 100 * MINUTE,
    app: String = "com.netflix.mediaclient",
    playing: Boolean = true,
    speed: Float = 1f,
) = NowPlaying(app = app, title = title, durationMs = durationMs, positionMs = positionMs, playing = playing, speed = speed)

suspend fun refusedWith(code: ErrorCode, call: suspend () -> Any?) {
    try {
        call()
        fail("Expected $code")
    } catch (e: FeatureException) {
        assertEquals(code, e.code)
    }
}

val FAST_HASHER = PinHasher(iterations = 1_000)
val OWNER = Caller("d1", "Owner phone", DeviceRole.OWNER)
val HOUSEHOLD = Caller("d2", "Tablet", DeviceRole.HOUSEHOLD)

const val MINUTE = 60_000L
const val HOUR = 60 * MINUTE
val MONDAY: Long = LocalDate.of(2026, 12, 14).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

val MATRIX = TitleSummary(
    id = TitleId(TitleKind.FILM, 603),
    title = "The Matrix",
    year = 1999,
    posterUrl = "https://image.tmdb.org/t/p/w500/matrix.jpg",
    backdropUrl = "https://image.tmdb.org/t/p/w1280/matrix-wide.jpg",
    rating = 8.2,
)
val STRANGER_THINGS = TitleSummary(
    id = TitleId(TitleKind.SHOW, 66732),
    title = "Stranger Things",
    year = 2016,
    backdropUrl = "https://image.tmdb.org/t/p/w1280/stranger-wide.jpg",
)
val DUNE = TitleSummary(
    id = TitleId(TitleKind.FILM, 438631),
    title = "Dune",
    year = 2021,
    backdropUrl = "https://image.tmdb.org/t/p/w1280/dune-wide.jpg",
)
