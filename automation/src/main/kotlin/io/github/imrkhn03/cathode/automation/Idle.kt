package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.pairing.BlobStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable

/** [listening] is playback with nothing to watch, such as music, which may play on to an empty room. */
data class Attention(val lastInputMs: Long, val playing: Boolean, val listening: Boolean = false)

class AttentionTracker(private val clock: WallClock) {
    private val current = MutableStateFlow(Attention(clock.nowMs(), playing = false))

    val state: StateFlow<Attention> get() = current

    fun noteInput() = current.update { it.copy(lastInputMs = clock.nowMs()) }

    /** The end of playback counts as input, so a long film does not end straight into standby. */
    fun setPlaying(playing: Boolean, listening: Boolean = false) = current.update {
        when {
            it.playing == playing -> it.copy(listening = playing && listening)
            playing -> it.copy(playing = true, listening = listening)
            else -> Attention(clock.nowMs(), playing = false)
        }
    }
}

/** A null step never happens. */
@Serializable
data class IdleSettings(val ambientAfterMinutes: Int? = 10, val standbyAfterMinutes: Int? = 60)

fun IdleSettings.validated(): IdleSettings {
    val range = 1..MAX_IDLE_MINUTES
    require(ambientAfterMinutes == null || ambientAfterMinutes in range) { "Ambient mode starts after 1 to $MAX_IDLE_MINUTES minutes" }
    require(standbyAfterMinutes == null || standbyAfterMinutes in range) { "Standby starts after 1 to $MAX_IDLE_MINUTES minutes" }
    require(ambientAfterMinutes == null || standbyAfterMinutes == null || standbyAfterMinutes > ambientAfterMinutes) {
        "Standby must come later than ambient mode"
    }
    return this
}

fun idleSettings(store: BlobStore): Stored<IdleSettings> =
    Stored(store, IdleSettings.serializer(), IdleSettings(), IdleSettings::validated)

enum class IdleState { AWAKE, AMBIENT, STANDBY }

fun idleState(lastInputMs: Long, playing: Boolean, nowMs: Long, settings: IdleSettings, listening: Boolean = false): IdleState {
    val idleMs = nowMs - lastInputMs
    if (playing) {
        val ambient = listening && settings.ambientAfterMinutes.reachedAfter(idleMs)
        return if (ambient) IdleState.AMBIENT else IdleState.AWAKE
    }
    return when {
        settings.standbyAfterMinutes.reachedAfter(idleMs) -> IdleState.STANDBY
        settings.ambientAfterMinutes.reachedAfter(idleMs) -> IdleState.AMBIENT
        else -> IdleState.AWAKE
    }
}

/** When [idleState] will next give a different answer if nothing else happens. Null when it will not. */
fun nextIdleChangeMs(
    lastInputMs: Long,
    playing: Boolean,
    nowMs: Long,
    settings: IdleSettings,
    listening: Boolean = false,
): Long? {
    val steps = when {
        !playing -> listOfNotNull(settings.ambientAfterMinutes, settings.standbyAfterMinutes)
        listening -> listOfNotNull(settings.ambientAfterMinutes)
        else -> return null
    }
    return steps
        .map { lastInputMs + it * MINUTE_MS }
        .filter { it > nowMs }
        .minOrNull()
}

class IdleLadder(
    private val attention: AttentionTracker,
    private val settings: StateFlow<IdleSettings>,
    private val clock: WallClock,
) {
    private val current = MutableStateFlow(IdleState.AWAKE)

    val state: StateFlow<IdleState> get() = current

    /** Keeps [state] true for as long as it is collected. It never returns. */
    suspend fun run() {
        combine(attention.state, settings, ::Pair).collectLatest { (attention, settings) ->
            while (true) {
                val now = clock.nowMs()
                current.value = idleState(attention.lastInputMs, attention.playing, now, settings, attention.listening)
                val next = nextIdleChangeMs(attention.lastInputMs, attention.playing, now, settings, attention.listening) ?: break
                delay(next - now)
            }
        }
    }
}

private fun Int?.reachedAfter(idleMs: Long): Boolean = this != null && idleMs >= this * MINUTE_MS

internal const val MINUTE_MS = 60_000L
private const val MAX_IDLE_MINUTES = 1440
