package io.github.imrkhn03.cathode.stick.listen

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.SILENCE_DB
import io.github.imrkhn03.cathode.stick.core.levelDb
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Private listening, live subtitles and karaoke: everything that hears or plays the TV's sound. */
class ListenFeature internal constructor(
    private val runtime: StickRuntime,
    private val privately: PrivateListening,
    private val captions: LiveCaptions,
    private val karaoke: Karaoke,
) : Feature {
    override val name = "listen"

    override val events: Flow<FeatureEvent> = merge(privately.events, karaoke.events)

    override fun permission(action: String): Permission? = when (action) {
        "status", "level" -> Permission.READ
        "private.start", "private.stop", "private.setup", "captions", "karaoke.start", "karaoke.stop", "karaoke.mic" -> Permission.PLAYBACK
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement = when (action) {
        "status" -> status()
        "level" -> buildJsonObject { put("level", level()) }
        "private.start" -> privately.start(caller.deviceId)
            ?: throw FeatureException(ErrorCode.UNAVAILABLE, "The TV's sound could not be captured. Answer the question on the TV, or start the privileged shell")
        "private.setup" -> privately.setup()
        "private.stop" -> {
            privately.stop(caller.deviceId)
            status()
        }
        "captions" -> {
            val on = (args["on"] as? JsonPrimitive)?.booleanOrNull ?: throw FeatureException(ErrorCode.BAD_REQUEST, "on is true or false")
            if (!captions.set(on)) throw FeatureException(ErrorCode.UNAVAILABLE, captions.problem.value ?: "Subtitles could not start")
            status()
        }
        "karaoke.start" -> karaoke.start(caller.deviceId)
        "karaoke.mic" -> karaoke.mic(caller.deviceId, args)
        "karaoke.stop" -> {
            karaoke.stop()
            status()
        }
        else -> throw FeatureException(ErrorCode.NOT_FOUND, "listen has no $action")
    }

    /** Ends private listening for remotes that left, so a phone that walked away does not keep the TV quiet. */
    suspend fun run() = coroutineScope {
        launch {
            runtime.server.connected.collect { remotes ->
                val here = remotes.map { it.deviceId }.toSet()
                privately.listening().filterNot { it in here }.forEach { privately.stop(it) }
                karaoke.singer()?.takeIf { it !in here }?.let { karaoke.stop() }
            }
        }
        launch { captions.run() }
        launch { karaoke.run() }
    }

    private suspend fun level(): Float {
        if (!runtime.capture.state.value.capturing) return SILENCE_DB
        return withTimeoutOrNull(LEVEL_WAIT_MS) { levelDb(runtime.capture.frames.first()) } ?: SILENCE_DB
    }

    private fun status(): JsonObject = buildJsonObject {
        put("capture", runtime.capture.state.value.name)
        put("private", JsonArray(privately.listening().map(::JsonPrimitive)))
        put("captions", captions.on.value)
        if (captions.on.value) put("captionLines", JsonArray(captions.lines.value.map(::JsonPrimitive)))
        captions.problem.value?.let { put("captionsProblem", it) }
        put("karaoke", karaoke.singer() != null)
    }

    private val CaptureState.capturing get() = this == CaptureState.CAPTURING

    private companion object {
        const val LEVEL_WAIT_MS = 500L
    }
}
