package io.github.imrkhn03.cathode.smarthome

import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.nio.channels.UnresolvedAddressException

enum class HaFailure { NOT_CONFIGURED, UNAUTHORIZED, NOT_FOUND, UNREACHABLE, BAD_RESPONSE }

class HomeAssistantException(val failure: HaFailure, message: String, cause: Throwable? = null) : Exception(message, cause)

data class HaScene(val id: EntityId, val name: String)

/** A light, switch or fan that can be turned on and off by name. */
data class HaControl(val id: EntityId, val name: String)

private val CONTROL_DOMAINS = setOf("light", "switch", "fan")

data class HaEntityState(val id: EntityId, val state: String, val attributes: JsonObject)

@Serializable
private data class StateDto(
    @SerialName("entity_id") val entityId: String,
    val state: String,
    val attributes: JsonObject = JsonObject(emptyMap()),
)

private val SERVICE_PART = Regex("[a-z0-9_]+")

/** The address without a trailing slash, or null when it is not an http or https address. */
fun normalizeHomeAssistantUrl(raw: String): String? {
    val uri = try {
        URI(raw.trim())
    } catch (e: URISyntaxException) {
        return null
    }
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return null
    val host = uri.host ?: return null
    if (uri.userInfo != null || uri.query != null || uri.fragment != null) return null
    val port = if (uri.port == -1) "" else ":${uri.port}"
    return "$scheme://$host$port${uri.rawPath.orEmpty().trimEnd('/')}"
}

/** Home Assistant's REST API. [baseUrl] comes from [normalizeHomeAssistantUrl]. The token only ever travels in the header. */
class HomeAssistantClient(
    private val http: HttpClient,
    private val baseUrl: String,
    private val token: Secret,
) {
    suspend fun callService(domain: String, service: String, data: JsonObject = JsonObject(emptyMap())) {
        require(SERVICE_PART.matches(domain) && SERVICE_PART.matches(service)) { "Not a Home Assistant service" }
        send(HttpMethod.Post, "/api/services/$domain/$service", data.toString())
    }

    suspend fun activateScene(scene: EntityId) {
        callService("scene", "turn_on", buildJsonObject { put("entity_id", scene.value) })
    }

    suspend fun scenes(): List<HaScene> = named(setOf("scene")).map { (id, name) -> HaScene(id, name) }

    suspend fun devices(): List<HaControl> = named(CONTROL_DOMAINS).map { (id, name) -> HaControl(id, name) }

    suspend fun switch(device: EntityId, on: Boolean) {
        callService(device.domain, if (on) "turn_on" else "turn_off", only(device))
    }

    /** Brightness for a light, speed for a fan; a switch has no level, so anything above nought turns it on. */
    suspend fun level(device: EntityId, percent: Int) {
        require(percent in 0..100) { "A level runs from 0 to 100" }
        when {
            percent == 0 -> switch(device, on = false)
            device.domain == "light" -> callService("light", "turn_on", only(device, "brightness_pct", percent))
            device.domain == "fan" -> callService("fan", "set_percentage", only(device, "percentage", percent))
            else -> switch(device, on = true)
        }
    }

    private fun only(device: EntityId, key: String? = null, value: Int = 0) = buildJsonObject {
        put("entity_id", device.value)
        if (key != null) put(key, value)
    }

    private suspend fun named(domains: Set<String>): List<Pair<EntityId, String>> =
        decode(ListSerializer(StateDto.serializer()), send(HttpMethod.Get, "/api/states"))
            .mapNotNull { it.toState() }
            .filter { it.id.domain in domains }
            .map { it.id to it.friendlyName() }
            .sortedBy { it.second.lowercase() }

    /** Null when Home Assistant has no such entity. */
    suspend fun state(entity: EntityId): HaEntityState? {
        val body = try {
            send(HttpMethod.Get, "/api/states/${entity.value}")
        } catch (e: HomeAssistantException) {
            if (e.failure == HaFailure.NOT_FOUND) return null
            throw e
        }
        val dto = decode(StateDto.serializer(), body)
        return HaEntityState(entity, dto.state, dto.attributes)
    }

    /** The still-image endpoint. Loading it needs the token as a bearer header. */
    fun cameraProxyUrl(camera: EntityId): String = "$baseUrl/api/camera_proxy/${camera.value}"

    /**
     * An address for the camera's current picture that loads without the long-lived token, because it
     * carries the short-lived one Home Assistant issues for that camera. Null when the camera offers none.
     */
    suspend fun cameraSnapshotUrl(camera: EntityId): String? =
        state(camera)?.text("entity_picture")?.takeIf { it.startsWith("/") }?.let { baseUrl + it }

    private suspend fun send(method: HttpMethod, path: String, body: String? = null): String {
        val (status, text) = try {
            val response = http.request(baseUrl + path) {
                this.method = method
                expectSuccess = false
                header(HttpHeaders.Authorization, "Bearer ${token.value}")
                if (body != null) setBody(TextContent(body, ContentType.Application.Json))
            }
            response.status to response.bodyAsText()
        } catch (e: IOException) {
            throw HomeAssistantException(HaFailure.UNREACHABLE, UNREACHABLE, e)
        } catch (e: UnresolvedAddressException) {
            throw HomeAssistantException(HaFailure.UNREACHABLE, UNREACHABLE, e)
        }
        return when {
            status.isSuccess() -> text
            status == HttpStatusCode.Unauthorized || status == HttpStatusCode.Forbidden ->
                throw HomeAssistantException(HaFailure.UNAUTHORIZED, "Home Assistant refused the token")
            status == HttpStatusCode.NotFound ->
                throw HomeAssistantException(HaFailure.NOT_FOUND, "Home Assistant does not know that")
            else -> throw HomeAssistantException(HaFailure.BAD_RESPONSE, "Home Assistant answered ${status.value}")
        }
    }

    private fun <T> decode(shape: DeserializationStrategy<T>, body: String): T = try {
        LenientJson.decodeFromString(shape, body)
    } catch (e: SerializationException) {
        throw HomeAssistantException(HaFailure.BAD_RESPONSE, "Home Assistant sent something unreadable", e)
    }

    private companion object {
        const val UNREACHABLE = "Home Assistant cannot be reached"
    }
}

private fun StateDto.toState(): HaEntityState? = EntityId.parse(entityId)?.let { HaEntityState(it, state, attributes) }

private fun HaEntityState.text(attribute: String): String? =
    (attributes[attribute] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun HaEntityState.friendlyName(): String =
    text("friendly_name") ?: id.value.substringAfter('.').replace('_', ' ')
