package io.github.imrkhn03.cathode.voice

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiCompatibleTest {
    private val key = "sk-test-abcdef123456"
    private val openApp = TvToolRegistry.specs.first { it.name == "open_app" }
    private val ask = LlmRequest("You are a TV.", listOf(LlmMessage.User("open hotstar")), listOf(openApp))

    private val toolCallReply = """
        {
          "id": "chatcmpl-9x",
          "object": "chat.completion",
          "model": "gpt-test",
          "choices": [{
            "index": 0,
            "message": {
              "role": "assistant",
              "content": null,
              "tool_calls": [{"id": "call_abc", "type": "function", "function": {"name": "open_app", "arguments": "{\"app\":\"Hotstar\"}"}}]
            },
            "finish_reason": "tool_calls"
          }],
          "usage": {"prompt_tokens": 80, "completion_tokens": 16, "total_tokens": 96}
        }
    """.trimIndent()

    private fun textReply(finish: String = "stop") =
        """{"choices":[{"index":0,"message":{"role":"assistant","content":"Hotstar is open."},"finish_reason":"$finish"}]}"""

    private suspend fun failureOf(block: suspend () -> Unit): ProviderException =
        try {
            block()
            throw AssertionError("expected a ProviderException")
        } catch (e: ProviderException) {
            e
        }

    @Test
    fun `chat goes to chat completions with a bearer key`() = runTest {
        val server = server(textReply())
        OpenAiCompatibleLlm(server.http, key, model = "gpt-test").complete(ask)
        val request = server.exchanges.single().request
        assertEquals("api.openai.com", request.url.host)
        assertEquals("/v1/chat/completions", request.url.encodedPath)
        assertEquals("Bearer $key", request.headers[HttpHeaders.Authorization])
        assertEquals("application/json", request.body.contentType.toString())
    }

    @Test
    fun `the body has the system message first and tools as functions`() = runTest {
        val server = server(textReply())
        OpenAiCompatibleLlm(server.http, key, model = "gpt-test").complete(ask)
        val body = server.exchanges.single().json
        assertEquals("gpt-test", body.text("model"))
        assertEquals(
            """[{"role":"system","content":"You are a TV."},{"role":"user","content":"open hotstar"}]""",
            body.getValue("messages").toString(),
        )
        val tool = body.getValue("tools").jsonArray.single()
        assertEquals("function", tool.at("type").jsonPrimitive.content)
        assertEquals("open_app", tool.at("function", "name").jsonPrimitive.content)
        assertEquals(openApp.schema, tool.at("function", "parameters"))
    }

    @Test
    fun `a local server is reached at its own address without a key`() = runTest {
        val server = server(textReply())
        OpenAiCompatibleLlm(server.http, apiKey = "", model = "llama3", baseUrl = "http://localhost:11434/v1").complete(ask)
        val request = server.exchanges.single().request
        assertEquals("localhost", request.url.host)
        assertEquals(11434, request.url.port)
        assertEquals("/v1/chat/completions", request.url.encodedPath)
        assertNull(request.headers[HttpHeaders.Authorization])
    }

    @Test
    fun `tool calls are read with their arguments parsed`() = runTest {
        val response = OpenAiCompatibleLlm(server(toolCallReply).http, key, model = "gpt-test").complete(ask)
        assertEquals(StopReason.TOOL_USE, response.stop)
        assertEquals("", response.message.text)
        assertEquals(listOf(ToolCall("call_abc", "open_app", """{"app":"Hotstar"}""".json())), response.message.toolCalls)
    }

    @Test
    fun `tool calls and their results are sent back in openai's shape`() = runTest {
        val server = RecordingServer { if (it == 0) toolCallReply else textReply() }
        val llm = OpenAiCompatibleLlm(server.http, key, model = "gpt-test")
        val first = llm.complete(ask)
        val results = LlmMessage.ToolResults(listOf(ToolResult("call_abc", """{"ok":true}""")))
        llm.complete(ask.copy(messages = ask.messages + first.message + results))

        val messages = server.exchanges[1].json.getValue("messages").jsonArray
        assertEquals(listOf("system", "user", "assistant", "tool"), messages.map { it.jsonObject.text("role") })
        assertEquals(JsonNull, messages[2].at("content"))
        val sentCall = messages[2].at("tool_calls").jsonArray.single()
        assertEquals("call_abc", sentCall.at("id").jsonPrimitive.content)
        assertEquals("function", sentCall.at("type").jsonPrimitive.content)
        assertEquals("""{"app":"Hotstar"}""", sentCall.at("function", "arguments").jsonPrimitive.content)
        assertEquals("""{"role":"tool","tool_call_id":"call_abc","content":"{\"ok\":true}"}""", messages[3].toString())
    }

    @Test
    fun `arguments the model wrote badly are passed on for the dispatcher to refuse`() = runTest {
        val broken = toolCallReply.replace("""{\"app\":\"Hotstar\"}""", """{\"app\": Hotstar""")
        val call = OpenAiCompatibleLlm(server(broken).http, key, model = "gpt-test").complete(ask).message.toolCalls.single()
        assertEquals(JsonPrimitive("{\"app\": Hotstar"), call.arguments)
        assertTrue(ToolDispatcher(FakeTv()).dispatch(call).isError)
    }

    @Test
    fun `screenshots follow tool results as a user turn with image urls`() = runTest {
        val server = server(textReply())
        val results = LlmMessage.ToolResults(listOf(ToolResult("call_abc", "Done.", jpegBase64 = "BBBB")))
        OpenAiCompatibleLlm(server.http, key, model = "gpt-test").complete(ask.copy(messages = ask.messages + results))
        val messages = server.exchanges.single().json.getValue("messages").jsonArray
        assertEquals(listOf("system", "user", "tool", "user"), messages.map { it.jsonObject.text("role") })
        val picture = messages[3].at("content").jsonArray.last()
        assertEquals("data:image/jpeg;base64,BBBB", picture.at("image_url", "url").jsonPrimitive.content)
    }

    @Test
    fun `length and content filter endings are told apart from a normal stop`() = runTest {
        suspend fun stopFor(finish: String) =
            OpenAiCompatibleLlm(server(textReply(finish)).http, key, model = "gpt-test").complete(ask).stop
        assertEquals(StopReason.END, stopFor("stop"))
        assertEquals(StopReason.MAX_TOKENS, stopFor("length"))
        assertEquals(StopReason.REFUSAL, stopFor("content_filter"))
    }

    @Test
    fun `api errors keep their explanation and lose the key`() = runTest {
        val body = """{"error":{"message":"Incorrect API key provided: $key.","type":"invalid_request_error","param":null,"code":"invalid_api_key"}}"""
        val error = failureOf { OpenAiCompatibleLlm(server(body, HttpStatusCode.Unauthorized).http, key, model = "gpt-test").complete(ask) }
        assertEquals(ProviderFailure.AUTH, error.failure)
        assertEquals(401, error.status)
        assertTrue(error.message!!.contains("Incorrect API key provided"))
        assertFalse(error.message!!.contains(key))
    }

    @Test
    fun `a reply with no choices is a malformed response`() = runTest {
        val error = failureOf { OpenAiCompatibleLlm(server("""{"choices":[]}""").http, key, model = "gpt-test").complete(ask) }
        assertEquals(ProviderFailure.MALFORMED_RESPONSE, error.failure)
    }

    @Test
    fun `speech is uploaded as one multipart recording and comes back as a final transcript`() = runTest {
        val server = server("""{"text":" pause the movie "}""")
        val stt = OpenAiCompatibleSpeechToText(server.http, key, model = "whisper-test", language = "hi")
        val chunks = flowOf(byteArrayOf(1, 2, 3), byteArrayOf(4, 5))

        assertEquals(listOf<Transcript>(Transcript.Final("pause the movie")), stt.transcribe(chunks, AudioFormat.OGG_OPUS).toList())

        val exchange = server.exchanges.single()
        assertEquals("/v1/audio/transcriptions", exchange.request.url.encodedPath)
        assertEquals("Bearer $key", exchange.request.headers[HttpHeaders.Authorization])
        assertTrue(exchange.request.body.contentType.toString().startsWith("multipart/form-data"))
        val form = String(exchange.bytes, Charsets.ISO_8859_1)
        assertTrue(form.contains("name=model") || form.contains("name=\"model\""))
        assertTrue(form.contains("whisper-test"))
        assertTrue(form.contains("name=language") || form.contains("name=\"language\""))
        assertTrue(form.contains("filename=\"speech.ogg\""))
        assertTrue(form.contains("Content-Type: audio/ogg"))
        assertTrue(form.contains(String(byteArrayOf(1, 2, 3, 4, 5), Charsets.ISO_8859_1)))
    }

    @Test
    fun `nothing is uploaded until the transcript is collected`() = runTest {
        val server = server("""{"text":"pause"}""")
        OpenAiCompatibleSpeechToText(server.http, key, model = "whisper-test").transcribe(flowOf(byteArrayOf(1)), AudioFormat.WAV)
        assertTrue(server.exchanges.isEmpty())
    }

    @Test
    fun `a transcription without text is a malformed response`() = runTest {
        val stt = OpenAiCompatibleSpeechToText(server("""{"segments":[]}""").http, key, model = "whisper-test")
        val error = failureOf { stt.transcribe(flowOf(byteArrayOf(1)), AudioFormat.WAV).toList() }
        assertEquals(ProviderFailure.MALFORMED_RESPONSE, error.failure)
    }

    @Test
    fun `text is sent to the speech endpoint and the audio bytes come back`() = runTest {
        val audio = byteArrayOf(73, 68, 51, 4, 0)
        val exchanges = mutableListOf<Exchange>()
        val http = HttpClient(
            MockEngine { request ->
                exchanges += Exchange(request, (request.body as TextContent).text.encodeToByteArray())
                respond(audio, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "audio/mpeg"))
            },
        )
        val spoken = OpenAiCompatibleTextToSpeech(http, key, model = "tts-test", voice = "alloy").synthesize("Paused.")

        assertArrayEquals(audio, spoken.bytes)
        assertEquals("audio/mpeg", spoken.mime)
        val exchange = exchanges.single()
        assertEquals("/v1/audio/speech", exchange.request.url.encodedPath)
        assertEquals("Bearer $key", exchange.request.headers[HttpHeaders.Authorization])
        assertEquals("""{"model":"tts-test","input":"Paused.","voice":"alloy","response_format":"mp3"}""", exchange.text)
    }

    @Test
    fun `a speech failure is a provider failure`() = runTest {
        val body = """{"error":{"message":"Rate limit reached","type":"requests","code":"rate_limit_exceeded"}}"""
        val tts = OpenAiCompatibleTextToSpeech(server(body, HttpStatusCode.TooManyRequests).http, key, model = "tts-test", voice = "alloy")
        assertEquals(ProviderFailure.RATE_LIMITED, failureOf { tts.synthesize("Paused.") }.failure)
    }
}
