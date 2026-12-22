package io.github.imrkhn03.cathode.smarthome

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject

const val HOME_FEATURE = "home"
const val EVENT_DOORBELL_RING = "doorbell.ring"
const val EVENT_DOORBELL_DISMISSED = "doorbell.dismissed"

/** What remotes can do with the smart home. Secrets go in through `settings.set` and never come back out. */
class HomeFeature(
    private val home: SmartHome,
    private val store: HomeSettingsStore,
) : Feature {
    override val name: String = HOME_FEATURE

    override val events: Flow<FeatureEvent> = home.doorbellSignals.map { FeatureEvent(it.toJson()) }

    override fun permission(action: String): Permission? = when (action) {
        "status", "scenes.list" -> Permission.READ
        "scenes.activate", "bias.set" -> Permission.POWER
        "doorbell.dismiss" -> Permission.NAVIGATE
        "settings.get", "settings.set" -> Permission.MANAGE
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement = try {
        when (action) {
            "status" -> home.status().toJson()
            "settings.get" -> store.settings.value.redacted()
            "settings.set" -> store.update { it.patched(args) }.redacted()
            "scenes.list" -> listScenes()
            "scenes.activate" -> activate(args)
            "bias.set" -> setBias(args)
            "doorbell.dismiss" -> buildJsonObject { put("dismissed", home.dismissDoorbell()) }
            else -> throw FeatureException(ErrorCode.NOT_FOUND, "The smart home cannot do that")
        }
    } catch (e: InvalidSettingsException) {
        throw FeatureException(ErrorCode.BAD_REQUEST, e.message.orEmpty())
    } catch (e: HomeAssistantException) {
        val code = if (e.failure == HaFailure.NOT_FOUND) ErrorCode.NOT_FOUND else ErrorCode.UNAVAILABLE
        throw FeatureException(code, e.message.orEmpty())
    }

    private suspend fun listScenes(): JsonObject {
        val scenes = if (home.status().homeAssistant) home.scenes() else emptyList()
        return buildJsonObject {
            putJsonArray("scenes") {
                scenes.forEach {
                    addJsonObject {
                        put("id", it.id.value)
                        put("name", it.name)
                    }
                }
            }
            putJsonArray("named") {
                store.settings.value.namedScenes.forEach {
                    addJsonObject {
                        put("name", it.name)
                        put("scene", it.scene?.value)
                        put("commands", it.commands.size)
                    }
                }
            }
        }
    }

    private suspend fun activate(args: JsonObject): JsonObject {
        val scene = args.text("scene")
        val phrase = args.text("name")
        if ((scene == null) == (phrase == null)) throw badRequest("Give either a scene or a name")
        if (scene != null) {
            val id = EntityId.parse(scene)?.takeIf { it.domain == "scene" } ?: throw badRequest("That is not a scene")
            home.activate(id)
            return buildJsonObject { put("activated", id.value) }
        }
        val named = store.settings.value.namedScenes.named(phrase.orEmpty())
            ?: throw FeatureException(ErrorCode.NOT_FOUND, "No scene has that name")
        home.activate(named)
        return buildJsonObject { put("activated", named.name) }
    }

    private fun setBias(args: JsonObject): JsonObject {
        val on = (args["on"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
            ?: throw badRequest("Say whether bias lighting is on")
        if (on && !store.settings.value.bias.ready) {
            throw FeatureException(ErrorCode.UNAVAILABLE, "Set the WLED address and the strip layout first")
        }
        store.update { it.copy(bias = it.bias.copy(on = on)) }
        return buildJsonObject { put("on", on) }
    }
}

private fun badRequest(message: String) = FeatureException(ErrorCode.BAD_REQUEST, message)

private fun JsonObject.text(field: String): String? = (this[field] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun HomeStatus.toJson(): JsonObject = buildJsonObject {
    put("mqtt", mqtt.name)
    put("discovery", discovery)
    put("homeAssistant", homeAssistant)
    put("bias", bias)
    put("doorbell", doorbell?.toJson() ?: JsonNull)
    put("problem", problem)
}

private fun DoorbellEvent.toJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("title", title)
    put("snapshotUrl", snapshotUrl)
    put("ringAtMs", ringAtMs)
    put("dismissAfterMs", dismissAfterMs)
}

private fun DoorbellSignal.toJson(): JsonObject = when (this) {
    is DoorbellSignal.Rang -> buildJsonObject {
        put("type", EVENT_DOORBELL_RING)
        event.toJson().forEach { (key, value) -> put(key, value) }
    }
    is DoorbellSignal.Dismissed -> buildJsonObject {
        put("type", EVENT_DOORBELL_DISMISSED)
        put("id", id)
    }
}
