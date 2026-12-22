package io.github.imrkhn03.cathode.library

import io.github.imrkhn03.cathode.pairing.BlobStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.util.Base64

const val BACKUP_FORMAT = "cathode-backup"
const val BACKUP_VERSION = 1

@Serializable
data class BackupDocument(
    val format: String,
    val version: Int,
    val createdAtMs: Long,
    val profiles: ProfilesBackup,
    val watchlists: Map<String, List<WatchlistItem>> = emptyMap(),
    val layouts: Map<String, HomeLayout> = emptyMap(),
    /** Each settings blob as base64, by the name it was registered under. */
    val settings: Map<String, String> = emptyMap(),
)

sealed interface ImportResult {
    /** [settings] were rewritten, so whatever reads those stores must load them again. */
    data class Imported(val profiles: Int, val settings: Set<String>, val ignoredSettings: Set<String>) : ImportResult

    data class Refused(val reason: String) : ImportResult
}

/**
 * Layout, profiles, watchlists and settings as one JSON document. [settings] are opaque blobs owned by
 * other parts of the app. Viewing history and the PIN stay on the box and are not part of a backup.
 */
class Backup(
    private val profiles: ProfileRegistry,
    private val watchlists: Watchlists,
    private val layouts: HomeLayouts,
    private val history: ViewingHistory,
    private val settings: Map<String, BlobStore>,
    private val nowMs: () -> Long,
) {
    fun export(): JsonObject = WireJson.encodeToJsonElement(
        BackupDocument.serializer(),
        BackupDocument(
            format = BACKUP_FORMAT,
            version = BACKUP_VERSION,
            createdAtMs = nowMs(),
            profiles = profiles.backup(),
            watchlists = watchlists.saved(),
            layouts = layouts.saved(),
            settings = settings.mapNotNull { (name, store) ->
                store.read()?.let { name to Base64.getEncoder().encodeToString(it) }
            }.toMap(),
        ),
    ) as JsonObject

    fun exportText(): String = export().toString()

    fun importText(text: String): ImportResult {
        val document = try {
            WireJson.parseToJsonElement(text)
        } catch (_: IllegalArgumentException) {
            return ImportResult.Refused("This file is not a Cathode backup")
        }
        return import(document)
    }

    /** Everything is checked before the first write, so a refused file leaves the TV as it was. */
    fun import(document: JsonElement): ImportResult {
        val root = document as? JsonObject
        val format = (root?.get("format") as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (root == null || format != BACKUP_FORMAT) return ImportResult.Refused("This file is not a Cathode backup")
        val version = (root["version"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
            ?: return ImportResult.Refused("The backup does not say which version it is")
        if (version > BACKUP_VERSION) return ImportResult.Refused("The backup was made by a newer Cathode")
        if (version < 1) return ImportResult.Refused("The backup has a version this TV does not know")
        val backup = try {
            WireJson.decodeFromJsonElement(BackupDocument.serializer(), root)
        } catch (_: IllegalArgumentException) {
            return ImportResult.Refused("The backup is damaged")
        }
        backup.profiles.problem()?.let { return ImportResult.Refused("The backup is damaged: $it") }
        if (!profiles.canRestore(backup.profiles)) {
            return ImportResult.Refused("Set a PIN on this TV first: the backup has a kids profile")
        }
        val ids = backup.profiles.profiles.map { it.id }.toSet()
        if (!ids.containsAll(backup.watchlists.keys) || !ids.containsAll(backup.layouts.keys)) {
            return ImportResult.Refused("The backup is damaged: it has data for a profile it does not contain")
        }
        val blobs = backup.settings.mapValues { (_, encoded) ->
            base64OrNull(encoded) ?: return ImportResult.Refused("The backup is damaged: a settings entry is not base64")
        }
        val known = blobs.filterKeys { it in settings }

        profiles.restore(backup.profiles)
        watchlists.restore(backup.watchlists)
        layouts.restore(backup.layouts)
        history.keepOnly(ids)
        known.forEach { (name, bytes) -> settings.getValue(name).write(bytes) }
        return ImportResult.Imported(
            profiles = ids.size,
            settings = known.keys,
            ignoredSettings = blobs.keys - known.keys,
        )
    }
}
