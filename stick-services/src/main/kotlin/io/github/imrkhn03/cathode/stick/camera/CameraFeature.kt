package io.github.imrkhn03.cathode.stick.camera

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.vision.CameraSettings
import io.github.imrkhn03.cathode.vision.CameraSettings.Companion.patched
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The camera and the one switch over the stick's own cameras and microphones. Anyone may see whether they
 * are on; only an owner remote may change it.
 */
internal class CameraFeature(
    private val watch: CameraWatch,
    private val sensorsOn: () -> Boolean,
    private val setSensors: suspend (Boolean) -> Unit,
) : Feature {
    override val name = "camera"

    override fun permission(action: String): Permission? = when (action) {
        "status" -> Permission.READ
        "settings.set", "awayPause.set", "sensors.set" -> Permission.MANAGE
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement {
        when (action) {
            "status" -> Unit
            "settings.set" -> watch.update(
                try {
                    watch.settings.value.patched(args)
                } catch (e: IllegalArgumentException) {
                    throw FeatureException(ErrorCode.BAD_REQUEST, e.message ?: "Those camera settings are not valid")
                },
            )
            "awayPause.set" -> watch.update(watch.settings.value.withAwayPause(switch(args)))
            "sensors.set" -> setSensors(switch(args))
            else -> throw FeatureException(ErrorCode.NOT_FOUND, "camera has no $action")
        }
        val status = watch.status.value
        return buildJsonObject {
            put("sensors", sensorsOn())
            put("settings", Json.encodeToJsonElement(CameraSettings.serializer(), watch.settings.value))
            put("awayPause", watch.settings.value.awayPause)
            put("running", status.running)
            put("people", status.people)
            put("framesPerSecond", status.framesPerSecond)
            put("models", watch.modelState.value.name)
            put("problem", status.problem)
        }
    }

    private fun switch(args: JsonObject): Boolean =
        (args["on"] as? JsonPrimitive)?.booleanOrNull ?: throw FeatureException(ErrorCode.BAD_REQUEST, "on is true or false")
}
