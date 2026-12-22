package io.github.imrkhn03.cathode.remote.client

import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.pairing.PairedKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.Base64

/** A TV this remote is paired with. [stickId] is empty until the first status arrives. */
@Serializable
data class SavedTv(
    val deviceId: String,
    val name: String,
    val host: String,
    val port: Int,
    val key: String,
    val stickId: String = "",
) {
    fun pairedKey() = PairedKey(deviceId, Base64.getDecoder().decode(key))
}

class TvStore(private val blobs: BlobStore) {
    private val state = MutableStateFlow(load())

    val tvs: StateFlow<List<SavedTv>> get() = state

    @Synchronized
    fun save(tv: SavedTv): SavedTv {
        val others = state.value.filterNot {
            it.deviceId == tv.deviceId || (tv.stickId.isNotEmpty() && it.stickId == tv.stickId)
        }
        write(others + tv)
        return tv
    }

    @Synchronized
    fun forget(deviceId: String) = write(state.value.filterNot { it.deviceId == deviceId })

    private fun write(tvs: List<SavedTv>) {
        blobs.write(json.encodeToString(serializer, tvs).encodeToByteArray())
        state.value = tvs
    }

    private fun load(): List<SavedTv> {
        val bytes = blobs.read() ?: return emptyList()
        return try {
            json.decodeFromString(serializer, bytes.decodeToString())
        } catch (_: SerializationException) {
            emptyList()
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        val serializer = ListSerializer(SavedTv.serializer())
    }
}
