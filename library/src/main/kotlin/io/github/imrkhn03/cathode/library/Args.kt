package io.github.imrkhn03.cathode.library

import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

internal fun refuse(code: ErrorCode, message: String): Nothing = throw FeatureException(code, message)

internal fun bad(message: String): Nothing = refuse(ErrorCode.BAD_REQUEST, message)

internal fun <T> encode(shape: SerializationStrategy<T>, value: T): JsonElement = WireJson.encodeToJsonElement(shape, value)

private fun JsonObject.given(name: String): JsonElement? = this[name]?.takeIf { it !is JsonNull }

internal fun JsonObject.optionalText(name: String, maxLength: Int = MAX_TEXT_LENGTH): String? {
    val value = given(name) ?: return null
    val text = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: bad("$name must be text")
    if (text.length > maxLength) bad("$name is too long")
    return text
}

internal fun JsonObject.text(name: String, maxLength: Int = MAX_TEXT_LENGTH): String =
    optionalText(name, maxLength)?.takeIf { it.isNotBlank() } ?: bad("$name is required")

internal fun JsonObject.optionalInt(name: String, range: IntRange): Int? {
    val value = given(name) ?: return null
    val number = (value as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: bad("$name must be a whole number")
    if (number !in range) bad("$name must be between ${range.first} and ${range.last}")
    return number
}

internal fun JsonObject.int(name: String, range: IntRange): Int = optionalInt(name, range) ?: bad("$name is required")

internal fun JsonObject.optionalFlag(name: String): Boolean? {
    val value = given(name) ?: return null
    return (value as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: bad("$name must be true or false")
}

internal fun JsonObject.optionalList(name: String, maxSize: Int): JsonArray? {
    val value = given(name) ?: return null
    val list = value as? JsonArray ?: bad("$name must be a list")
    if (list.size > maxSize) bad("$name is too long")
    return list
}

internal fun JsonObject.titleId(name: String = "id"): TitleId =
    TitleId.parse(text(name, MAX_ID_LENGTH)) ?: bad("$name must look like film:603 or show:1399")

internal fun JsonObject.pin(name: String = "pin"): String? = optionalText(name, MAX_PIN_ARG_LENGTH)

/** Refuses with FORBIDDEN unless a parent is at the remote: the PIN is only asked for while a kids profile is in use. */
internal fun ProfileRegistry.requireParent(args: JsonObject) = requirePassed(parentGate(args.pin()))

internal fun requirePassed(check: PinCheck) {
    when (check) {
        PinCheck.Passed -> Unit
        PinCheck.Required -> refuse(ErrorCode.FORBIDDEN, "The PIN is needed for that")
        is PinCheck.Wrong -> refuse(ErrorCode.FORBIDDEN, "Wrong PIN. Tries left: ${check.attemptsLeft}")
        is PinCheck.Locked -> refuse(ErrorCode.FORBIDDEN, "Too many wrong PINs. Try again later")
    }
}

private const val MAX_TEXT_LENGTH = 200
private const val MAX_ID_LENGTH = 32
private const val MAX_PIN_ARG_LENGTH = 16
