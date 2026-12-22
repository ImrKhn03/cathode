package io.github.imrkhn03.cathode.stick.core

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class EchoFeature : Feature {
    override val name = "echo"
    override val events = MutableSharedFlow<FeatureEvent>(extraBufferCapacity = 8)

    override fun permission(action: String): Permission? = when (action) {
        "say" -> Permission.SOCIAL
        "admin" -> Permission.MANAGE
        "fail" -> Permission.READ
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement = when (action) {
        "fail" -> throw FeatureException(ErrorCode.UNAVAILABLE, "Not now")
        else -> buildJsonObject {
            put("from", caller.name)
            put("said", args["text"] ?: JsonNull)
        }
    }
}
