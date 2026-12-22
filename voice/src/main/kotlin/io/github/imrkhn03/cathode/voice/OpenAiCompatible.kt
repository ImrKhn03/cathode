package io.github.imrkhn03.cathode.voice

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.header
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

private const val OPENAI_BASE_URL = "https://api.openai.com/v1"

// Local servers take no key, and some reject an empty bearer token.
private fun HttpRequestBuilder.bearer(endpoint: Endpoint) {
    if (endpoint.secret.isNotBlank()) header(HttpHeaders.Authorization, "Bearer ${endpoint.secret}")
}

/** Any server that speaks OpenAI's chat completions with tool calling. [baseUrl] ends at the version, such as `/v1`. */
class OpenAiCompatibleLlm(
    private val http: HttpClient,
    apiKey: String,
    private val model: String,
    baseUrl: String = OPENAI_BASE_URL,
    override val id: String = "openai",
) : LlmProvider {
    private val endpoint = Endpoint(id, baseUrl, apiKey)

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val reply = http.sendForJson(endpoint, "/chat/completions") {
            bearer(endpoint)
            json(body(request))
        }
        return parse(reply)
    }

    private fun body(request: LlmRequest): JsonObject = buildJsonObject {
        put("model", model)
        putJsonArray("messages") {
            if (request.system.isNotBlank()) add(plain("system", request.system))
            request.messages.forEach { message -> messages(message).forEach { add(it) } }
        }
        if (request.tools.isNotEmpty()) {
            putJsonArray("tools") {
                request.tools.forEach {
                    add(
                        buildJsonObject {
                            put("type", "function")
                            putJsonObject("function") {
                                put("name", it.name)
                                put("description", it.description)
                                put("parameters", it.schema)
                            }
                        },
                    )
                }
            }
        }
    }

    private fun messages(message: LlmMessage): List<JsonObject> = when (message) {
        is LlmMessage.User -> listOf(
            if (message.jpegBase64 == null) plain("user", message.text) else pictured(message.text, listOf(message.jpegBase64)),
        )
        is LlmMessage.Assistant -> listOf(
            buildJsonObject {
                put("role", "assistant")
                put("content", if (message.text.isBlank()) JsonNull else JsonPrimitive(message.text))
                if (message.toolCalls.isNotEmpty()) {
                    putJsonArray("tool_calls") {
                        message.toolCalls.forEach { call ->
                            add(
                                buildJsonObject {
                                    put("id", call.id)
                                    put("type", "function")
                                    putJsonObject("function") {
                                        put("name", call.name)
                                        put("arguments", (call.arguments as? JsonObject)?.toString() ?: call.arguments.asText())
                                    }
                                },
                            )
                        }
                    }
                }
            },
        )
        is LlmMessage.ToolResults -> {
            val answers = message.results.map {
                buildJsonObject {
                    put("role", "tool")
                    put("tool_call_id", it.callId)
                    put("content", it.content)
                }
            }
            // Tool messages are text only here, so pictures follow in a user turn.
            val pictures = message.results.mapNotNull { it.jpegBase64 }
            if (pictures.isEmpty()) answers else answers + pictured("The screen after the step above.", pictures)
        }
    }

    private fun parse(reply: JsonObject): LlmResponse {
        val choice = (reply["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
            ?: throw malformed(endpoint, "it had no choices")
        val message = choice["message"] as? JsonObject ?: throw malformed(endpoint, "the choice had no message")
        val calls = (message["tool_calls"] as? JsonArray).orEmpty().map { toolCall(it) }
        val refused = message.text("refusal") != null || choice.text("finish_reason") == "content_filter"
        val stop = when {
            refused -> StopReason.REFUSAL
            calls.isNotEmpty() -> StopReason.TOOL_USE
            choice.text("finish_reason") == "length" -> StopReason.MAX_TOKENS
            else -> StopReason.END
        }
        if (refused) return LlmResponse(LlmMessage.Assistant(""), stop)
        return LlmResponse(LlmMessage.Assistant(message.text("content").orEmpty().trim(), calls), stop)
    }

    private fun toolCall(element: JsonElement): ToolCall {
        val call = element as? JsonObject ?: throw malformed(endpoint, "a tool call was not an object")
        val function = call["function"] as? JsonObject ?: throw malformed(endpoint, "a tool call had no function")
        val written = function.text("arguments").orEmpty().ifBlank { "{}" }
        // Arguments the model wrote badly go to the dispatcher as they are, so the model is told and can retry.
        val arguments = try {
            VoiceJson.parseToJsonElement(written)
        } catch (e: SerializationException) {
            JsonPrimitive(written)
        }
        return ToolCall(
            id = call.text("id") ?: throw malformed(endpoint, "a tool call had no id"),
            name = function.text("name") ?: throw malformed(endpoint, "a tool call had no name"),
            arguments = arguments,
        )
    }

    private fun plain(role: String, text: String): JsonObject = buildJsonObject {
        put("role", role)
        put("content", text)
    }

    private fun pictured(text: String, jpegsBase64: List<String>): JsonObject = buildJsonObject {
        put("role", "user")
        put(
            "content",
            buildJsonArray {
                add(buildJsonObject { put("type", "text"); put("text", text) })
                jpegsBase64.forEach { jpeg ->
                    add(
                        buildJsonObject {
                            put("type", "image_url")
                            putJsonObject("image_url") { put("url", "data:image/jpeg;base64,$jpeg") }
                        },
                    )
                }
            },
        )
    }

    private fun JsonElement.asText(): String = (this as? JsonPrimitive)?.content ?: toString()
}

/**
 * Speech to text through `/audio/transcriptions`. The endpoint takes a whole recording, so the audio is
 * gathered first and the only transcript is the final one. A null [language] lets the model detect it,
 * which mixed Hindi and English speech needs.
 */
class OpenAiCompatibleSpeechToText(
    private val http: HttpClient,
    apiKey: String,
    private val model: String,
    baseUrl: String = OPENAI_BASE_URL,
    private val language: String? = null,
    override val id: String = "openai-stt",
) : SpeechToText {
    private val endpoint = Endpoint(id, baseUrl, apiKey)

    override fun transcribe(audio: Flow<ByteArray>, format: AudioFormat): Flow<Transcript> = flow {
        val recording = audio.toList().fold(ByteArray(0)) { all, chunk -> all + chunk }
        val reply = http.sendForJson(endpoint, "/audio/transcriptions") {
            bearer(endpoint)
            setBody(MultiPartFormDataContent(form(recording, format)))
        }
        emit(Transcript.Final(reply.text("text")?.trim() ?: throw malformed(endpoint, "it had no text")))
    }

    private fun form(recording: ByteArray, format: AudioFormat) = formData {
        append("model", model)
        append("response_format", "json")
        language?.let { append("language", it) }
        append(
            "file",
            recording,
            Headers.build {
                append(HttpHeaders.ContentType, format.mime)
                append(HttpHeaders.ContentDisposition, "filename=\"speech.${format.extension}\"")
            },
        )
    }
}

/** Text to speech through `/audio/speech`. */
class OpenAiCompatibleTextToSpeech(
    private val http: HttpClient,
    apiKey: String,
    private val model: String,
    private val voice: String,
    baseUrl: String = OPENAI_BASE_URL,
    private val format: AudioFormat = AudioFormat.MP3,
    override val id: String = "openai-tts",
) : TextToSpeech {
    private val endpoint = Endpoint(id, baseUrl, apiKey)

    override suspend fun synthesize(text: String): SpeechAudio {
        val response = http.send(endpoint, "/audio/speech") {
            bearer(endpoint)
            json(
                buildJsonObject {
                    put("model", model)
                    put("input", text)
                    put("voice", voice)
                    put("response_format", format.wire)
                },
            )
        }
        val bytes = response.bodyAsBytes()
        if (bytes.isEmpty()) throw malformed(endpoint, "it had no audio")
        return SpeechAudio(bytes, response.contentType()?.withoutParameters()?.toString() ?: format.mime)
    }

    private val AudioFormat.wire
        get() = when (this) {
            AudioFormat.OGG_OPUS, AudioFormat.WEBM_OPUS -> "opus"
            AudioFormat.WAV -> "wav"
            AudioFormat.MP3 -> "mp3"
            AudioFormat.M4A -> "aac"
            AudioFormat.FLAC -> "flac"
        }
}
