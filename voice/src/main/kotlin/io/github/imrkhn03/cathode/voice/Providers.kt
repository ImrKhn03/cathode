package io.github.imrkhn03.cathode.voice

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

data class ToolSpec(val name: String, val description: String, val schema: JsonObject)

/** [arguments] is whatever the model sent. The dispatcher checks it before anything acts on it. */
data class ToolCall(val id: String, val name: String, val arguments: JsonElement)

data class ToolResult(
    val callId: String,
    val content: String,
    val isError: Boolean = false,
    val jpegBase64: String? = null,
)

/** What a provider needs to send one of its own assistant turns back exactly as it produced it. */
data class ProviderTurn(val provider: String, val content: JsonElement)

sealed interface LlmMessage {
    data class User(val text: String, val jpegBase64: String? = null) : LlmMessage

    /**
     * [original] must travel with the message: Claude rejects or ignores its earlier reasoning when the
     * turn that carried it is rebuilt from text.
     */
    data class Assistant(
        val text: String,
        val toolCalls: List<ToolCall> = emptyList(),
        val original: ProviderTurn? = null,
    ) : LlmMessage

    data class ToolResults(val results: List<ToolResult>) : LlmMessage
}

enum class StopReason { END, TOOL_USE, MAX_TOKENS, REFUSAL }

data class LlmRequest(val system: String, val messages: List<LlmMessage>, val tools: List<ToolSpec> = emptyList())

data class LlmResponse(val message: LlmMessage.Assistant, val stop: StopReason)

interface LlmProvider {
    val id: String

    /** Throws [ProviderException] when the provider cannot answer. */
    suspend fun complete(request: LlmRequest): LlmResponse
}

enum class AudioFormat(val mime: String, val extension: String) {
    OGG_OPUS("audio/ogg", "ogg"),
    WEBM_OPUS("audio/webm", "webm"),
    WAV("audio/wav", "wav"),
    MP3("audio/mpeg", "mp3"),
    M4A("audio/mp4", "m4a"),
    FLAC("audio/flac", "flac"),
}

sealed interface Transcript {
    val text: String

    /** Everything heard so far in the utterance, not just the newest words. */
    data class Partial(override val text: String) : Transcript

    data class Final(override val text: String) : Transcript
}

interface SpeechToText {
    val id: String

    /** The returned flow ends after its one [Transcript.Final]. It fails with [ProviderException]. */
    fun transcribe(audio: Flow<ByteArray>, format: AudioFormat): Flow<Transcript>
}

class SpeechAudio(val bytes: ByteArray, val mime: String)

interface TextToSpeech {
    val id: String

    /** Throws [ProviderException] when the provider cannot answer. */
    suspend fun synthesize(text: String): SpeechAudio
}

enum class ProviderFailure { AUTH, BILLING, RATE_LIMITED, INVALID_REQUEST, UNAVAILABLE, NETWORK, MALFORMED_RESPONSE }

class ProviderException(
    val provider: String,
    val failure: ProviderFailure,
    message: String,
    val status: Int? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

@Serializable
data class Usage(val requests: Map<String, Long> = emptyMap()) {
    fun counting(provider: String): Usage = Usage(requests + (provider to (requests[provider] ?: 0) + 1))
}

/** Requests sent per provider, for the usage screen in settings. Collect [usage] to persist it. */
class UsageMeter(initial: Usage = Usage()) {
    private val state = MutableStateFlow(initial)
    val usage: StateFlow<Usage> = state.asStateFlow()

    fun record(provider: String) = state.update { it.counting(provider) }

    fun reset() {
        state.value = Usage()
    }
}

fun LlmProvider.metered(meter: UsageMeter): LlmProvider = object : LlmProvider {
    override val id = this@metered.id

    override suspend fun complete(request: LlmRequest): LlmResponse {
        meter.record(id)
        return this@metered.complete(request)
    }
}

fun SpeechToText.metered(meter: UsageMeter): SpeechToText = object : SpeechToText {
    override val id = this@metered.id

    override fun transcribe(audio: Flow<ByteArray>, format: AudioFormat): Flow<Transcript> =
        this@metered.transcribe(audio, format).onStart { meter.record(id) }
}

fun TextToSpeech.metered(meter: UsageMeter): TextToSpeech = object : TextToSpeech {
    override val id = this@metered.id

    override suspend fun synthesize(text: String): SpeechAudio {
        meter.record(id)
        return this@metered.synthesize(text)
    }
}

@Serializable
data class VoiceSettings(val llm: String? = null, val stt: String? = null, val tts: String? = null)

class ProviderCatalog(
    val llm: List<LlmProvider> = emptyList(),
    val stt: List<SpeechToText> = emptyList(),
    val tts: List<TextToSpeech> = emptyList(),
)

/**
 * The providers that can be used and which one of each kind is in use. A kind with no choice made uses
 * the first provider offered for it.
 */
class VoiceProviders(catalog: ProviderCatalog = ProviderCatalog(), settings: VoiceSettings = VoiceSettings()) {
    private val offered = MutableStateFlow(catalog)
    private val chosen = MutableStateFlow(settings)

    val settings: StateFlow<VoiceSettings> = chosen.asStateFlow()

    val catalog: ProviderCatalog get() = offered.value

    val llm: LlmProvider? get() = pick(catalog.llm, chosen.value.llm) { it.id }
    val stt: SpeechToText? get() = pick(catalog.stt, chosen.value.stt) { it.id }
    val tts: TextToSpeech? get() = pick(catalog.tts, chosen.value.tts) { it.id }

    /** Swaps in rebuilt providers, for example after a key changes. */
    fun offer(catalog: ProviderCatalog) {
        offered.value = catalog
    }

    /** Throws [IllegalArgumentException] naming the provider that is not on offer. */
    fun choose(settings: VoiceSettings) {
        requireOffered("llm", settings.llm, catalog.llm.map { it.id })
        requireOffered("stt", settings.stt, catalog.stt.map { it.id })
        requireOffered("tts", settings.tts, catalog.tts.map { it.id })
        chosen.value = settings
    }

    private fun requireOffered(kind: String, id: String?, ids: List<String>) {
        require(id == null || id in ids) { "No $kind provider named $id. Available: ${ids.joinToString()}" }
    }

    private fun <T> pick(all: List<T>, id: String?, idOf: (T) -> String): T? =
        if (id == null) all.firstOrNull() else all.firstOrNull { idOf(it) == id }
}
