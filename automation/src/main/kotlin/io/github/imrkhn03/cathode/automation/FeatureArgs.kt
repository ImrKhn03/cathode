package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

internal fun badRequest(message: String) = FeatureException(ErrorCode.BAD_REQUEST, message)

internal fun JsonObject.optionalString(key: String): String? = when (val value = this[key]) {
    null, JsonNull -> null
    is JsonPrimitive -> if (value.isString) value.content else throw badRequest("$key must be text")
    else -> throw badRequest("$key must be text")
}

internal fun JsonObject.string(key: String): String = optionalString(key) ?: throw badRequest("$key is missing")

internal fun JsonObject.int(key: String, range: IntRange): Int =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it in range }
        ?: throw badRequest("$key must be a whole number from ${range.first} to ${range.last}")

internal fun changed(type: String, key: String, value: JsonElement) = FeatureEvent(
    buildJsonObject {
        put("type", type)
        put(key, value)
    },
)
