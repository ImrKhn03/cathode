package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.protocol.Command
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

@Serializable
enum class MatchStatus { SCHEDULED, LIVE, FINISHED, POSTPONED }

/** Scores are text so a cricket "182/4" fits as well as a football "2". [detail] is the minute, over or period. */
@Serializable
data class Match(
    val id: String,
    val competition: String,
    val home: String,
    val away: String,
    val homeScore: String? = null,
    val awayScore: String? = null,
    val status: MatchStatus,
    val startsAtMs: Long,
    val detail: String? = null,
    val watchUri: String? = null,
    val watchApp: String? = null,
) {
    fun involves(team: String): Boolean = sameName(home, team) || sameName(away, team)

    /** What "switch to it" does: the match's own link when the feed gave one, else the app that shows it. */
    fun switchCommand(): Command? =
        watchUri?.let { Command.Open(it, title = "$home v $away") } ?: watchApp?.let { Command.Launch(it) }
}

/** Throws when the scores cannot be had right now. */
fun interface ScoreSource {
    suspend fun matches(): List<Match>
}

class FeedException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Reads `{"matches": [...]}` or a bare list. Each match needs `home`, `away`, `status` (scheduled, live,
 * finished or postponed) and `start` (ISO-8601 with an offset, or epoch milliseconds). `id`, `competition`,
 * `homeScore`, `awayScore`, `detail`, `watch` (an http or https link) and `app` (a package name) are optional.
 * An entry that does not fit is left out. A feed that is not this shape at all throws [FeedException].
 */
fun parseScoreFeed(text: String): List<Match> {
    val root = try {
        AutomationJson.parseToJsonElement(text)
    } catch (e: SerializationException) {
        throw FeedException("The score feed is not JSON", e)
    }
    val entries = when (root) {
        is JsonArray -> root
        is JsonObject -> root["matches"] as? JsonArray
        else -> null
    } ?: throw FeedException("The score feed has no list of matches")
    return entries.take(MAX_MATCHES).mapNotNull { (it as? JsonObject)?.let(::parseMatch) }.distinctBy { it.id }
}

class JsonFeedScoreSource(
    private val url: () -> String?,
    private val fetch: suspend (url: String) -> String,
) : ScoreSource {
    override suspend fun matches(): List<Match> = url()?.let { parseScoreFeed(fetch(it)) }.orEmpty()
}

@Serializable
data class TickerSettings(val feedUrl: String? = null, val teams: List<String> = emptyList())

fun TickerSettings.validated(): TickerSettings {
    val url = feedUrl?.trim()?.ifEmpty { null }
    val named = teams.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
    require(url == null || isWebLink(url)) { "The score feed must be an http or https link" }
    require(named.all { it.length <= MAX_TEXT }) { "A team name can be at most $MAX_TEXT characters" }
    require(named.size <= MAX_TEAMS) { "At most $MAX_TEAMS teams can be followed" }
    return TickerSettings(url, named)
}

fun TickerSettings.following(team: String): TickerSettings = copy(teams = teams + team)

fun TickerSettings.unfollowing(team: String): TickerSettings = copy(teams = teams.filterNot { sameName(it, team) })

fun tickerSettings(store: BlobStore): Stored<TickerSettings> =
    Stored(store, TickerSettings.serializer(), TickerSettings(), TickerSettings::validated)

/** The followed teams' matches in the order the corner widget shows them: live, then upcoming, then over. */
fun followedMatches(matches: List<Match>, teams: Collection<String>): List<Match> =
    matches
        .filter { match -> teams.any(match::involves) }
        .sortedWith(
            compareBy<Match> { STATUS_ORDER.indexOf(it.status) }
                .thenBy { if (it.status == MatchStatus.FINISHED) -it.startsAtMs else it.startsAtMs },
        )

fun tickerLine(match: Match, zone: ZoneId, nowMs: Long): String = when (match.status) {
    MatchStatus.LIVE -> listOfNotNull(match.scoreLine(), match.detail).joinToString(SEPARATOR)
    MatchStatus.FINISHED -> match.scoreLine() + SEPARATOR + "Final"
    MatchStatus.POSTPONED -> "${match.home} v ${match.away}" + SEPARATOR + "Postponed"
    MatchStatus.SCHEDULED -> {
        val start = Instant.ofEpochMilli(match.startsAtMs).atZone(zone)
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val format = if (start.toLocalDate() == today) TIME else DAY_AND_TIME
        "${match.home} v ${match.away}" + SEPARATOR + format.format(start)
    }
}

/** [lateStartMs] is how long a kick-off may run late and still be polled for at the fast rate. */
data class PollPolicy(
    val idleMs: Long = 5 * MINUTE_MS,
    val liveMs: Long = 30_000,
    val maxMs: Long = 30 * MINUTE_MS,
    val lateStartMs: Long = 15 * MINUTE_MS,
)

/**
 * How long to wait before asking again. A followed match in play is polled fast, one about to start is
 * polled at its start time, and each failure in a row doubles the wait up to the longest one.
 */
fun nextPollDelayMs(policy: PollPolicy, failures: Int, followedLive: Boolean, nextFollowedStartInMs: Long? = null): Long {
    val base = when {
        followedLive -> policy.liveMs
        nextFollowedStartInMs != null -> nextFollowedStartInMs.coerceIn(policy.liveMs, policy.idleMs)
        else -> policy.idleMs
    }
    if (failures <= 0) return base
    return (base shl failures.coerceAtMost(MAX_DOUBLINGS)).coerceAtMost(policy.maxMs)
}

/**
 * Keeps [matches] fresh and announces a followed team's match the first time it is seen in play, with a toast
 * whose action switches to it.
 */
class ScoreWatcher(
    private val source: ScoreSource,
    private val settings: StateFlow<TickerSettings>,
    private val toasts: ToastQueue,
    private val clock: WallClock,
    private val policy: PollPolicy = PollPolicy(),
    private val onMatchStarted: suspend (Match) -> Unit = {},
) {
    private val latest = MutableStateFlow<List<Match>>(emptyList())
    private var failures = 0
    private var announced = setOf<String>()

    val matches: StateFlow<List<Match>> get() = latest

    /** Asks the source once and returns how long to wait before asking again. */
    suspend fun poll(): Long {
        val fetched = guarded<List<Match>?>({ null }) { source.matches() }
        if (fetched == null) {
            failures++
        } else {
            failures = 0
            latest.value = fetched
        }
        val now = clock.nowMs()
        val followed = followedMatches(latest.value, settings.value.teams)
        if (fetched != null) announce(followed.filter { it.status == MatchStatus.LIVE })
        val upcoming = followed
            .filter { it.status == MatchStatus.SCHEDULED && it.startsAtMs >= now - policy.lateStartMs }
            .minOfOrNull { it.startsAtMs - now }
        return nextPollDelayMs(policy, failures, followed.any { it.status == MatchStatus.LIVE }, upcoming)
    }

    /** Polls for good, and at once when the followed teams or the feed change. It never returns. */
    suspend fun run() {
        while (true) {
            val seen = settings.value
            val wait = poll()
            withTimeoutOrNull(wait) { settings.first { it != seen } }
        }
    }

    private suspend fun announce(live: List<Match>) {
        val fresh = live.filter { it.id !in announced }
        announced = live.map { it.id }.toSet()
        for (match in fresh) {
            toasts.post(
                Toast(
                    id = "match:${match.id}",
                    title = "${match.home} v ${match.away} has started",
                    body = match.competition.ifEmpty { null },
                    durationMs = MATCH_TOAST_MS,
                    action = match.switchCommand()?.let { ToastAction("Switch to it", it) },
                ),
            )
            onMatchStarted(match)
        }
    }
}

private fun Match.scoreLine(): String =
    listOfNotNull(home, homeScore).joinToString(" ") + " – " + listOfNotNull(awayScore, away).joinToString(" ")

private fun parseMatch(entry: JsonObject): Match? {
    val home = entry.text("home") ?: return null
    val away = entry.text("away") ?: return null
    val status = entry.text("status")?.let { name -> MatchStatus.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }
        ?: return null
    val startsAtMs = entry.text("start")?.let(::epochMs) ?: return null
    val competition = entry.text("competition").orEmpty()
    return Match(
        id = entry.text("id") ?: "$competition|$home|$away|$startsAtMs",
        competition = competition,
        home = home,
        away = away,
        homeScore = entry.text("homeScore"),
        awayScore = entry.text("awayScore"),
        status = status,
        startsAtMs = startsAtMs,
        detail = entry.text("detail"),
        watchUri = entry.text("watch", MAX_LINK)?.takeIf(::isWebLink),
        watchApp = entry.text("app")?.takeIf(PACKAGE_NAME::matches),
    )
}

private fun JsonObject.text(key: String, maxLength: Int = MAX_TEXT): String? =
    (this[key] as? JsonPrimitive)
        ?.takeUnless { it is JsonNull }
        ?.content
        ?.trim()
        ?.takeIf { it.isNotEmpty() && it.length <= maxLength }

private fun epochMs(text: String): Long? =
    text.toLongOrNull() ?: try {
        OffsetDateTime.parse(text).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }

internal fun isWebLink(text: String): Boolean =
    text.length <= MAX_LINK &&
        (text.startsWith("https://") || text.startsWith("http://")) &&
        text.none { it.isWhitespace() || it.isISOControl() }

private val STATUS_ORDER = listOf(MatchStatus.LIVE, MatchStatus.SCHEDULED, MatchStatus.FINISHED, MatchStatus.POSTPONED)
private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
private val DAY_AND_TIME = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.ENGLISH)
private const val SEPARATOR = " · "
private const val MATCH_TOAST_MS = 10_000L
private const val MAX_MATCHES = 200
private const val MAX_TEAMS = 50
private const val MAX_TEXT = 80
private const val MAX_LINK = 2048
private const val MAX_DOUBLINGS = 16
