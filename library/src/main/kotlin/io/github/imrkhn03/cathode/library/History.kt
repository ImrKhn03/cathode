package io.github.imrkhn03.cathode.library

import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.protocol.NowPlaying
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

@Serializable
data class ContinueWatching(
    val app: String,
    val title: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtMs: Long,
)

@Serializable
data class ProfileHistory(
    val continueWatching: List<ContinueWatching> = emptyList(),
    /** Milliseconds watched, by the Monday that starts the week and then by app. */
    val weeks: Map<String, Map<String, Long>> = emptyMap(),
)

@Serializable
data class AppHours(val app: String, val hours: Double)

@Serializable
data class ProfileHours(val profileId: String, val totalHours: Double, val apps: List<AppHours>)

@Serializable
data class WeekStats(val weekStart: String, val profiles: List<ProfileHours>)

/**
 * Continue watching and viewing time, both built from what the box saw playing. Feed [observe] on every
 * change of what is playing and about once a minute while something plays, with null when nothing does.
 */
class ViewingHistory(store: BlobStore, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val histories = PerProfile(store, ProfileHistory.serializer(), ProfileHistory())
    private val lock = Any()
    private var last: Observation? = null

    val all: StateFlow<Map<String, ProfileHistory>> get() = histories.all

    fun observe(profileId: String, nowPlaying: NowPlaying?, atMs: Long) = synchronized(lock) {
        val previous = last
        last = nowPlaying?.let { Observation(profileId, it, atMs) }
        if (previous != null) {
            val watched = watchedMs(previous, nowPlaying, atMs)
            if (watched > 0) {
                histories.update(previous.profileId) {
                    it.copy(weeks = it.weeks.crediting(previous.playing.app, watched, atMs, zone))
                }
            }
        }
        if (nowPlaying != null) {
            histories.update(profileId) { it.copy(continueWatching = it.continueWatching.observing(nowPlaying, atMs)) }
        }
    }

    fun continueWatching(profileId: String): List<ContinueWatching> = histories[profileId].continueWatching

    /** The latest [weeks] weeks that have any viewing, newest first, apps by most watched. */
    fun weeklyStats(weeks: Int = DEFAULT_STATS_WEEKS): List<WeekStats> {
        val all = histories.all.value
        return all.values.flatMap { it.weeks.keys }.distinct().sortedDescending().take(weeks).map { week ->
            WeekStats(
                weekStart = week,
                profiles = all.mapNotNull { (profileId, history) ->
                    val byApp = history.weeks[week]?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    ProfileHours(
                        profileId = profileId,
                        totalHours = hours(byApp.values.sum()),
                        apps = byApp.entries.sortedByDescending { it.value }.map { AppHours(it.key, hours(it.value)) },
                    )
                }.sortedBy { it.profileId },
            )
        }
    }

    fun forget(profileId: String) = histories.forget(profileId)

    internal fun keepOnly(profileIds: Set<String>) = histories.keepOnly(profileIds)

    companion object {
        const val DEFAULT_STATS_WEEKS = 8
    }
}

internal data class Observation(val profileId: String, val playing: NowPlaying, val atMs: Long)

/**
 * Time between two observations counts when the first was playing. Across a longer silence only an
 * advance of the same title's position is believed, so a box that was off does not count as watching.
 */
internal fun watchedMs(previous: Observation, next: NowPlaying?, atMs: Long): Long {
    if (!previous.playing.playing) return 0
    val elapsed = atMs - previous.atMs
    if (elapsed <= 0) return 0
    if (elapsed <= MAX_UNOBSERVED_MS) return elapsed
    if (next == null || next.app != previous.playing.app || next.title != previous.playing.title) return 0
    val speed = previous.playing.speed.takeIf { it > 0f } ?: 1f
    val advanced = ((next.positionMs - previous.playing.positionMs) / speed.toDouble()).toLong()
    return advanced.coerceIn(0, elapsed)
}

internal fun List<ContinueWatching>.observing(playing: NowPlaying, atMs: Long): List<ContinueWatching> {
    val title = playing.title?.trim().orEmpty()
    val duration = playing.durationMs ?: return this
    if (title.isEmpty() || duration < MIN_DURATION_MS) return this
    val known = firstOrNull { it.app == playing.app && it.title == title }
    val others = if (known == null) this else this - known
    return when {
        playing.positionMs * 100 >= duration * FINISHED_PERCENT -> others
        playing.positionMs < MIN_PLAYED_MS -> this
        known?.positionMs == playing.positionMs && known.durationMs == duration -> this
        else -> (others + ContinueWatching(playing.app, title, playing.positionMs, duration, atMs))
            .sortedByDescending { it.updatedAtMs }
            .take(MAX_CONTINUE_WATCHING)
    }
}

internal fun weekStart(atMs: Long, zone: ZoneId): LocalDate =
    Instant.ofEpochMilli(atMs).atZone(zone).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

/** [watchedMs] is taken to end at [endMs], so viewing that runs past Monday midnight is split between the weeks. */
internal fun Map<String, Map<String, Long>>.crediting(
    app: String,
    watchedMs: Long,
    endMs: Long,
    zone: ZoneId,
): Map<String, Map<String, Long>> {
    val week = weekStart(endMs, zone)
    val sinceWeekBegan = endMs - week.atStartOfDay(zone).toInstant().toEpochMilli()
    val thisWeek = minOf(watchedMs, sinceWeekBegan)
    return adding(week.toString(), app, thisWeek)
        .adding(week.minusWeeks(1).toString(), app, watchedMs - thisWeek)
        .entries.sortedByDescending { it.key }.take(MAX_WEEKS_KEPT)
        .associate { it.key to it.value }
}

private fun Map<String, Map<String, Long>>.adding(week: String, app: String, ms: Long): Map<String, Map<String, Long>> {
    if (ms <= 0) return this
    val byApp = this[week].orEmpty()
    return this + (week to byApp + (app to (byApp[app] ?: 0L) + ms))
}

private fun hours(ms: Long): Double = Math.round(ms / (MS_PER_HOUR / 100.0)) / 100.0

internal const val MAX_UNOBSERVED_MS = 5 * 60_000L
internal const val MIN_DURATION_MS = 5 * 60_000L
internal const val MIN_PLAYED_MS = 60_000L
internal const val FINISHED_PERCENT = 95
internal const val MAX_CONTINUE_WATCHING = 30
internal const val MAX_WEEKS_KEPT = 52
private const val MS_PER_HOUR = 3_600_000L
