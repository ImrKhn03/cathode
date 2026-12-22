package io.github.imrkhn03.cathode.voice

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

data class ArgumentProblem(val path: String, val problem: String)

internal class BadArguments(val problems: List<ArgumentProblem>) : Exception()

internal fun badArgument(path: String, problem: String): Nothing =
    throw BadArguments(listOf(ArgumentProblem(path, problem)))

internal fun objectSchema(vararg required: String, properties: JsonObjectBuilder.() -> Unit): JsonObject =
    buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject(properties))
        putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
        put("additionalProperties", false)
    }

internal fun JsonObjectBuilder.string(name: String, description: String, options: List<String>? = null) {
    putJsonObject(name) {
        put("type", "string")
        put("description", description)
        if (options == null) put("minLength", 1) else putJsonArray("enum") { options.forEach { add(JsonPrimitive(it)) } }
    }
}

internal fun JsonObjectBuilder.integer(name: String, description: String, min: Int? = null, max: Int? = null) =
    numeric(name, "integer", description, min, max)

internal fun JsonObjectBuilder.number(name: String, description: String, min: Int? = null, max: Int? = null) =
    numeric(name, "number", description, min, max)

internal fun JsonObjectBuilder.boolean(name: String, description: String) {
    putJsonObject(name) {
        put("type", "boolean")
        put("description", description)
    }
}

internal fun JsonObjectBuilder.objects(name: String, description: String, items: JsonObject) {
    putJsonObject(name) {
        put("type", "array")
        put("description", description)
        put("items", items)
    }
}

private fun JsonObjectBuilder.numeric(name: String, type: String, description: String, min: Int?, max: Int?) {
    putJsonObject(name) {
        put("type", type)
        put("description", description)
        min?.let { put("minimum", it) }
        max?.let { put("maximum", it) }
    }
}

/**
 * Checks [value] against the subset of JSON Schema the tool definitions use, so the schema the model is
 * shown is also the one its arguments are held to.
 */
internal fun validate(schema: JsonObject, value: JsonElement, path: String = ""): List<ArgumentProblem> {
    val here = path.ifEmpty { "arguments" }
    return when (schema.text("type")) {
        "object" -> validateObject(schema, value, path, here)
        "array" -> when (value) {
            is JsonArray -> {
                val items = schema["items"] as? JsonObject
                if (items == null) emptyList() else value.flatMapIndexed { i, item -> validate(items, item, "$path[$i]") }
            }
            else -> listOf(ArgumentProblem(here, "must be an array"))
        }
        "string" -> validateString(schema, value, here)
        "integer" -> validateNumber(schema, value, here, whole = true)
        "number" -> validateNumber(schema, value, here, whole = false)
        "boolean" -> when ((value as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull) {
            null -> listOf(ArgumentProblem(here, "must be true or false"))
            else -> emptyList()
        }
        else -> emptyList()
    }
}

private fun validateObject(schema: JsonObject, value: JsonElement, path: String, here: String): List<ArgumentProblem> {
    if (value !is JsonObject) return listOf(ArgumentProblem(here, "must be an object"))
    val properties = schema["properties"] as? JsonObject ?: JsonObject(emptyMap())
    val required = (schema["required"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
    val missing = required.filter { value[it] == null || value[it] is JsonNull }
        .map { ArgumentProblem(child(path, it), "is required") }
    val unknown = value.keys.filter { it !in properties }
        .map { ArgumentProblem(child(path, it), "is not a known argument. Known: ${properties.keys.joinToString()}") }
    val invalid = value.entries.flatMap { (key, element) ->
        val property = properties[key] as? JsonObject
        if (property == null || element is JsonNull) emptyList() else validate(property, element, child(path, key))
    }
    return missing + unknown + invalid
}

private fun validateString(schema: JsonObject, value: JsonElement, here: String): List<ArgumentProblem> {
    val text = (value as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: return listOf(ArgumentProblem(here, "must be a string"))
    val options = (schema["enum"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }
    return when {
        options != null && text !in options -> listOf(ArgumentProblem(here, "must be one of: ${options.joinToString()}"))
        options == null && text.isBlank() -> listOf(ArgumentProblem(here, "must not be empty"))
        else -> emptyList()
    }
}

private fun validateNumber(schema: JsonObject, value: JsonElement, here: String, whole: Boolean): List<ArgumentProblem> {
    val number = (value as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
        ?: return listOf(ArgumentProblem(here, if (whole) "must be a whole number" else "must be a number"))
    val min = schema.double("minimum")
    val max = schema.double("maximum")
    return when {
        whole && number != Math.floor(number) -> listOf(ArgumentProblem(here, "must be a whole number"))
        min != null && number < min -> listOf(ArgumentProblem(here, "must be at least ${trim(min)}"))
        max != null && number > max -> listOf(ArgumentProblem(here, "must be at most ${trim(max)}"))
        else -> emptyList()
    }
}

private fun child(path: String, key: String) = if (path.isEmpty()) key else "$path.$key"

private fun trim(value: Double) = if (value == Math.floor(value)) value.toLong().toString() else value.toString()

private fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull

internal fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.whole(key: String): Int? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toInt()

internal fun JsonObject.decimal(key: String): Double? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

internal fun JsonObject.flag(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

internal fun JsonObject.require(key: String, whenText: String): String =
    text(key) ?: badArgument(key, "is required when $whenText")

internal fun JsonObject.requireWhole(key: String, whenText: String): Int =
    whole(key) ?: badArgument(key, "is required when $whenText")
