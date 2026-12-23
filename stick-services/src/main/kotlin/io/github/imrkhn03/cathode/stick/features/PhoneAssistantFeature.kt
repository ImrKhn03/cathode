package io.github.imrkhn03.cathode.stick.features

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.stick.shell.PhoneAssistant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Opening it takes the right to open apps: the assistant answers from the owner's own account. */
internal class PhoneAssistantFeature(private val assistant: PhoneAssistant) : Feature {
    override val name = "phoneAssistant"

    override fun permission(action: String): Permission? = when (action) {
        "status" -> Permission.READ
        "open" -> Permission.LAUNCH
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement = when (action) {
        "status" -> buildJsonObject { put("name", assistant.name.value) }
        "open" -> {
            assistant.open()?.let { throw FeatureException(ErrorCode.UNAVAILABLE, it) }
            buildJsonObject { put("opened", assistant.name.value) }
        }
        else -> throw FeatureException(ErrorCode.NOT_FOUND, "phoneAssistant has no $action")
    }
}
