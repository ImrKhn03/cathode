package io.github.imrkhn03.cathode.library

import io.github.imrkhn03.cathode.pairing.BlobStore
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class HomeRowKind(val title: String) {
    CONTINUE_WATCHING("Continue watching"),
    FAVOURITE_APPS("Favourite apps"),
    WATCHLIST("Watchlist"),
    TRENDING("Trending on your services"),
    LIVE_NOW("Live now"),
    MUSIC_AND_PODCASTS("Music and podcasts"),
    GAMES("Games"),
    FROM_YOUR_PHONE("From your phone"),
    SMART_HOME("Smart home"),
}

@Serializable
data class HomeRow(val kind: HomeRowKind, val hidden: Boolean = false, val pinned: Boolean = false)

@Serializable
data class HomeLayout(val rows: List<HomeRow>) {
    /** What the home screen draws: pinned rows first, hidden rows left out. */
    fun visible(): List<HomeRowKind> = rows.filterNot { it.hidden }.sortedByDescending { it.pinned }.map { it.kind }

    /** [toIndex] past the end means last. */
    fun moving(kind: HomeRowKind, toIndex: Int): HomeLayout {
        val row = rows.firstOrNull { it.kind == kind } ?: return this
        if (toIndex < 0) return this
        val rest = rows - row
        return HomeLayout(rest.take(toIndex) + row + rest.drop(toIndex))
    }

    fun hiding(kind: HomeRowKind, hidden: Boolean): HomeLayout = changing(kind) { it.copy(hidden = hidden) }

    fun pinning(kind: HomeRowKind, pinned: Boolean): HomeLayout = changing(kind) { it.copy(pinned = pinned) }

    private fun changing(kind: HomeRowKind, change: (HomeRow) -> HomeRow): HomeLayout =
        HomeLayout(rows.map { if (it.kind == kind) change(it) else it })

    companion object {
        val DEFAULT = HomeLayout(HomeRowKind.entries.map { HomeRow(it) })

        /** Every row exactly once: the first mention of a row wins, and rows left out follow in their usual order. */
        fun of(rows: List<HomeRow>): HomeLayout {
            val listed = rows.distinctBy { it.kind }
            val mentioned = listed.map { it.kind }.toSet()
            return HomeLayout(listed + DEFAULT.rows.filterNot { it.kind in mentioned })
        }
    }
}

class HomeLayouts(store: BlobStore) {
    private val layouts = PerProfile(store, HomeLayout.serializer(), HomeLayout.DEFAULT)

    val all: StateFlow<Map<String, HomeLayout>> get() = layouts.all

    fun layout(profileId: String): HomeLayout = HomeLayout.of(layouts[profileId].rows)

    fun set(profileId: String, layout: HomeLayout) {
        layouts.update(profileId) { HomeLayout.of(layout.rows) }
    }

    fun forget(profileId: String) = layouts.forget(profileId)

    internal fun saved(): Map<String, HomeLayout> = layouts.saved()

    internal fun restore(saved: Map<String, HomeLayout>) =
        layouts.restore(saved.mapValues { (_, layout) -> HomeLayout.of(layout.rows) })
}

@Serializable
sealed interface HeroPick {
    @Serializable
    @SerialName("resume")
    data class Resume(val entry: ContinueWatching) : HeroPick

    @Serializable
    @SerialName("watchlist")
    data class FromWatchlist(val title: TitleSummary) : HeroPick

    @Serializable
    @SerialName("trending")
    data class Trending(val title: TitleSummary) : HeroPick
}

/**
 * The banner's rotation: one from each of Continue watching, the watchlist and trending in turn, so no
 * single row fills it. Titles need backdrop art to be shown full width, and a title appears once.
 */
fun heroPicks(
    continueWatching: List<ContinueWatching>,
    watchlist: List<WatchlistItem>,
    trending: List<TitleSummary>,
    limit: Int = HERO_PICKS,
): List<HeroPick> {
    val listed = watchlist.map { it.title }.filter { it.backdropUrl != null }
    val listedIds = listed.map { it.id }.toSet()
    val lanes = listOf(
        continueWatching.map(HeroPick::Resume),
        listed.map(HeroPick::FromWatchlist),
        trending.filter { it.backdropUrl != null && it.id !in listedIds }.map(HeroPick::Trending),
    )
    val rounds = lanes.maxOf { it.size }
    return (0 until rounds).flatMap { round -> lanes.mapNotNull { it.getOrNull(round) } }.take(limit)
}

/** The pick on screen at [nowMs] when each one stays up for [dwellMs]. */
fun heroAt(picks: List<HeroPick>, nowMs: Long, dwellMs: Long = HERO_DWELL_MS): HeroPick? =
    if (picks.isEmpty()) null else picks[Math.floorMod(nowMs / dwellMs, picks.size.toLong()).toInt()]

const val HERO_PICKS = 6
const val HERO_DWELL_MS = 8_000L
