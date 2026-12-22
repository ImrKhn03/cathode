package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.PowerAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

data class VolumeStep(val atMs: Long, val level: Int)

/**
 * The volume changes that take [fromLevel] down to silence in a straight line over [overMs]: one step per
 * level, each at the moment the line crosses it, so the last one lands exactly at the end.
 */
fun fadeSteps(fromLevel: Int, overMs: Long): List<VolumeStep> =
    (1..fromLevel).map { step -> VolumeStep(atMs = overMs.coerceAtLeast(0) * step / fromLevel, level = fromLevel - step) }

@Serializable
data class SleepTimerState(val endsAtMs: Long? = null, val fading: Boolean = false)

/**
 * Counts down, fades the volume over the last [fadeMs], then pauses and puts the TV in standby. The volume
 * the fade started from is put back afterwards, and whenever the timer is extended or cancelled mid-fade.
 */
class SleepTimer(
    private val sink: ActionSink,
    private val clock: WallClock,
    private val scope: CoroutineScope,
    private val fadeMs: Long = 60_000,
) {
    private val lock = Any()
    private var countdown: Job? = null
    private var fadedFrom: Int? = null
    private val current = MutableStateFlow(SleepTimerState())

    val state: StateFlow<SleepTimerState> get() = current

    /** Milliseconds left, refreshed every [everyMs]. Null while no timer runs. */
    fun remaining(everyMs: Long = 1_000): Flow<Long?> = channelFlow {
        current.collectLatest { state ->
            val endsAtMs = state.endsAtMs
            if (endsAtMs == null) {
                send(null)
            } else {
                while (true) {
                    val left = (endsAtMs - clock.nowMs()).coerceAtLeast(0)
                    send(left)
                    if (left == 0L) break
                    delay(minOf(everyMs, left))
                }
            }
        }
    }

    fun start(durationMs: Long) {
        require(durationMs > 0) { "A sleep timer needs some time to run" }
        arm(clock.nowMs() + durationMs)
    }

    fun extend(byMs: Long): Boolean = synchronized(lock) {
        val endsAtMs = current.value.endsAtMs ?: return false
        arm(endsAtMs + byMs)
        true
    }

    fun cancel(): Boolean = synchronized(lock) {
        if (current.value.endsAtMs == null) return false
        countdown?.cancel()
        countdown = null
        val restore = takeFadedFrom()
        current.value = SleepTimerState()
        if (restore != null) scope.launch { quietly { sink.setVolume(restore) } }
        true
    }

    private fun arm(endsAtMs: Long) = synchronized(lock) {
        countdown?.cancel()
        val restore = takeFadedFrom()
        current.value = SleepTimerState(endsAtMs)
        countdown = scope.launch {
            if (restore != null) quietly { sink.setVolume(restore) }
            countDown(endsAtMs)
        }
    }

    private fun takeFadedFrom(): Int? = fadedFrom.also { fadedFrom = null }

    private suspend fun countDown(endsAtMs: Long) {
        delay(endsAtMs - fadeMs - clock.nowMs())
        val from = guarded({ 0 }) { sink.volume() }
        val self = currentCoroutineContext().job
        synchronized(lock) {
            self.ensureActive()
            fadedFrom = from
            current.value = SleepTimerState(endsAtMs, fading = true)
        }
        val fadeStartMs = clock.nowMs()
        for (step in fadeSteps(from, endsAtMs - fadeStartMs)) {
            delay(fadeStartMs + step.atMs - clock.nowMs())
            quietly { sink.setVolume(step.level) }
        }
        delay(endsAtMs - clock.nowMs())
        quietly { sink.pause() }
        quietly { sink.send(Command.Power(PowerAction.STANDBY)) }
        quietly { sink.setVolume(from) }
        synchronized(lock) {
            self.ensureActive()
            fadedFrom = null
            current.value = SleepTimerState()
        }
    }
}
