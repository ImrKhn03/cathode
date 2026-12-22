package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.pairing.BlobStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray

/** Names are the identity of a routine and are compared without regard to case. */
class RoutineStore(private val store: BlobStore, defaults: List<Routine> = builtInRoutines()) {
    private val lock = Any()
    private val state = MutableStateFlow(load(defaults))

    val routines: StateFlow<List<Routine>> get() = state

    fun find(name: String): Routine? = state.value.firstOrNull { sameName(it.name, name) }

    fun byPhrase(phrase: String): Routine? {
        val spoken = normalisePhrase(phrase)
        return state.value.firstOrNull { routine ->
            routine.enabled && routine.triggers.any { it is Trigger.Phrase && normalisePhrase(it.phrase) == spoken }
        }
    }

    /** Throws [InvalidRoutineException] when the routine cannot be kept. */
    fun save(routine: Routine): Routine = synchronized(lock) {
        val checked = routine.validated()
        val current = state.value
        val replaced = current.any { sameName(it.name, checked.name) }
        if (!replaced && current.size >= MAX_ROUTINES) {
            throw InvalidRoutineException("A TV keeps at most $MAX_ROUTINES routines")
        }
        write(if (replaced) current.map { if (sameName(it.name, checked.name)) checked else it } else current + checked)
        checked
    }

    fun delete(name: String): Boolean = synchronized(lock) {
        val current = state.value
        val kept = current.filterNot { sameName(it.name, name) }
        if (kept.size != current.size) write(kept)
        kept.size != current.size
    }

    private fun write(routines: List<Routine>) {
        store.write(AutomationJson.encodeToString(serializer, routines).encodeToByteArray())
        state.value = routines
    }

    private fun load(defaults: List<Routine>): List<Routine> {
        val text = store.read()?.decodeToString() ?: return defaults
        val stored = parseArray(text) ?: return defaults
        return stored
            .mapNotNull { element ->
                try {
                    AutomationJson.decodeFromJsonElement(Routine.serializer(), element).validated()
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
            .distinctBy { it.name.lowercase() }
    }

    private fun parseArray(text: String): JsonArray? =
        try {
            AutomationJson.parseToJsonElement(text) as? JsonArray
        } catch (_: SerializationException) {
            null
        }

    private companion object {
        const val MAX_ROUTINES = 100
        val serializer = ListSerializer(Routine.serializer())
    }
}
