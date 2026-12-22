package io.github.imrkhn03.cathode.putio

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * put.io for remotes. Browsing and playing need the right to open things, which guests do not have, since a
 * put.io account is somebody's own; only the owner links or unlinks it.
 */
class PutIoFeature(private val putIo: PutIo) : Feature {
    override val name = "putio"

    override val events: Flow<FeatureEvent> = putIo.link.drop(1).map { FeatureEvent(status(it)) }

    override fun permission(action: String): Permission? = when (action) {
        "status" -> Permission.READ
        "list", "search", "play" -> Permission.LAUNCH
        "link.start", "link.cancel", "link.token", "unlink" -> Permission.MANAGE
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement {
        if (permission(action) == Permission.MANAGE && caller.role != DeviceRole.OWNER) {
            throw FeatureException(ErrorCode.FORBIDDEN, "Only the owner can link put.io")
        }
        return try {
            when (action) {
                "status" -> status(putIo.link.value)
                "list" -> folder(putIo.list(args.id("parent") ?: 0))
                "search" -> buildJsonObject {
                    put("type", "putio.files")
                    put("files", files(putIo.search(args.text("query"))))
                }
                "play" -> {
                    val playback = putIo.play(args.id("id") ?: throw bad("id is missing"))
                    buildJsonObject { put("playing", playback.title) }
                }
                "link.start" -> status(putIo.startLinking())
                "link.cancel" -> {
                    putIo.cancelLinking()
                    status(putIo.link.value)
                }
                "link.token" -> status(putIo.linkWithToken(args.text("token")))
                "unlink" -> {
                    putIo.unlink()
                    status(putIo.link.value)
                }
                else -> throw FeatureException(ErrorCode.NOT_FOUND, "putio has no $action")
            }
        } catch (e: PutIoException) {
            throw FeatureException(
                when (e.reason) {
                    PutIoException.Reason.SIGNED_OUT -> ErrorCode.FORBIDDEN
                    PutIoException.Reason.NOT_FOUND -> ErrorCode.NOT_FOUND
                    PutIoException.Reason.UNAVAILABLE -> ErrorCode.UNAVAILABLE
                },
                e.message ?: "put.io failed",
            )
        }
    }

    private fun status(link: PutIoLink): JsonObject = buildJsonObject {
        put("type", "putio")
        put("canLinkByCode", putIo.canLinkByCode)
        when (link) {
            PutIoLink.Unlinked -> put("state", "unlinked")
            PutIoLink.Rejected -> put("state", "rejected")
            is PutIoLink.Linked -> {
                put("state", "linked")
                link.username?.let { put("username", it) }
            }
            is PutIoLink.Waiting -> {
                put("state", "waiting")
                put("code", link.code)
                put("linkAt", "https://put.io/link")
                link.qrCodeUrl?.let { put("qrCodeUrl", it) }
            }
        }
    }

    private fun folder(folder: PutIoFolder): JsonObject = buildJsonObject {
        put("type", "putio.files")
        folder.folder?.let { put("folder", file(it)) }
        put("files", files(folder.files))
        put("more", folder.more)
    }

    private fun files(files: List<PutIoFile>) = buildJsonArray { files.forEach { add(file(it)) } }

    private fun file(file: PutIoFile): JsonObject = buildJsonObject {
        put("id", file.id)
        put("name", file.name)
        put("title", putIoTitle(file.name, file.kind))
        put("kind", file.kind.name.lowercase())
        file.parentId?.let { put("parent", it) }
        put("size", file.size)
        file.screenshot?.let { put("screenshot", it) }
        file.startFromSeconds?.let { put("startFrom", it) }
    }

    private fun JsonObject.id(key: String): Long? {
        val value = this[key] ?: return null
        val id = (value as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: throw bad("$key must be a number")
        if (id < 0) throw bad("$key must not be negative")
        return id
    }

    private fun JsonObject.text(key: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() } ?: throw bad("$key must be text")

    private fun bad(message: String) = FeatureException(ErrorCode.BAD_REQUEST, message)
}
