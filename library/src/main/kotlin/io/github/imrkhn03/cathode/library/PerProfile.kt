package io.github.imrkhn03.cathode.library

import io.github.imrkhn03.cathode.pairing.BlobStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

internal val StoreJson = Json { ignoreUnknownKeys = true }

internal val WireJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

/**
 * One value per profile behind one blob. The guest's value lives in memory only and never reaches
 * the store, which is what "nothing saved" means for a guest.
 */
internal class PerProfile<T>(
    private val store: BlobStore,
    valueSerializer: KSerializer<T>,
    private val default: T,
) {
    private val serializer = MapSerializer(String.serializer(), valueSerializer)
    private val lock = Any()
    private val state = MutableStateFlow(load())

    val all: StateFlow<Map<String, T>> get() = state

    operator fun get(profileId: String): T = state.value[profileId] ?: default

    fun saved(): Map<String, T> = state.value - GUEST_PROFILE_ID

    /** True when [change] produced a different value. */
    fun update(profileId: String, change: (T) -> T): Boolean = synchronized(lock) {
        val before = get(profileId)
        val after = change(before)
        if (after == before) return false
        put(state.value + (profileId to after), persist = profileId != GUEST_PROFILE_ID)
        true
    }

    fun forget(profileId: String) = synchronized(lock) {
        if (profileId in state.value) put(state.value - profileId, persist = profileId != GUEST_PROFILE_ID)
    }

    fun keepOnly(profileIds: Set<String>) = synchronized(lock) {
        val kept = state.value.filterKeys { it in profileIds || it == GUEST_PROFILE_ID }
        if (kept.size != state.value.size) put(kept, persist = true)
    }

    fun restore(saved: Map<String, T>) = synchronized(lock) {
        put((saved - GUEST_PROFILE_ID) + state.value.filterKeys { it == GUEST_PROFILE_ID }, persist = true)
    }

    private fun put(next: Map<String, T>, persist: Boolean) {
        if (persist) store.write(StoreJson.encodeToString(serializer, next - GUEST_PROFILE_ID).encodeToByteArray())
        state.value = next
    }

    private fun load(): Map<String, T> {
        val bytes = store.read() ?: return emptyMap()
        return try {
            StoreJson.decodeFromString(serializer, bytes.decodeToString()) - GUEST_PROFILE_ID
        } catch (_: SerializationException) {
            emptyMap()
        }
    }
}
