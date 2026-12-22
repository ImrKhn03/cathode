package io.github.imrkhn03.cathode.voice

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

class FakeTv : TvTools {
    val calls = mutableListOf<Pair<String, Any?>>()
    var failure: Exception? = null

    private fun record(name: String, argument: Any?): JsonElement {
        calls += name to argument
        failure?.let { throw it }
        return buildJsonObject { put("ok", true) }
    }

    override suspend fun openApp(app: String) = record("openApp", app)
    override suspend fun searchTitles(query: TitleQuery) = record("searchTitles", query)
    override suspend fun playTitle(request: PlayRequest) = record("playTitle", request)
    override suspend fun mediaControl(action: MediaAction) = record("mediaControl", action)
    override suspend fun volumeAndPower(action: VolumePowerAction) = record("volumeAndPower", action)
    override suspend fun navigate(action: NavAction) = record("navigate", action)
    override suspend fun typeText(text: String, submit: Boolean) = record("typeText", text to submit)
    override suspend fun changeSetting(change: SettingChange) = record("changeSetting", change)
    override suspend fun watchlist(action: WatchlistAction) = record("watchlist", action)
    override suspend fun smartHome(action: SmartHomeAction) = record("smartHome", action)
    override suspend fun screenContext(question: String?) = record("screenContext", question)
    override suspend fun runRoutine(name: String) = record("runRoutine", name)
    override suspend fun agentTask(goal: String, app: String?) = record("agentTask", goal to app)
    override suspend fun showSearch(query: String) {
        record("showSearch", query)
    }
}

class ScriptedLlm(vararg replies: LlmResponse, override val id: String = "scripted") : LlmProvider {
    val requests = mutableListOf<LlmRequest>()
    var gate: CompletableDeferred<Unit>? = null
    var gateFromRequest = 1
    var failure: ProviderException? = null
    var onceScriptEnds: LlmResponse? = null
    private val script = ArrayDeque(replies.toList())

    override suspend fun complete(request: LlmRequest): LlmResponse {
        requests += request
        if (requests.size >= gateFromRequest) gate?.await()
        failure?.let { throw it }
        return script.removeFirstOrNull() ?: onceScriptEnds ?: error("No reply left in the script")
    }
}

fun says(text: String) = LlmResponse(LlmMessage.Assistant(text), StopReason.END)

fun asks(vararg calls: ToolCall, stop: StopReason = StopReason.TOOL_USE) =
    LlmResponse(LlmMessage.Assistant("", calls.toList()), stop)

fun call(name: String, arguments: String = "{}", id: String = "call_$name") = ToolCall(id, name, Json.parseToJsonElement(arguments))

fun JsonElement.at(vararg keys: String): JsonElement = keys.fold(this) { element, key -> element.jsonObject.getValue(key) }

fun String.json(): JsonObject = Json.parseToJsonElement(this).jsonObject

class Exchange(val request: HttpRequestData, val bytes: ByteArray) {
    val text: String get() = bytes.decodeToString()
    val json: JsonObject get() = text.json()
}

class RecordingServer(
    private val status: HttpStatusCode = HttpStatusCode.OK,
    private val contentType: String = "application/json",
    private val reply: (Int) -> String,
) {
    val exchanges = mutableListOf<Exchange>()

    val http = HttpClient(
        MockEngine { request ->
            exchanges += Exchange(request, request.body.toByteArray())
            respond(reply(exchanges.size - 1), status, headersOf(HttpHeaders.ContentType, contentType))
        },
    )
}

fun server(reply: String, status: HttpStatusCode = HttpStatusCode.OK) = RecordingServer(status) { reply }
