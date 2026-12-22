package io.github.imrkhn03.cathode.voice

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class AnthropicLlmTest {
    private val key = "sk-ant-test-0123456789"
    private val openApp = TvToolRegistry.specs.first { it.name == "open_app" }
    private val ask = LlmRequest("You are a TV.", listOf(LlmMessage.User("open hotstar")), listOf(openApp))

    private val toolUseReply = """
        {
          "id": "msg_01XFDUDYJgAACzvnptvVoYEL",
          "type": "message",
          "role": "assistant",
          "model": "claude-sonnet-5-5",
          "content": [
            {"type": "thinking", "thinking": "", "signature": "EuYBCkQYAiJA"},
            {"type": "text", "text": "Opening it now."},
            {"type": "tool_use", "id": "toolu_01A09q90qw90lq917835lq9", "name": "open_app", "input": {"app": "Hotstar"}}
          ],
          "stop_reason": "tool_use",
          "stop_sequence": null,
          "usage": {"input_tokens": 412, "output_tokens": 57}
        }
    """.trimIndent()

    private val textReply = """
        {"id":"msg_02","type":"message","role":"assistant","model":"claude-sonnet-5-5",
         "content":[{"type":"text","text":"Hotstar is open."}],"stop_reason":"end_turn","usage":{"input_tokens":9,"output_tokens":5}}
    """.trimIndent()

    private suspend fun failureOf(server: RecordingServer): ProviderException =
        try {
            AnthropicLlm(server.http, key).complete(ask)
            fail("expected a ProviderException")
            throw AssertionError()
        } catch (e: ProviderException) {
            e
        }

    @Test
    fun `a request goes to the messages endpoint with the key and version headers`() = runTest {
        val server = server(textReply)
        AnthropicLlm(server.http, key).complete(ask)
        val request = server.exchanges.single().request
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("api.anthropic.com", request.url.host)
        assertEquals("/v1/messages", request.url.encodedPath)
        assertEquals(key, request.headers["x-api-key"])
        assertEquals("2026-10-21", request.headers["anthropic-version"])
        assertEquals("application/json", request.body.contentType.toString())
        assertNull(request.headers["Authorization"])
    }

    @Test
    fun `the body carries the default model the system prompt the tools and the messages`() = runTest {
        val server = server(textReply)
        AnthropicLlm(server.http, key).complete(ask)
        val body = server.exchanges.single().json
        assertEquals("claude-sonnet-5-5", body.text("model"))
        assertEquals("You are a TV.", body.text("system"))
        assertTrue(body.whole("max_tokens")!! > 0)
        val tool = body.getValue("tools").jsonArray.single().jsonObject
        assertEquals(setOf("name", "description", "input_schema"), tool.keys)
        assertEquals("open_app", tool.text("name"))
        assertEquals(openApp.schema, tool["input_schema"])
        val message = body.getValue("messages").jsonArray.single().jsonObject
        assertEquals("user", message.text("role"))
        assertEquals("""[{"type":"text","text":"open hotstar"}]""", message.getValue("content").toString())
    }

    @Test
    fun `nothing the current models reject is sent`() = runTest {
        val server = server(textReply)
        AnthropicLlm(server.http, key).complete(ask)
        val body = server.exchanges.single().json
        for (rejected in listOf("tool_choice", "temperature", "top_p", "top_k", "thinking")) {
            assertFalse(rejected, rejected in body)
        }
    }

    @Test
    fun `refusal fallback is asked for by default and can be turned off`() = runTest {
        val on = server(textReply)
        AnthropicLlm(on.http, key).complete(ask)
        assertEquals("server-side-fallback-2026-07-01", on.exchanges.single().request.headers["anthropic-beta"])
        assertEquals(JsonPrimitive("default"), on.exchanges.single().json["fallbacks"])

        val off = server(textReply)
        AnthropicLlm(off.http, key, refusalFallback = false).complete(ask)
        assertNull(off.exchanges.single().request.headers["anthropic-beta"])
        assertFalse("fallbacks" in off.exchanges.single().json)
    }

    @Test
    fun `the model the base url and the effort are configurable`() = runTest {
        val server = server(textReply)
        AnthropicLlm(server.http, key, model = "claude-haiku-5-5", baseUrl = "http://gateway.local:8080/", effort = Effort.MEDIUM).complete(ask)
        val exchange = server.exchanges.single()
        assertEquals("gateway.local", exchange.request.url.host)
        assertEquals(8080, exchange.request.url.port)
        assertEquals("/v1/messages", exchange.request.url.encodedPath)
        assertEquals("claude-haiku-5-5", exchange.json.text("model"))
        assertEquals("medium", exchange.json.at("output_config", "effort").jsonPrimitive.content)
    }

    @Test
    fun `a tool use reply is read block by block`() = runTest {
        val response = AnthropicLlm(server(toolUseReply).http, key).complete(ask)
        assertEquals(StopReason.TOOL_USE, response.stop)
        assertEquals("Opening it now.", response.message.text)
        assertEquals(
            listOf(ToolCall("toolu_01A09q90qw90lq917835lq9", "open_app", """{"app":"Hotstar"}""".json())),
            response.message.toolCalls,
        )
    }

    @Test
    fun `an assistant turn is sent back exactly as it arrived, reasoning included`() = runTest {
        val server = RecordingServer { if (it == 0) toolUseReply else textReply }
        val llm = AnthropicLlm(server.http, key)
        val first = llm.complete(ask)
        val result = ToolResult(first.message.toolCalls.single().id, """{"ok":true}""")
        llm.complete(ask.copy(messages = ask.messages + first.message + LlmMessage.ToolResults(listOf(result))))

        val messages = server.exchanges[1].json.getValue("messages").jsonArray
        assertEquals(listOf("user", "assistant", "user"), messages.map { it.jsonObject.text("role") })
        assertEquals(toolUseReply.json().getValue("content"), messages[1].at("content"))
        assertEquals(
            """[{"type":"tool_result","tool_use_id":"toolu_01A09q90qw90lq917835lq9","content":"{\"ok\":true}"}]""",
            messages[2].at("content").toString(),
        )
    }

    @Test
    fun `a failed tool result is flagged as an error`() = runTest {
        val server = server(textReply)
        val failedResult = LlmMessage.ToolResults(listOf(ToolResult("toolu_1", "no such app", isError = true)))
        AnthropicLlm(server.http, key).complete(ask.copy(messages = ask.messages + failedResult))
        val block = server.exchanges.single().json.getValue("messages").jsonArray.last().at("content").jsonArray.single()
        assertEquals(JsonPrimitive(true), block.at("is_error"))
    }

    @Test
    fun `another provider's assistant turn is rebuilt from its text and tool calls`() = runTest {
        val server = server(textReply)
        val foreign = LlmMessage.Assistant(
            "Opening it.",
            listOf(call("open_app", """{"app":"Hotstar"}""", id = "call_9")),
            ProviderTurn("openai", JsonPrimitive("not anthropic's")),
        )
        AnthropicLlm(server.http, key).complete(ask.copy(messages = ask.messages + foreign))
        assertEquals(
            """[{"type":"text","text":"Opening it."},{"type":"tool_use","id":"call_9","name":"open_app","input":{"app":"Hotstar"}}]""",
            server.exchanges.single().json.getValue("messages").jsonArray.last().at("content").toString(),
        )
    }

    @Test
    fun `screenshots travel as base64 jpeg images in user turns and tool results`() = runTest {
        val server = server(textReply)
        val messages = listOf(
            LlmMessage.User("what is on screen", jpegBase64 = "AAAA"),
            LlmMessage.ToolResults(listOf(ToolResult("toolu_1", "Done.", jpegBase64 = "BBBB"))),
        )
        AnthropicLlm(server.http, key).complete(ask.copy(messages = messages))
        val sent = server.exchanges.single().json.getValue("messages").jsonArray
        val image = sent[0].at("content").jsonArray.first()
        assertEquals("""{"type":"image","source":{"type":"base64","media_type":"image/jpeg","data":"AAAA"}}""", image.toString())
        val resultContent = sent[1].at("content").jsonArray.single().at("content").jsonArray
        assertEquals(listOf("text", "image"), resultContent.map { it.at("type").jsonPrimitive.content })
        assertEquals("BBBB", resultContent[1].at("source", "data").jsonPrimitive.content)
    }

    @Test
    fun `a refusal is reported as one and its partial text is dropped`() = runTest {
        val refusal = """
            {"id":"msg_03","type":"message","role":"assistant","model":"claude-sonnet-5-5",
             "content":[{"type":"text","text":"Sure, the first step is"}],
             "stop_reason":"refusal","stop_details":{"type":"refusal","category":"cyber","explanation":null},
             "usage":{"input_tokens":9,"output_tokens":5}}
        """.trimIndent()
        val response = AnthropicLlm(server(refusal).http, key).complete(ask)
        assertEquals(StopReason.REFUSAL, response.stop)
        assertEquals("", response.message.text)
        assertTrue(response.message.toolCalls.isEmpty())
    }

    @Test
    fun `a reply cut off at the token limit says so`() = runTest {
        val cut = textReply.replace("end_turn", "max_tokens")
        assertEquals(StopReason.MAX_TOKENS, AnthropicLlm(server(cut).http, key).complete(ask).stop)
    }

    @Test
    fun `api errors are sorted by status and keep the server's explanation`() = runTest {
        val rateLimited = """{"type":"error","error":{"type":"rate_limit_error","message":"Number of requests has exceeded your rate limit."},"request_id":"req_011"}"""
        val error = failureOf(server(rateLimited, HttpStatusCode.TooManyRequests))
        assertEquals(ProviderFailure.RATE_LIMITED, error.failure)
        assertEquals(429, error.status)
        assertEquals("anthropic", error.provider)
        assertTrue(error.message!!.contains("rate_limit_error"))
        assertTrue(error.message!!.contains("exceeded your rate limit"))

        val overloaded = """{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}"""
        assertEquals(ProviderFailure.UNAVAILABLE, failureOf(server(overloaded, HttpStatusCode(529, "Overloaded"))).failure)
        val invalid = """{"type":"error","error":{"type":"invalid_request_error","message":"max_tokens: Field required"}}"""
        assertEquals(ProviderFailure.INVALID_REQUEST, failureOf(server(invalid, HttpStatusCode.BadRequest)).failure)
        val billing = """{"type":"error","error":{"type":"billing_error","message":"Your credit balance is too low"}}"""
        assertEquals(ProviderFailure.BILLING, failureOf(server(billing, HttpStatusCode.PaymentRequired)).failure)
    }

    @Test
    fun `the api key never appears in an error, even when the server echoes it`() = runTest {
        val echo = """{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key: $key"}}"""
        val error = failureOf(server(echo, HttpStatusCode.Unauthorized))
        assertEquals(ProviderFailure.AUTH, error.failure)
        assertFalse(error.message!!.contains(key))
        assertFalse(error.toString().contains(key))
    }

    @Test
    fun `a reply that is not the expected json is a malformed response`() = runTest {
        assertEquals(ProviderFailure.MALFORMED_RESPONSE, failureOf(server("<html>gateway</html>")).failure)
        assertEquals(ProviderFailure.MALFORMED_RESPONSE, failureOf(server("""{"stop_reason":"end_turn"}""")).failure)
        val noId = """{"content":[{"type":"tool_use","name":"open_app","input":{}}],"stop_reason":"tool_use"}"""
        assertEquals(ProviderFailure.MALFORMED_RESPONSE, failureOf(server(noId)).failure)
    }

    @Test
    fun `an error page that is not json still becomes a provider failure`() = runTest {
        val error = failureOf(server("<html>Bad gateway</html>", HttpStatusCode.BadGateway))
        assertEquals(ProviderFailure.UNAVAILABLE, error.failure)
        assertEquals(502, error.status)
    }

    @Test
    fun `a connection that fails is a network failure without the key`() = runTest {
        val http = HttpClient(MockEngine { throw IOException("Connection reset") })
        val error = try {
            AnthropicLlm(http, key).complete(ask)
            null
        } catch (e: ProviderException) {
            e
        }
        assertEquals(ProviderFailure.NETWORK, error?.failure)
        assertFalse(error!!.message!!.contains(key))
    }
}
