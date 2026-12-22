package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.protocol.PowerAction
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.DateTimeException
import java.time.ZoneId

@Serializable
enum class RoutineEvent {
    MEDIA_STARTED,
    MEDIA_PAUSED,
    MEDIA_STOPPED,
    DISPLAY_CONNECTED,
    DISPLAY_DISCONNECTED,
    PRESENCE_ARRIVED,
    PRESENCE_LEFT,
    CALL_STARTED,
    CALL_ENDED,
    MATCH_STARTED,
}

@Serializable
sealed interface Trigger {
    /** A null [zone] means the TV's own time zone. */
    @Serializable
    @SerialName("time")
    data class At(
        val hour: Int,
        val minute: Int = 0,
        val days: Set<Day> = Day.ALL,
        val zone: String? = null,
    ) : Trigger

    @Serializable
    @SerialName("phrase")
    data class Phrase(val phrase: String) : Trigger

    @Serializable
    @SerialName("event")
    data class On(val event: RoutineEvent) : Trigger

    @Serializable
    @SerialName("idle")
    data class Idle(val minutes: Int) : Trigger
}

/** Conditions hold back automatic triggers only. Running a routine by name or by phrase ignores them. */
@Serializable
sealed interface Condition {
    /** From the first time up to, but not including, the second. A window may run past midnight. */
    @Serializable
    @SerialName("between")
    data class Between(
        val fromHour: Int,
        val fromMinute: Int = 0,
        val toHour: Int,
        val toMinute: Int = 0,
        val zone: String? = null,
    ) : Condition

    @Serializable
    @SerialName("playing")
    data class Playing(val playing: Boolean = true) : Condition

    @Serializable
    @SerialName("display")
    data class Display(val connected: Boolean = true) : Condition

    @Serializable
    @SerialName("presence")
    data class Presence(val home: Boolean = true) : Condition
}

@Serializable
sealed interface RoutineAction {
    @Serializable
    @SerialName("command")
    data class Send(val command: Command) : RoutineAction

    @Serializable
    @SerialName("volume")
    data class SetVolume(val level: Int) : RoutineAction

    /** Fades to silence. The level it started from returns when the routine ends, so the next wake is not silent. */
    @Serializable
    @SerialName("fade")
    data class FadeOut(val seconds: Int) : RoutineAction

    @Serializable
    @SerialName("launch")
    data class LaunchApp(val packageName: String) : RoutineAction

    @Serializable
    @SerialName("toast")
    data class ShowToast(val text: String) : RoutineAction

    @Serializable
    @SerialName("scene")
    data class Scene(val name: String) : RoutineAction

    @Serializable
    @SerialName("wait")
    data class Wait(val seconds: Int) : RoutineAction

    @Serializable
    @SerialName("run")
    data class RunRoutine(val routine: String) : RoutineAction

    @Serializable
    @SerialName("pause")
    data object Pause : RoutineAction

    @Serializable
    @SerialName("resume")
    data object Resume : RoutineAction

    @Serializable
    @SerialName("reboot")
    data object Reboot : RoutineAction
}

/** [enabled] switches the triggers off. A routine that is off still runs when asked for by name. */
@Serializable
data class Routine(
    val name: String,
    val triggers: List<Trigger> = emptyList(),
    val conditions: List<Condition> = emptyList(),
    val actions: List<RoutineAction>,
    val enabled: Boolean = true,
)

class InvalidRoutineException(message: String) : IllegalArgumentException(message)

fun Routine.validated(): Routine {
    val routine = copy(name = name.trim())
    val problem = when {
        routine.name.isEmpty() -> "A routine needs a name"
        routine.name.length > MAX_NAME_LENGTH -> "A routine name can be at most $MAX_NAME_LENGTH characters"
        actions.isEmpty() -> "A routine needs at least one action"
        actions.size > MAX_ACTIONS -> "A routine can have at most $MAX_ACTIONS actions"
        triggers.size > MAX_TRIGGERS -> "A routine can have at most $MAX_TRIGGERS triggers"
        else -> triggers.firstNotNullOfOrNull { it.problem() }
            ?: conditions.firstNotNullOfOrNull { it.problem() }
            ?: actions.firstNotNullOfOrNull { it.problem(routine.name) }
    }
    if (problem != null) throw InvalidRoutineException(problem)
    return routine
}

internal fun normalisePhrase(phrase: String): String =
    phrase.lowercase()
        .map { if (it.isLetterOrDigit()) it else ' ' }
        .joinToString("")
        .split(' ')
        .filter { it.isNotEmpty() }
        .joinToString(" ")

internal fun sameName(a: String, b: String): Boolean = a.trim().equals(b.trim(), ignoreCase = true)

/** The change between two readings of what is playing, as the event a routine can wait for. */
fun mediaEvent(before: NowPlaying?, after: NowPlaying?): RoutineEvent? = when {
    after == null -> RoutineEvent.MEDIA_STOPPED.takeIf { before != null }
    after.playing -> RoutineEvent.MEDIA_STARTED.takeIf { before?.playing != true }
    else -> RoutineEvent.MEDIA_PAUSED.takeIf { before?.playing == true }
}

const val GOOD_NIGHT = "Good night"
const val MOVIE_NIGHT = "Movie night"
const val WEEKLY_REBOOT = "Weekly reboot"

/** The routines a new TV starts with. They are stored like any other, so the user can change or remove them. */
fun builtInRoutines(movieApp: String = "com.netflix.mediaclient"): List<Routine> = listOf(
    Routine(
        name = GOOD_NIGHT,
        triggers = listOf(Trigger.Phrase(GOOD_NIGHT)),
        actions = listOf(
            RoutineAction.FadeOut(seconds = 30),
            RoutineAction.Pause,
            RoutineAction.Send(Command.Power(PowerAction.STANDBY)),
        ),
    ),
    Routine(
        name = MOVIE_NIGHT,
        triggers = listOf(Trigger.Phrase(MOVIE_NIGHT)),
        actions = listOf(RoutineAction.Scene(MOVIE_NIGHT), RoutineAction.LaunchApp(movieApp)),
    ),
    Routine(
        name = WEEKLY_REBOOT,
        triggers = listOf(Trigger.At(hour = 4, days = setOf(Day.SUNDAY))),
        conditions = listOf(Condition.Playing(false)),
        actions = listOf(RoutineAction.Reboot),
    ),
)

internal fun timeProblem(hour: Int, minute: Int): String? =
    "A time of day runs from 00:00 to 23:59".takeIf { hour !in 0..23 || minute !in 0..59 }

internal fun zoneProblem(zone: String?): String? {
    if (zone == null) return null
    return try {
        ZoneId.of(zone)
        null
    } catch (_: DateTimeException) {
        "There is no time zone named $zone"
    }
}

internal fun isActing(command: Command): Boolean = when (command) {
    Command.ListApps, is Command.AppIcon, Command.GetStatus, is Command.Preview, Command.GetNowPlaying, Command.Artwork -> false
    else -> true
}

private fun Trigger.problem(): String? = when (this) {
    is Trigger.At -> timeProblem(hour, minute)
        ?: "A timed trigger needs at least one day".takeIf { days.isEmpty() }
        ?: zoneProblem(zone)
    is Trigger.Phrase -> "A phrase needs between 1 and $MAX_NAME_LENGTH characters with a letter or digit"
        .takeIf { normalisePhrase(phrase).isEmpty() || phrase.length > MAX_NAME_LENGTH }
    is Trigger.On -> null
    is Trigger.Idle -> "Idle time must be between 1 and $MAX_IDLE_MINUTES minutes".takeIf { minutes !in 1..MAX_IDLE_MINUTES }
}

private fun Condition.problem(): String? = when (this) {
    is Condition.Between -> timeProblem(fromHour, fromMinute)
        ?: timeProblem(toHour, toMinute)
        ?: "A time window cannot start and end at the same minute".takeIf { fromHour == toHour && fromMinute == toMinute }
        ?: zoneProblem(zone)
    is Condition.Playing, is Condition.Display, is Condition.Presence -> null
}

private fun RoutineAction.problem(routineName: String): String? = when (this) {
    is RoutineAction.Send -> "A routine cannot send a command that only reads".takeIf { !isActing(command) }
    is RoutineAction.SetVolume -> "Volume must be between 0 and $MAX_VOLUME".takeIf { level !in 0..MAX_VOLUME }
    is RoutineAction.FadeOut -> "A fade lasts between 1 and $MAX_FADE_SECONDS seconds".takeIf { seconds !in 1..MAX_FADE_SECONDS }
    is RoutineAction.LaunchApp -> "Choose an app to launch".takeIf { packageName.isBlank() }
    is RoutineAction.ShowToast -> "A toast needs between 1 and $MAX_TOAST_LENGTH characters"
        .takeIf { text.isBlank() || text.length > MAX_TOAST_LENGTH }
    is RoutineAction.Scene -> "Choose a scene".takeIf { name.isBlank() }
    is RoutineAction.Wait -> "A wait lasts between 1 and $MAX_WAIT_SECONDS seconds".takeIf { seconds !in 1..MAX_WAIT_SECONDS }
    is RoutineAction.RunRoutine -> when {
        routine.isBlank() -> "Choose a routine to run"
        sameName(routine, routineName) -> "A routine cannot run itself"
        else -> null
    }
    RoutineAction.Pause, RoutineAction.Resume, RoutineAction.Reboot -> null
}

private const val MAX_NAME_LENGTH = 60
private const val MAX_ACTIONS = 50
private const val MAX_TRIGGERS = 20
private const val MAX_IDLE_MINUTES = 1440
private const val MAX_VOLUME = 100
private const val MAX_FADE_SECONDS = 600
private const val MAX_WAIT_SECONDS = 3600
private const val MAX_TOAST_LENGTH = 200
