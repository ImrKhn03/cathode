package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.protocol.Command
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.DayOfWeek

fun interface WallClock {
    fun nowMs(): Long
}

/** The discriminator matches the wire, so a `Command` inside a routine reads the same in both places. */
val AutomationJson: Json = Json {
    ignoreUnknownKeys = true
    classDiscriminator = "t"
    encodeDefaults = true
}

@Serializable
enum class Day {
    MONDAY,
    TUESDAY,
    WEDNESDAY,
    THURSDAY,
    FRIDAY,
    SATURDAY,
    SUNDAY,
    ;

    companion object {
        val ALL: Set<Day> = entries.toSet()
    }
}

internal fun DayOfWeek.toDay(): Day = Day.entries[value - 1]

/**
 * What the TV can be told to do. Each call answers false, or throws, when the TV could not do it.
 * Volume levels are the TV's own steps, the same scale as `StickStatus.volume`.
 */
interface ActionSink {
    suspend fun send(command: Command): Boolean
    suspend fun volume(): Int
    suspend fun setVolume(level: Int): Boolean
    suspend fun setBrightness(percent: Int): Boolean

    /** Unlike the play/pause key these never toggle, so pausing a paused TV changes nothing. */
    suspend fun pause(): Boolean
    suspend fun resume(): Boolean
    suspend fun scene(name: String): Boolean
    suspend fun reboot(): Boolean
}

internal inline fun <T> guarded(onFailure: (Exception) -> T, block: () -> T): T =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onFailure(e)
    }

internal inline fun quietly(block: () -> Boolean): Boolean = guarded({ false }, block)

/**
 * One value kept in a [BlobStore]. [check] returns the value to keep or throws [IllegalArgumentException];
 * stored bytes that no longer pass it fall back to the default.
 */
class Stored<T>(
    private val store: BlobStore,
    private val serializer: KSerializer<T>,
    default: T,
    private val check: (T) -> T = { it },
) {
    private val lock = Any()
    private val state = MutableStateFlow(load(default))

    val value: StateFlow<T> get() = state

    fun set(value: T): T = synchronized(lock) {
        val checked = check(value)
        store.write(AutomationJson.encodeToString(serializer, checked).encodeToByteArray())
        state.value = checked
        checked
    }

    fun update(change: (T) -> T): T = synchronized(lock) { set(change(state.value)) }

    private fun load(default: T): T {
        val bytes = store.read() ?: return default
        return try {
            check(AutomationJson.decodeFromString(serializer, bytes.decodeToString()))
        } catch (_: IllegalArgumentException) {
            default
        }
    }
}
