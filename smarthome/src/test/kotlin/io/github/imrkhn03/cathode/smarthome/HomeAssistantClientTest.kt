package io.github.imrkhn03.cathode.smarthome

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

private const val TOKEN = "eyJ-long-lived-token"

private const val STATES = """
[
  {"entity_id": "scene.movie_night", "state": "2026-12-01T20:00:00+00:00", "attributes": {"friendly_name": "Movie night"}},
  {"entity_id": "light.sofa", "state": "on", "attributes": {"friendly_name": "Sofa"}},
  {"entity_id": "fan.ceiling", "state": "off", "attributes": {"friendly_name": "Ceiling fan"}},
  {"entity_id": "sensor.hall", "state": "21", "attributes": {"friendly_name": "Hall"}},
  {"entity_id": "scene.bright", "state": "unknown", "attributes": {}, "context": {"id": "1"}},
  {"entity_id": "Not An Entity", "state": "on"}
]
"""

fun haClient(
    dispatcher: CoroutineDispatcher? = null,
    handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
): HttpClient = HttpClient(MockEngine) {
    engine {
        this.dispatcher = dispatcher
        addHandler { handler(it) }
    }
}

fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK): HttpResponseData =
    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

class HomeAssistantClientTest {
    private val seen = mutableListOf<HttpRequestData>()

    private fun client(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        HomeAssistantClient(
            haClient {
                seen += it
                handler(it)
            },
            "http://ha.local:8123",
            Secret(TOKEN),
        )

    private suspend fun failureOf(block: suspend () -> Unit): HomeAssistantException? =
        try {
            block()
            null
        } catch (e: HomeAssistantException) {
            e
        }

    @Test
    fun `calling a service posts its data as json with the bearer token`() = runTest {
        val client = client { json("[]") }
        client.callService("light", "turn_on", buildJsonObject {
            put("entity_id", "light.sofa")
            put("brightness", 40)
        })
        val request = seen.single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("http://ha.local:8123/api/services/light/turn_on", request.url.toString())
        assertEquals("Bearer $TOKEN", request.headers[HttpHeaders.Authorization])
        assertEquals("""{"entity_id":"light.sofa","brightness":40}""", (request.body as TextContent).text)
        assertEquals("application/json", request.body.contentType.toString())
    }

    @Test
    fun `activating a scene calls scene turn_on with its entity`() = runTest {
        client { json("[]") }.activateScene(EntityId("scene.movie_night"))
        assertEquals("http://ha.local:8123/api/services/scene/turn_on", seen.single().url.toString())
        assertEquals("""{"entity_id":"scene.movie_night"}""", (seen.single().body as TextContent).text)
    }

    @Test
    fun `a service name that could change the path is refused before any request`() = runTest {
        val client = client { json("[]") }
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { client.callService("light/../config", "turn_on") }
        }
        assertEquals(0, seen.size)
    }

    @Test
    fun `scenes are the scene entities under their friendly names`() = runTest {
        val scenes = client { json(STATES) }.scenes()
        assertEquals(
            listOf(HaScene(EntityId("scene.bright"), "bright"), HaScene(EntityId("scene.movie_night"), "Movie night")),
            scenes,
        )
        assertEquals("http://ha.local:8123/api/states", seen.single().url.toString())
        assertEquals(HttpMethod.Get, seen.single().method)
    }

    @Test
    fun `devices are the lights, switches and fans under their friendly names`() = runTest {
        val devices = client { json(STATES) }.devices()
        assertEquals(listOf(HaControl(EntityId("fan.ceiling"), "Ceiling fan"), HaControl(EntityId("light.sofa"), "Sofa")), devices)
    }

    @Test
    fun `switching a device calls its own domain's turn_on or turn_off`() = runTest {
        val client = client { json("[]") }
        client.switch(EntityId("light.sofa"), on = false)
        client.switch(EntityId("fan.ceiling"), on = true)
        assertEquals(
            listOf("http://ha.local:8123/api/services/light/turn_off", "http://ha.local:8123/api/services/fan/turn_on"),
            seen.map { it.url.toString() },
        )
        assertEquals("""{"entity_id":"light.sofa"}""", (seen[0].body as TextContent).text)
    }

    @Test
    fun `a level is brightness for a light and speed for a fan, and zero turns either off`() = runTest {
        val client = client { json("[]") }
        client.level(EntityId("light.sofa"), 40)
        client.level(EntityId("fan.ceiling"), 75)
        client.level(EntityId("light.sofa"), 0)
        assertEquals(
            listOf(
                "http://ha.local:8123/api/services/light/turn_on",
                "http://ha.local:8123/api/services/fan/set_percentage",
                "http://ha.local:8123/api/services/light/turn_off",
            ),
            seen.map { it.url.toString() },
        )
        assertEquals("""{"entity_id":"light.sofa","brightness_pct":40}""", (seen[0].body as TextContent).text)
        assertEquals("""{"entity_id":"fan.ceiling","percentage":75}""", (seen[1].body as TextContent).text)
    }

    @Test
    fun `a level outside nought to a hundred is refused before any request`() = runTest {
        val client = client { json("[]") }
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { client.level(EntityId("light.sofa"), 140) }
        }
        assertEquals(0, seen.size)
    }

    @Test
    fun `an entity's state comes with its attributes`() = runTest {
        val state = client {
            json("""{"entity_id":"binary_sensor.doorbell","state":"on","attributes":{"device_class":"occupancy"}}""")
        }.state(EntityId("binary_sensor.doorbell"))
        assertEquals("on", state?.state)
        assertEquals(JsonPrimitive("occupancy"), state?.attributes?.get("device_class"))
        assertEquals("http://ha.local:8123/api/states/binary_sensor.doorbell", seen.single().url.toString())
    }

    @Test
    fun `an entity home assistant does not have has no state`() = runTest {
        assertNull(client { json("""{"message":"Entity not found."}""", HttpStatusCode.NotFound) }.state(EntityId("light.gone")))
    }

    @Test
    fun `a refused token is reported without repeating it`() = runTest {
        val client = client { json("401: Unauthorized", HttpStatusCode.Unauthorized) }
        val failure = failureOf { client.scenes() }
        assertEquals(HaFailure.UNAUTHORIZED, failure?.failure)
        assertFalse(failure.toString().contains(TOKEN))
    }

    @Test
    fun `a server that cannot be reached is reported as such`() = runTest {
        val client = client { throw IOException("Connection refused") }
        assertEquals(HaFailure.UNREACHABLE, failureOf { client.scenes() }?.failure)
    }

    @Test
    fun `an answer that is not the expected json is a bad response`() = runTest {
        val html = client { respond("<html>login</html>") }
        assertEquals(HaFailure.BAD_RESPONSE, failureOf { html.scenes() }?.failure)
        val broken = client { json("oops", HttpStatusCode.InternalServerError) }
        assertEquals(HaFailure.BAD_RESPONSE, failureOf { broken.scenes() }?.failure)
    }

    @Test
    fun `the camera snapshot url is home assistant's signed picture address`() = runTest {
        val client = client {
            json("""{"entity_id":"camera.front_door","state":"idle","attributes":{"entity_picture":"/api/camera_proxy/camera.front_door?token=abc123"}}""")
        }
        assertEquals(
            "http://ha.local:8123/api/camera_proxy/camera.front_door?token=abc123",
            client.cameraSnapshotUrl(EntityId("camera.front_door")),
        )
    }

    @Test
    fun `a camera without a picture has no snapshot url`() = runTest {
        val client = client { json("""{"entity_id":"camera.front_door","state":"unavailable","attributes":{}}""") }
        assertNull(client.cameraSnapshotUrl(EntityId("camera.front_door")))
    }

    @Test
    fun `the camera proxy url is the still image endpoint`() {
        val client = client { json("[]") }
        assertEquals("http://ha.local:8123/api/camera_proxy/camera.front_door", client.cameraProxyUrl(EntityId("camera.front_door")))
    }

    @Test
    fun `the base url loses its trailing slash and must be http`() {
        assertEquals("http://ha.local:8123", normalizeHomeAssistantUrl(" http://ha.local:8123/ "))
        assertEquals("https://home.example.org/ha", normalizeHomeAssistantUrl("HTTPS://home.example.org/ha/"))
        assertNull(normalizeHomeAssistantUrl("ha.local:8123"))
        assertNull(normalizeHomeAssistantUrl("ftp://ha.local"))
        assertNull(normalizeHomeAssistantUrl("http://user:pass@ha.local"))
        assertNull(normalizeHomeAssistantUrl("http://ha.local/?token=abc"))
    }

    @Test
    fun `entity ids are checked where they come in`() {
        assertEquals(EntityId("scene.movie_night"), EntityId.parse(" scene.movie_night "))
        assertEquals("scene", EntityId("scene.movie_night").domain)
        assertNull(EntityId.parse("scene"))
        assertNull(EntityId.parse("scene.Movie Night"))
        assertNull(EntityId.parse("scene.a/../b"))
        assertThrows(IllegalArgumentException::class.java) { EntityId("nope") }
    }
}
