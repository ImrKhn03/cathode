package io.github.imrkhn03.cathode.social

import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.fail

val OWNER = Caller("owner", "Olive", DeviceRole.OWNER)
val GUS = Caller("gus", "Gus", DeviceRole.GUEST)
val GIA = Caller("gia", "Gia", DeviceRole.GUEST)

class RecordingPlayer : PartyPlayer {
    val played = mutableListOf<Pair<String, String>>()
    var stops = 0

    override suspend fun play(uri: String, title: String) {
        played += uri to title
    }

    override suspend fun stop() {
        stops++
    }
}

class MemoryStore(var bytes: ByteArray? = null) : BlobStore {
    override fun read(): ByteArray? = bytes

    override fun write(bytes: ByteArray) {
        this.bytes = bytes
    }
}

suspend fun Feature.ask(caller: Caller, action: String, args: JsonObjectBuilder.() -> Unit = {}): JsonObject =
    call(caller, action, buildJsonObject(args)).jsonObject

suspend fun Feature.refusal(caller: Caller, action: String, args: JsonObjectBuilder.() -> Unit = {}): ErrorCode {
    try {
        call(caller, action, buildJsonObject(args))
    } catch (e: FeatureException) {
        return e.code
    }
    fail("$action was not refused")
    error("unreachable")
}

fun JsonElement.text(key: String): String? = jsonObject[key]?.jsonPrimitive?.content

fun JsonElement.texts(key: String, field: String): List<String?> = jsonObject.getValue(key).jsonArray.map { it.text(field) }
