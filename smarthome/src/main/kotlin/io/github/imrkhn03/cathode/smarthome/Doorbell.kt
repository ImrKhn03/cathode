package io.github.imrkhn03.cathode.smarthome

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A ring comes from [topic] over MQTT, from [entity] in Home Assistant, or both. [ringPayload] names the
 * exact payload or state that means a press, for bells that say something other than the usual words.
 */
@Serializable
data class DoorbellSettings(
    val title: String = "Someone is at the door",
    val topic: String? = null,
    val entity: EntityId? = null,
    val ringPayload: String? = null,
    val camera: EntityId? = null,
    val debounceMs: Long = 5_000,
    val dismissAfterMs: Long = 20_000,
)

data class DoorbellEvent(
    val id: Long,
    val title: String,
    val snapshotUrl: String?,
    val ringAtMs: Long,
    val dismissAfterMs: Long,
)

sealed interface DoorbellSignal {
    data class Rang(val event: DoorbellEvent) : DoorbellSignal
    data class Dismissed(val id: Long) : DoorbellSignal
}

private val RING_WORDS = setOf("on", "true", "1", "ring", "ringing", "pressed")
private val RING_FIELDS = listOf("state", "action", "event_type", "event")
private const val UNAVAILABLE = "unavailable"
private const val SIGNAL_BUFFER = 16

/** Whether an MQTT payload or an entity state means the button was pressed. JSON is read through its state-like field. */
fun isRing(payload: String, ringPayload: String? = null): Boolean {
    val word = ringWord(payload)
    return if (ringPayload != null) word.equals(ringPayload.trim(), ignoreCase = true) else word.lowercase() in RING_WORDS
}

private fun ringWord(payload: String): String {
    val text = payload.trim()
    if (!text.startsWith("{")) return text
    val fields = try {
        Json.parseToJsonElement(text) as? JsonObject
    } catch (e: SerializationException) {
        null
    } ?: return text
    return RING_FIELDS.firstNotNullOfOrNull { (fields[it] as? JsonPrimitive)?.content } ?: text
}

/**
 * Whether an entity going from [previous] to [current] is a press. The first reading is never one, and
 * neither is an entity coming back from unavailable. An `event` entity's state is the time of its last
 * event, so any new time is a press.
 */
fun isRingTransition(entity: EntityId, previous: String?, current: String, ringPayload: String? = null): Boolean = when {
    previous == null || previous == current -> false
    previous == UNAVAILABLE || current == UNAVAILABLE || current == "unknown" -> false
    entity.domain == "event" -> true
    else -> isRing(current, ringPayload)
}

/** The pop-up in the TV's corner: one per press, gone on its own after a while or when someone dismisses it. */
class Doorbell(private val clock: () -> Long) {
    private val showing = MutableStateFlow<DoorbellEvent?>(null)
    private val outbox = MutableSharedFlow<DoorbellSignal>(
        extraBufferCapacity = SIGNAL_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val lock = Any()
    private var lastRingMs: Long? = null
    private var nextId = 1L

    val active: StateFlow<DoorbellEvent?> = showing.asStateFlow()
    val signals: SharedFlow<DoorbellSignal> = outbox.asSharedFlow()

    /** False when the press falls inside the de-bounce window of the one before it. */
    suspend fun ring(settings: DoorbellSettings, snapshot: suspend () -> String? = { null }): Boolean {
        val now = clock()
        val id = synchronized(lock) {
            val last = lastRingMs
            if (last != null && now - last < settings.debounceMs) return false
            lastRingMs = now
            nextId++
        }
        val event = DoorbellEvent(id, settings.title, snapshot(), now, settings.dismissAfterMs)
        showing.value = event
        outbox.tryEmit(DoorbellSignal.Rang(event))
        return true
    }

    fun dismiss(): Boolean {
        val event = showing.getAndUpdate { null } ?: return false
        outbox.tryEmit(DoorbellSignal.Dismissed(event.id))
        return true
    }

    /** Runs until cancelled, taking each pop-up down once its time is up. */
    suspend fun autoDismiss() {
        showing.collectLatest { event ->
            if (event == null) return@collectLatest
            delay(event.dismissAfterMs)
            if (showing.compareAndSet(event, null)) outbox.tryEmit(DoorbellSignal.Dismissed(event.id))
        }
    }
}
