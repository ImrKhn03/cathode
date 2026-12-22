package io.github.imrkhn03.cathode.pairing

import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

data class Caller(val deviceId: String, val name: String, val role: DeviceRole)

/** [to] names the one remote that should receive the event. Null sends it to every connected remote. */
data class FeatureEvent(val data: JsonElement, val to: String? = null)

class FeatureException(val code: ErrorCode, message: String) : Exception(message)

/**
 * A group of TV abilities that remotes reach by name through `Command.Call`, with JSON in and JSON out,
 * so new abilities do not change the wire format.
 */
interface Feature {
    val name: String

    val events: Flow<FeatureEvent> get() = emptyFlow()

    /** Null when the feature has no such action. */
    fun permission(action: String): Permission?

    /** Throws [FeatureException] to refuse. */
    suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement
}
