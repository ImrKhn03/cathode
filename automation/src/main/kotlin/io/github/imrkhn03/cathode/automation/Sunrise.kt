package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.PowerAction
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
import java.time.ZoneId

/**
 * The ramp ends at the wake time, so it begins [rampMinutes] earlier. [start] is sent once the screen is on
 * and silent, and is where the music comes from.
 */
@Serializable
data class SunriseAlarm(
    val hour: Int,
    val minute: Int = 0,
    val days: Set<Day> = Day.ALL,
    val zone: String? = null,
    val rampMinutes: Int = 20,
    val brightness: Int = 100,
    val volume: Int,
    val start: Command? = null,
    val enabled: Boolean = true,
)

fun SunriseAlarm.validated(): SunriseAlarm {
    val problem = timeProblem(hour, minute)
        ?: "A sunrise alarm needs at least one day".takeIf { days.isEmpty() }
        ?: zoneProblem(zone)
        ?: "The sunrise takes between 1 and $MAX_RAMP_MINUTES minutes".takeIf { rampMinutes !in 1..MAX_RAMP_MINUTES }
        ?: "Brightness is a percentage from 1 to 100".takeIf { brightness !in 1..100 }
        ?: "Volume must be between 0 and $MAX_VOLUME".takeIf { volume !in 0..MAX_VOLUME }
        ?: "A sunrise cannot start with a command that only reads".takeIf { start != null && !isActing(start) }
    if (problem != null) throw IllegalArgumentException(problem)
    return this
}

fun sunriseAlarm(store: BlobStore): Stored<SunriseAlarm?> =
    Stored(store, SunriseAlarm.serializer().nullable, null) { it?.validated() }

data class SunriseStep(val atMs: Long, val brightness: Int, val volume: Int)

/** A straight line from dark and silent to the targets, sampled every [everyMs] with both ends included. */
fun sunriseSteps(rampMs: Long, brightness: Int, volume: Int, everyMs: Long = 30_000): List<SunriseStep> {
    val count = (rampMs / everyMs).coerceAtLeast(1)
    return (0..count).map { step ->
        SunriseStep(
            atMs = rampMs * step / count,
            brightness = (brightness * step / count).toInt(),
            volume = (volume * step / count).toInt(),
        )
    }
}

/** When the next ramp begins, counting one that begins exactly at [nowMs]. Null for an alarm that is off. */
fun SunriseAlarm.nextRampStartMs(nowMs: Long, defaultZone: ZoneId): Long? {
    if (!enabled) return null
    val rampMs = rampMinutes * MINUTE_MS
    return Trigger.At(hour, minute, days, zone).nextAfter(nowMs + rampMs - 1, defaultZone) - rampMs
}

class Sunrise(
    private val alarm: StateFlow<SunriseAlarm?>,
    private val sink: ActionSink,
    private val clock: WallClock,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    @Volatile
    private var rising: Job? = null

    /** Waits for each wake time and runs its ramp. It never returns. */
    suspend fun run() {
        alarm.collectLatest { alarm ->
            while (alarm != null) {
                val startMs = alarm.nextRampStartMs(clock.nowMs(), zone()) ?: break
                delay(startMs - clock.nowMs())
                coroutineScope {
                    rising = launch { rise(alarm) }
                }
                // A ramp dismissed in its first millisecond would otherwise count as due again.
                delay(1)
            }
        }
    }

    /** Stops a ramp that is under way, leaving brightness and volume where they are. */
    fun dismiss(): Boolean = rising?.takeIf { it.isActive }?.also { it.cancel() } != null

    private suspend fun rise(alarm: SunriseAlarm) {
        val steps = sunriseSteps(alarm.rampMinutes * MINUTE_MS, alarm.brightness, alarm.volume)
        val startedAtMs = clock.nowMs()
        quietly { sink.send(Command.Power(PowerAction.WAKE)) }
        apply(steps.first())
        alarm.start?.let { command -> quietly { sink.send(command) } }
        for (step in steps.drop(1)) {
            delay(startedAtMs + step.atMs - clock.nowMs())
            apply(step)
        }
    }

    private suspend fun apply(step: SunriseStep) {
        quietly { sink.setBrightness(step.brightness) }
        quietly { sink.setVolume(step.volume) }
    }
}

private const val MAX_RAMP_MINUTES = 120
private const val MAX_VOLUME = 100
