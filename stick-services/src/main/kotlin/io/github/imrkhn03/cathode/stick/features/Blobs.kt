package io.github.imrkhn03.cathode.stick.features

import android.util.Base64
import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.pairing.android.KeystoreBlobStore
import java.io.File
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Encrypted storage for every feature. Small settings share one sealed file, so starting the app costs
 * one Keystore round trip instead of one per module. Large or busy data gets a file of its own.
 */
internal class Blobs(private val dir: File) {
    private val lock = Any()
    private val vault = KeystoreBlobStore(File(dir, "vault.bin"), ALIAS)
    private var entries: Map<String, String>? = null

    init {
        dir.mkdirs()
    }

    fun shared(name: String): BlobStore = object : BlobStore {
        override fun read(): ByteArray? = synchronized(lock) { loaded()[name]?.let { Base64.decode(it, Base64.NO_WRAP) } }

        override fun write(bytes: ByteArray) = synchronized(lock) {
            val next = loaded() + (name to Base64.encodeToString(bytes, Base64.NO_WRAP))
            vault.write(JSON.encodeToString(SHAPE, next).encodeToByteArray())
            entries = next
        }
    }

    fun own(name: String): BlobStore = KeystoreBlobStore(File(dir, "$name.bin"), ALIAS)

    private fun loaded(): Map<String, String> = entries ?: read().also { entries = it }

    private fun read(): Map<String, String> {
        val bytes = vault.read() ?: return emptyMap()
        return try {
            JSON.decodeFromString(SHAPE, bytes.decodeToString())
        } catch (_: SerializationException) {
            emptyMap()
        }
    }

    private companion object {
        const val ALIAS = "cathode.features"
        val JSON = Json
        val SHAPE = MapSerializer(String.serializer(), String.serializer())
    }
}
