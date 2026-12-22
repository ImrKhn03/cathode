package io.github.imrkhn03.cathode.social

import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

internal val SocialJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

internal fun refuse(code: ErrorCode, message: String): Nothing = throw FeatureException(code, message)

internal fun bad(message: String): Nothing = refuse(ErrorCode.BAD_REQUEST, message)

internal fun event(type: String, body: JsonObjectBuilder.() -> Unit = {}): JsonObject = buildJsonObject {
    put("type", type)
    body()
}

private fun JsonObject.primitive(name: String): JsonPrimitive? = when (val element = this[name]) {
    null, JsonNull -> null
    is JsonPrimitive -> element
    else -> bad("$name has the wrong shape")
}

/** Text kept exactly as sent, line breaks included. */
internal fun JsonObject.rawText(name: String, max: Int): String {
    val value = primitive(name)?.takeIf { it.isString }?.content ?: bad("Missing $name")
    if (value.length > max) bad("$name is too long")
    return value
}

internal fun JsonObject.optionalText(name: String, max: Int): String? {
    val primitive = primitive(name) ?: return null
    if (!primitive.isString) bad("$name must be text")
    val value = primitive.content.trim()
    if (value.length > max) bad("$name is too long")
    if (value.any { it.isISOControl() }) bad("$name has characters that cannot be shown")
    return value.ifEmpty { null }
}

internal fun JsonObject.text(name: String, max: Int): String = optionalText(name, max) ?: bad("Missing $name")

internal fun JsonObject.optionalNumber(name: String, range: IntRange): Int? {
    val primitive = primitive(name) ?: return null
    val value = primitive.takeUnless { it.isString }?.intOrNull ?: bad("$name must be a whole number")
    if (value !in range) bad("$name must be between ${range.first} and ${range.last}")
    return value
}

internal fun JsonObject.number(name: String, range: IntRange): Int = optionalNumber(name, range) ?: bad("Missing $name")

internal fun JsonObject.flag(name: String): Boolean =
    primitive(name)?.takeUnless { it.isString }?.booleanOrNull ?: bad("$name must be true or false")
