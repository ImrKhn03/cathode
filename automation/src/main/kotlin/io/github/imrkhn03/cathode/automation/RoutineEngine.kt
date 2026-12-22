package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.NowPlaying
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import java.time.ZoneId

@Serializable
enum class RunCause { TIME, EVENT, IDLE, PHRASE, MANUAL }

/** [step] counts the actions of [routine] from one. [routine] is the inner one when a routine ran another. */
@Serializable
data class ActionFailure(val routine: String, val step: Int, val message: String)

@Serializable
data class RunReport(
    val routine: String,
    val cause: RunCause,
    val startedAtMs: Long,
    val finishedAtMs: Long,
    val failures: List<ActionFailure> = emptyList(),
)

/**
 * Runs routines when their time comes, when something happens, and when asked. Each run is its own job in
 * [scope], so a routine that waits does not hold the others up, and a routine never overlaps itself.
 */
class RoutineEngine(
    private val routines: RoutineStore,
    private val sink: ActionSink,
    private val toasts: ToastQueue,
    private val attention: AttentionTracker,
    private val clock: WallClock,
    private val scope: CoroutineScope,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val graceMs: Long = 5 * MINUTE_MS,
) {
    private val lock = Any()
    private val runs = mutableMapOf<String, Job>()
    private val idleFired = mutableSetOf<Pair<String, Int>>()
    private var idleSinceMs = attention.state.value.lastInputMs
    private var checkedUntilMs = clock.nowMs() - 1
    private var lastPlaying: NowPlaying? = null
    private val finished = MutableSharedFlow<RunReport>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    @Volatile
    private var displayConnected = true

    @Volatile
    private var home = true

    val reports: SharedFlow<RunReport> get() = finished

    /** When the routine's clock next sets it off. Null when no timed trigger is switched on. */
    fun nextRunMs(routine: Routine): Long? {
        if (!routine.enabled) return null
        val now = clock.nowMs()
        val zone = zone()
        return routine.triggers.filterIsInstance<Trigger.At>().minOfOrNull { it.nextAfter(now, zone) }
    }

    /** When [tick] next has something to start, for a caller that sets an alarm instead of using [run]. */
    fun nextWakeMs(): Long? = synchronized(lock) {
        val enabled = routines.routines.value.filter { it.enabled }
        val zone = zone()
        val state = attention.state.value
        val timed = enabled.flatMap { it.triggers }.filterIsInstance<Trigger.At>().map { it.nextAfter(checkedUntilMs, zone) }
        val idle = enabled.takeUnless { state.playing }.orEmpty().flatMap { routine ->
            routine.triggers.filterIsInstance<Trigger.Idle>()
                .filter { state.lastInputMs != idleSinceMs || (routine.name to it.minutes) !in idleFired }
                .map { state.lastInputMs + it.minutes * MINUTE_MS }
        }
        (timed + idle).minOrNull()
    }

    /**
     * Starts every routine whose time or idle period has come since the last call, and returns their names.
     * A time missed by more than the grace period is skipped, so a TV that slept through 22:00 does not say
     * good night at breakfast.
     */
    fun tick(): List<String> {
        val now = clock.nowMs()
        val zone = zone()
        val enabled = routines.routines.value.filter { it.enabled }
        val due = synchronized(lock) {
            val from = maxOf(checkedUntilMs, now - graceMs)
            checkedUntilMs = now
            val timed = enabled.filter { routine ->
                routine.triggers.any { it is Trigger.At && it.nextAfter(from, zone) <= now }
            }
            timed.map { it to RunCause.TIME } + idleDue(enabled, now).map { it to RunCause.IDLE }
        }
        return due.filter { (routine, cause) -> allowed(routine, now, zone) && start(routine, cause) }.map { it.first.name }
    }

    fun onEvent(event: RoutineEvent): List<String> {
        when (event) {
            RoutineEvent.MEDIA_STARTED -> attention.setPlaying(true)
            RoutineEvent.MEDIA_PAUSED, RoutineEvent.MEDIA_STOPPED -> attention.setPlaying(false)
            RoutineEvent.DISPLAY_CONNECTED -> displayConnected = true
            RoutineEvent.DISPLAY_DISCONNECTED -> displayConnected = false
            RoutineEvent.PRESENCE_ARRIVED -> home = true
            RoutineEvent.PRESENCE_LEFT -> home = false
            RoutineEvent.CALL_STARTED, RoutineEvent.CALL_ENDED, RoutineEvent.MATCH_STARTED -> Unit
        }
        val now = clock.nowMs()
        val zone = zone()
        return routines.routines.value
            .filter { routine -> routine.enabled && routine.triggers.any { it is Trigger.On && it.event == event } }
            .filter { allowed(it, now, zone) && start(it, RunCause.EVENT) }
            .map { it.name }
    }

    /** Feeds every change of what is playing. The media events and the playing state both come from here. */
    fun onNowPlaying(nowPlaying: NowPlaying?): List<String> {
        val event = synchronized(lock) {
            mediaEvent(lastPlaying, nowPlaying).also { lastPlaying = nowPlaying }
        }
        return event?.let(::onEvent).orEmpty()
    }

    /** False when the routine is still running from an earlier start. */
    fun start(routine: Routine, cause: RunCause = RunCause.MANUAL): Boolean {
        val job = scope.launch(start = CoroutineStart.LAZY) { finished.emit(execute(routine, cause)) }
        val free = synchronized(lock) {
            (runs[routine.name]?.isCompleted != false).also { if (it) runs[routine.name] = job }
        }
        if (free) job.start() else job.cancel()
        return free
    }

    /** The name of the routine the phrase started, or null when no routine answers to it or it is running. */
    fun startPhrase(phrase: String): String? =
        routines.byPhrase(phrase)?.takeIf { start(it, RunCause.PHRASE) }?.name

    /** Runs the routine here and now. A failing action is written into the report and the rest still run. */
    suspend fun execute(routine: Routine, cause: RunCause = RunCause.MANUAL): RunReport {
        val startedAtMs = clock.nowMs()
        val progress = Progress()
        perform(routine, listOf(routine.name), progress)
        progress.volumeBeforeFade?.let { level -> quietly { sink.setVolume(level) } }
        return RunReport(routine.name, cause, startedAtMs, clock.nowMs(), progress.failures.toList())
    }

    /** Ticks whenever something is due. It never returns. */
    suspend fun run() {
        while (true) {
            val seen = routines.routines.value
            tick()
            val wake = nextWakeMs() ?: Long.MAX_VALUE
            val nap = (wake - clock.nowMs()).coerceIn(1, MAX_NAP_MS)
            withTimeoutOrNull(nap) { routines.routines.first { it !== seen } }
        }
    }

    private fun idleDue(enabled: List<Routine>, now: Long): List<Routine> {
        val state = attention.state.value
        if (state.lastInputMs != idleSinceMs) {
            idleSinceMs = state.lastInputMs
            idleFired.clear()
        }
        if (state.playing) return emptyList()
        val idleMs = now - state.lastInputMs
        return enabled.filter { routine ->
            routine.triggers.filterIsInstance<Trigger.Idle>()
                .filter { idleMs >= it.minutes * MINUTE_MS }
                .count { idleFired.add(routine.name to it.minutes) } > 0
        }
    }

    private fun allowed(routine: Routine, now: Long, zone: ZoneId): Boolean = routine.conditions.all { condition ->
        when (condition) {
            is Condition.Between -> condition.contains(now, zone)
            is Condition.Playing -> attention.state.value.playing == condition.playing
            is Condition.Display -> displayConnected == condition.connected
            is Condition.Presence -> home == condition.home
        }
    }

    private suspend fun perform(routine: Routine, chain: List<String>, progress: Progress) {
        routine.actions.forEachIndexed { index, action ->
            val problem = guarded({ it.message ?: it.javaClass.simpleName }) { act(routine, index + 1, action, chain, progress) }
            if (problem != null) progress.failures += ActionFailure(routine.name, index + 1, problem)
        }
    }

    private suspend fun act(routine: Routine, step: Int, action: RoutineAction, chain: List<String>, progress: Progress): String? =
        when (action) {
            is RoutineAction.Send -> refusal(sink.send(action.command))
            is RoutineAction.SetVolume -> refusal(sink.setVolume(action.level))
            is RoutineAction.FadeOut -> fadeOut(action.seconds * 1_000L, progress)
            is RoutineAction.LaunchApp -> refusal(sink.send(Command.Launch(action.packageName)))
            is RoutineAction.ShowToast -> {
                toasts.post(Toast(id = "routine:${routine.name}:$step", title = action.text))
                null
            }
            is RoutineAction.Scene -> refusal(sink.scene(action.name))
            is RoutineAction.Wait -> {
                delay(action.seconds * 1_000L)
                null
            }
            is RoutineAction.RunRoutine -> runNested(action.routine, chain, progress)
            RoutineAction.Pause -> refusal(sink.pause())
            RoutineAction.Resume -> refusal(sink.resume())
            RoutineAction.Reboot -> refusal(sink.reboot())
        }

    private suspend fun runNested(name: String, chain: List<String>, progress: Progress): String? {
        val target = routines.find(name) ?: return "There is no routine named $name"
        if (target.name in chain) return "${(chain + target.name).joinToString(" → ")} would never end"
        perform(target, chain + target.name, progress)
        return null
    }

    private suspend fun fadeOut(overMs: Long, progress: Progress): String? {
        val from = sink.volume()
        if (progress.volumeBeforeFade == null) progress.volumeBeforeFade = from
        var elapsedMs = 0L
        val faded = fadeSteps(from, overMs).all { step ->
            delay(step.atMs - elapsedMs)
            elapsedMs = step.atMs
            sink.setVolume(step.level)
        }
        return refusal(faded)
    }

    private fun refusal(done: Boolean): String? = if (done) null else "The TV could not do that"

    private class Progress {
        val failures = mutableListOf<ActionFailure>()
        var volumeBeforeFade: Int? = null
    }

    private companion object {
        // Short enough to catch a wall clock that was changed, and playback ending ahead of an idle deadline.
        const val MAX_NAP_MS = 60_000L
    }
}
