package io.github.imrkhn03.cathode.voice

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Lets remotes type a request to the assistant, stop it, read the usage meter and choose providers. */
class VoiceFeature(
    private val pipeline: VoicePipeline,
    private val providers: VoiceProviders,
    private val usage: UsageMeter,
    agentEvents: Flow<AgentEvent> = emptyFlow(),
) : Feature {
    override val name = "voice"

    override val events: Flow<FeatureEvent> = merge(
        pipeline.progress.map { FeatureEvent(VoiceJson.encodeToJsonElement<VoiceProgress>(it)) },
        agentEvents.map { FeatureEvent(VoiceJson.encodeToJsonElement<AgentEvent>(it)) },
    )

    override fun permission(action: String): Permission? = when (action) {
        SAY, CANCEL -> Permission.TEXT
        USAGE -> Permission.READ
        GET_SETTINGS, SET_SETTINGS -> Permission.MANAGE
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement = when (action) {
        SAY -> say(args)
        CANCEL -> buildJsonObject { put("cancelled", pipeline.cancel()) }
        USAGE -> VoiceJson.encodeToJsonElement(usage.usage.value)
        GET_SETTINGS -> settings()
        SET_SETTINGS -> {
            choose(args)
            settings()
        }
        else -> throw FeatureException(ErrorCode.NOT_FOUND, "Voice has no action named $action")
    }

    private suspend fun say(args: JsonObject): JsonElement {
        val text = args.text("text")?.trim().orEmpty()
        if (text.isEmpty()) throw FeatureException(ErrorCode.BAD_REQUEST, "Say what? The text is missing.")
        if (text.length > MAX_REQUEST_LENGTH) throw FeatureException(ErrorCode.BAD_REQUEST, "That request is too long.")
        val reply = pipeline.say(text) ?: return buildJsonObject { put("interrupted", true) }
        return VoiceJson.encodeToJsonElement(reply)
    }

    private fun choose(args: JsonObject) {
        val unknown = args.keys - KINDS
        if (unknown.isNotEmpty()) throw FeatureException(ErrorCode.BAD_REQUEST, "Unknown setting: ${unknown.joinToString()}")
        val current = providers.settings.value
        fun choice(kind: String, now: String?): String? = when (val value = args[kind]) {
            null -> now
            JsonNull -> null
            else -> (value as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: throw FeatureException(ErrorCode.BAD_REQUEST, "$kind must be a provider's name or null")
        }
        try {
            providers.choose(VoiceSettings(choice(LLM, current.llm), choice(STT, current.stt), choice(TTS, current.tts)))
        } catch (e: IllegalArgumentException) {
            throw FeatureException(ErrorCode.BAD_REQUEST, e.message.orEmpty())
        }
    }

    private fun settings(): JsonElement = buildJsonObject {
        put("settings", VoiceJson.encodeToJsonElement(providers.settings.value))
        putJsonObject("available") {
            put(LLM, names(providers.catalog.llm.map { it.id }))
            put(STT, names(providers.catalog.stt.map { it.id }))
            put(TTS, names(providers.catalog.tts.map { it.id }))
        }
    }

    private fun names(ids: List<String>) = JsonArray(ids.map(::JsonPrimitive))

    private companion object {
        const val SAY = "say"
        const val CANCEL = "cancel"
        const val USAGE = "usage"
        const val GET_SETTINGS = "getSettings"
        const val SET_SETTINGS = "setSettings"
        const val LLM = "llm"
        const val STT = "stt"
        const val TTS = "tts"
        val KINDS = setOf(LLM, STT, TTS)
        const val MAX_REQUEST_LENGTH = 1000
    }
}
