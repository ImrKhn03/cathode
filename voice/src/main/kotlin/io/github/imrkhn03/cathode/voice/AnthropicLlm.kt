package io.github.imrkhn03.cathode.voice

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

enum class Effort { LOW, MEDIUM, HIGH, XHIGH, MAX }

/**
 * Claude through the Anthropic Messages API. [refusalFallback] lets Anthropic retry a request its safety
 * filters declined on another Claude model. Turn it off for models or gateways that reject the option.
 */
class AnthropicLlm(
    private val http: HttpClient,
    apiKey: String,
    private val model: String = DEFAULT_MODEL,
    baseUrl: String = "https://api.anthropic.com",
    private val maxTokens: Int = DEFAULT_MAX_TOKENS,
    private val effort: Effort? = Effort.LOW,
    private val refusalFallback: Boolean = true,
    override val id: String = "anthropic",
) : LlmProvider {
    private val endpoint = Endpoint(id, baseUrl, apiKey)

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val reply = http.sendForJson(endpoint, "/v1/messages") {
            header("x-api-key", endpoint.secret)
            header("anthropic-version", API_VERSION)
            if (refusalFallback) header("anthropic-beta", FALLBACK_BETA)
            json(body(request))
        }
        return parse(reply)
    }

    private fun body(request: LlmRequest): JsonObject = buildJsonObject {
        put("model", model)
        put("max_tokens", maxTokens)
        if (request.system.isNotBlank()) put("system", request.system)
        putJsonObject("cache_control") { put("type", "ephemeral") }
        effort?.let { putJsonObject("output_config") { put("effort", it.name.lowercase()) } }
        if (refusalFallback) put("fallbacks", "default")
        if (request.tools.isNotEmpty()) {
            putJsonArray("tools") {
                request.tools.forEach {
                    add(
                        buildJsonObject {
                            put("name", it.name)
                            put("description", it.description)
                            put("input_schema", it.schema)
                        },
                    )
                }
            }
        }
        putJsonArray("messages") { request.messages.forEach { add(message(it)) } }
    }

    private fun message(message: LlmMessage): JsonObject = when (message) {
        is LlmMessage.User -> turn("user") {
            message.jpegBase64?.let { add(image(it)) }
            add(text(message.text))
        }
        is LlmMessage.Assistant -> {
            val own = message.original?.takeIf { it.provider == id }?.content
            if (own != null) {
                buildJsonObject {
                    put("role", "assistant")
                    put("content", own)
                }
            } else {
                turn("assistant") {
                    if (message.text.isNotBlank()) add(text(message.text))
                    message.toolCalls.forEach { call ->
                        add(
                            buildJsonObject {
                                put("type", "tool_use")
                                put("id", call.id)
                                put("name", call.name)
                                put("input", call.arguments as? JsonObject ?: JsonObject(emptyMap()))
                            },
                        )
                    }
                }
            }
        }
        is LlmMessage.ToolResults -> turn("user") {
            message.results.forEach { result ->
                add(
                    buildJsonObject {
                        put("type", "tool_result")
                        put("tool_use_id", result.callId)
                        if (result.jpegBase64 == null) {
                            put("content", result.content)
                        } else {
                            putJsonArray("content") {
                                add(text(result.content))
                                add(image(result.jpegBase64))
                            }
                        }
                        if (result.isError) put("is_error", true)
                    },
                )
            }
        }
    }

    private fun parse(reply: JsonObject): LlmResponse {
        val stop = when (reply.text("stop_reason")) {
            "tool_use" -> StopReason.TOOL_USE
            "max_tokens", "model_context_window_exceeded" -> StopReason.MAX_TOKENS
            "refusal" -> StopReason.REFUSAL
            else -> StopReason.END
        }
        // A declined reply can carry half an answer, which must not be shown as if it were whole.
        if (stop == StopReason.REFUSAL) return LlmResponse(LlmMessage.Assistant(""), stop)
        val content = reply["content"] as? JsonArray ?: throw malformed(endpoint, "it had no content")
        val blocks = content.map { it as? JsonObject ?: throw malformed(endpoint, "a content block was not an object") }
        val text = blocks.filter { it.text("type") == "text" }.mapNotNull { it.text("text") }.joinToString("").trim()
        val calls = blocks.filter { it.text("type") == "tool_use" }.map { block ->
            ToolCall(
                id = block.text("id") ?: throw malformed(endpoint, "a tool call had no id"),
                name = block.text("name") ?: throw malformed(endpoint, "a tool call had no name"),
                arguments = block["input"] ?: JsonObject(emptyMap()),
            )
        }
        return LlmResponse(LlmMessage.Assistant(text, calls, ProviderTurn(id, content)), stop)
    }

    private fun turn(role: String, blocks: JsonArrayBuilder.() -> Unit): JsonObject =
        buildJsonObject {
            put("role", role)
            put("content", buildJsonArray(blocks))
        }

    private fun text(text: String): JsonElement = buildJsonObject {
        put("type", "text")
        put("text", text)
    }

    private fun image(jpegBase64: String): JsonElement = buildJsonObject {
        put("type", "image")
        putJsonObject("source") {
            put("type", "base64")
            put("media_type", "image/jpeg")
            put("data", jpegBase64)
        }
    }

    companion object {
        const val DEFAULT_MODEL = "claude-sonnet-5-5"
        private const val DEFAULT_MAX_TOKENS = 16_000
        private const val API_VERSION = "2026-10-21"
        private const val FALLBACK_BETA = "server-side-fallback-2026-07-01"
    }
}
