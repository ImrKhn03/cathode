package io.github.imrkhn03.cathode.stick.store

import io.github.imrkhn03.cathode.adapters.AdapterFormatException
import io.github.imrkhn03.cathode.adapters.AdapterLoader
import io.github.imrkhn03.cathode.adapters.Catalogue
import io.github.imrkhn03.cathode.adapters.OverrideSource
import java.io.File
import java.security.MessageDigest

/**
 * The built-in app catalogue with the owner's own adapter files laid over it, oldest first.
 * A file is checked before it is kept, so a bad one never reaches the catalogue.
 */
class InstalledAdapters(private val dir: File) {
    @Volatile
    var catalogue: Catalogue = load()
        private set

    /** Null when the file was kept; otherwise why it was refused. */
    @Synchronized
    fun install(text: String): String? {
        if (text.length > MAX_CHARS) return "The adapter file is too large"
        val bundle = try {
            AdapterLoader.parse(text)
        } catch (e: AdapterFormatException) {
            return e.message ?: "The adapter file is not valid"
        }
        if (bundle.adapters.isEmpty() && bundle.collections.isEmpty()) return "The adapter file has no apps in it"
        dir.mkdirs()
        val name = "${System.currentTimeMillis()}-${digest(text)}.json"
        File(dir, name).writeText(text)
        val loaded = AdapterLoader.load(sources())
        if (loaded.errors.any { it.source == name }) {
            File(dir, name).delete()
            return loaded.errors.first { it.source == name }.message
        }
        catalogue = loaded.catalogue
        return null
    }

    private fun load(): Catalogue = AdapterLoader.load(sources()).catalogue

    private fun sources(): List<OverrideSource> =
        dir.listFiles { file -> file.isFile && file.name.endsWith(".json") }.orEmpty()
            .sortedBy { it.name }
            .map { OverrideSource(it.name, it.readText()) }

    private fun digest(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).take(6).joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAX_CHARS = 512 * 1024
    }
}
