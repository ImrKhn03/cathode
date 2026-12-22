package io.github.imrkhn03.cathode.stick.features

import io.github.imrkhn03.cathode.library.TmdbAuth
import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.stick.core.KeyName
import io.github.imrkhn03.cathode.stick.core.keyProblem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** A snapshot of what the owner typed in. It prints only which keys are set. */
class KeySet internal constructor(private val values: Map<KeyName, String>) {
    operator fun get(name: KeyName): String? = values[name]

    val present: Set<KeyName> get() = values.keys

    override fun equals(other: Any?): Boolean = other is KeySet && other.values == values

    override fun hashCode(): Int = values.hashCode()

    override fun toString(): String = "KeySet(${values.keys.joinToString { it.wire }})"
}

/** The owner's API keys and endpoints, sealed on disk. Providers read [state] when they make a call. */
class Keys internal constructor(private val store: BlobStore) {
    private val lock = Any()
    private val current = MutableStateFlow(load())

    val state: StateFlow<KeySet> get() = current

    operator fun get(name: KeyName): String? = current.value[name]

    fun isSet(name: KeyName): Boolean = name in current.value.present

    /** Null when the value was kept, otherwise why it was refused. */
    fun set(name: KeyName, value: String): String? {
        val text = value.trim()
        keyProblem(name, text)?.let { return it }
        if (name == KeyName.TMDB_KEY && TmdbAuth.parse(text) == null) return "That is not a TMDB v3 key or v4 token"
        save { it + (name to text) }
        return null
    }

    fun clear(name: KeyName): Boolean {
        if (!isSet(name)) return false
        save { it - name }
        return true
    }

    private fun save(change: (Map<KeyName, String>) -> Map<KeyName, String>) = synchronized(lock) {
        val next = change(KeyName.entries.mapNotNull { name -> current.value[name]?.let { name to it } }.toMap())
        store.write(Json.encodeToString(SHAPE, next.mapKeys { it.key.wire }).encodeToByteArray())
        current.value = KeySet(next)
    }

    private fun load(): KeySet {
        val bytes = store.read() ?: return KeySet(emptyMap())
        val stored = try {
            Json.decodeFromString(SHAPE, bytes.decodeToString())
        } catch (_: SerializationException) {
            emptyMap()
        }
        return KeySet(stored.mapNotNull { (wire, value) -> KeyName.ofWire(wire)?.let { it to value } }.toMap())
    }

    private companion object {
        val SHAPE = MapSerializer(String.serializer(), String.serializer())
    }
}

/** Lets the owner set and clear keys from a remote or the web admin. Values go in and never come back out. */
internal class KeysFeature(private val keys: Keys) : Feature {
    override val name = "keys"

    override val events: Flow<FeatureEvent> = keys.state.drop(1).map { FeatureEvent(status(it)) }

    override fun permission(action: String): Permission? = when (action) {
        "status", "set", "clear" -> Permission.MANAGE
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement {
        if (caller.role != DeviceRole.OWNER) throw FeatureException(ErrorCode.FORBIDDEN, "Only the owner can manage keys")
        return when (action) {
            "status" -> status(keys.state.value)
            "set" -> {
                val problem = keys.set(named(args), text(args, "value"))
                if (problem != null) throw FeatureException(ErrorCode.BAD_REQUEST, problem)
                status(keys.state.value)
            }
            "clear" -> {
                keys.clear(named(args))
                status(keys.state.value)
            }
            else -> throw FeatureException(ErrorCode.NOT_FOUND, "keys has no $action")
        }
    }

    private fun named(args: JsonObject): KeyName {
        val wire = text(args, "name")
        return KeyName.ofWire(wire) ?: throw FeatureException(
            ErrorCode.BAD_REQUEST,
            "There is no key named $wire. Keys: ${KeyName.entries.joinToString { it.wire }}",
        )
    }

    private fun text(args: JsonObject, field: String): String =
        (args[field] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw FeatureException(ErrorCode.BAD_REQUEST, "$field must be text")

    private fun status(set: KeySet): JsonObject = buildJsonObject {
        put("type", "keys")
        putJsonObject("set") { KeyName.entries.forEach { put(it.wire, it in set.present) } }
    }
}
