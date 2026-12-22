package io.github.imrkhn03.cathode.library

import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.protocol.NowPlaying
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.time.ZoneId

class LibraryStores(
    val profiles: BlobStore,
    val watchlists: BlobStore,
    val history: BlobStore,
    val layouts: BlobStore,
)

/**
 * Everything the TV knows about titles and the people watching, wired so that deleting a profile or a
 * guest leaving also drops that profile's watchlist, history and rows.
 *
 * [searchSources] are the device's own: apps, settings pages, live channels, local media. Titles, people
 * and the YouTube link are added here. [settings] are the other parts of the app that join a backup.
 */
class Library(
    stores: LibraryStores,
    val titles: TitleSource,
    searchSources: List<SearchSource> = emptyList(),
    settings: Map<String, BlobStore> = emptyMap(),
    private val nowMs: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
    pinHasher: PinHasher = PinHasher(),
) {
    val watchlists = Watchlists(stores.watchlists)
    val history = ViewingHistory(stores.history, zone)
    val layouts = HomeLayouts(stores.layouts)
    val profiles = ProfileRegistry(stores.profiles, nowMs, pinHasher, dropData = ::forget)
    val search = UniversalSearch(listOf(TitleSearchSource(titles)) + searchSources + YouTubeSearchSource())
    val backup = Backup(profiles, watchlists, layouts, history, settings, nowMs)
    val features: List<Feature> = listOf(LibraryFeature(this), ProfilesFeature(profiles))

    /** Call with what the box sees playing, and with null when nothing is. */
    fun observe(nowPlaying: NowPlaying?) = history.observe(profiles.current.id, nowPlaying, nowMs())

    /** A failed where-to-watch lookup leaves the page without that section rather than without a page. */
    suspend fun titlePage(id: TitleId, region: String = DEFAULT_REGION): TitlePage = coroutineScope {
        val providers = async {
            try {
                titles.watchProviders(id, region)
            } catch (_: TitleSourceException) {
                null
            }
        }
        val details = titles.details(id)
        val whereToWatch = providers.await()
        TitlePage(
            details = details,
            whereToWatch = whereToWatch,
            playOn = whereToWatch?.providers.orEmpty().map { playOn(it, details.summary) },
            inWatchlist = watchlists.contains(profiles.current.id, id),
        )
    }

    /** False when the title was already on the current profile's list. */
    suspend fun addToWatchlist(id: TitleId): Boolean {
        val profileId = profiles.current.id
        if (watchlists.contains(profileId, id)) return false
        return watchlists.add(profileId, titles.details(id).summary, nowMs())
    }

    fun heroPicks(trending: List<TitleSummary>): List<HeroPick> {
        val profileId = profiles.current.id
        return heroPicks(history.continueWatching(profileId), watchlists.list(profileId), trending)
    }

    private fun forget(profileId: String) {
        watchlists.forget(profileId)
        history.forget(profileId)
        layouts.forget(profileId)
    }
}
