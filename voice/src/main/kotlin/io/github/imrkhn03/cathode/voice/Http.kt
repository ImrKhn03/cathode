package io.github.imrkhn03.cathode.voice

import io.ktor.client.HttpClient
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal val VoiceJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/** Where a request goes and the secret that must never appear in anything it throws. */
internal class Endpoint(val provider: String, baseUrl: String, val secret: String) {
    private val base = baseUrl.trimEnd('/')

    fun url(path: String) = "$base$path"

    fun scrub(text: String): String = if (secret.isBlank()) text else text.replace(secret, "[key]")
}

internal fun HttpRequestBuilder.json(body: JsonElement) {
    setBody(TextContent(body.toString(), ContentType.Application.Json))
}

internal suspend fun HttpClient.send(endpoint: Endpoint, path: String, build: HttpRequestBuilder.() -> Unit): HttpResponse {
    val response = try {
        post(endpoint.url(path), build)
    } catch (e: CancellationException) {
        throw e
    } catch (e: ResponseException) {
        e.response
    } catch (e: Exception) {
        throw ProviderException(endpoint.provider, ProviderFailure.NETWORK, "Could not reach ${endpoint.provider}", cause = e)
    }
    if (!response.status.isSuccess()) throw rejection(endpoint, response.status, response.bodyAsText())
    return response
}

internal suspend fun HttpClient.sendForJson(endpoint: Endpoint, path: String, build: HttpRequestBuilder.() -> Unit): JsonObject =
    parseObject(endpoint, send(endpoint, path, build).bodyAsText())

internal fun parseObject(endpoint: Endpoint, body: String): JsonObject =
    try {
        VoiceJson.parseToJsonElement(body) as? JsonObject
    } catch (e: SerializationException) {
        null
    } ?: throw malformed(endpoint, "the reply was not a JSON object")

internal fun malformed(endpoint: Endpoint, what: String) = ProviderException(
    endpoint.provider,
    ProviderFailure.MALFORMED_RESPONSE,
    "${endpoint.provider} sent a reply that could not be read: $what",
)

private fun rejection(endpoint: Endpoint, status: HttpStatusCode, body: String): ProviderException {
    val error = runCatching { VoiceJson.parseToJsonElement(body) }.getOrNull()
        .let { (it as? JsonObject)?.get("error") as? JsonObject }
    val type = error?.text("type")
    val detail = error?.text("message")?.let { ": ${endpoint.scrub(it).take(MAX_DETAIL)}" }.orEmpty()
    val failure = when (status.value) {
        401, 403 -> ProviderFailure.AUTH
        402 -> ProviderFailure.BILLING
        429 -> ProviderFailure.RATE_LIMITED
        in 400..499 -> ProviderFailure.INVALID_REQUEST
        else -> ProviderFailure.UNAVAILABLE
    }
    val label = listOfNotNull("HTTP ${status.value}", type).joinToString(" ")
    return ProviderException(endpoint.provider, failure, "${endpoint.provider} refused the request ($label)$detail", status.value)
}

private const val MAX_DETAIL = 300
