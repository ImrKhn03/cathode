package io.github.imrkhn03.cathode.smarthome

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

@OptIn(ExperimentalCoroutinesApi::class)
class HomeFeatureTest {
    private val owner = Caller("phone-1", "Imran's phone", DeviceRole.OWNER)
    private val store = HomeSettingsStore(MemoryBlobs())
    private val link = FakeMqttLink()
    private val sink = RecordingSink()
    private val requests = CopyOnWriteArrayList<HttpRequestData>()
    private var haStatus = HttpStatusCode.OK
    private val http = haClient {
        requests += it
        json(
            """[{"entity_id":"scene.movie","state":"unknown","attributes":{"friendly_name":"Movie"}},{"entity_id":"light.sofa","state":"on"}]""",
            haStatus,
        )
    }
    private val home = SmartHome(store, link, http, sink, RecordingUdp(), { null }, "stick-1")
    private val feature = HomeFeature(home, store)

    private fun args(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private suspend fun call(action: String, json: String = "{}"): JsonElement = feature.call(owner, action, args(json))

    private suspend fun refusal(action: String, json: String = "{}"): FeatureException? =
        try {
            call(action, json)
            null
        } catch (e: FeatureException) {
            e
        }

    private fun withHomeAssistant() {
        store.update { it.copy(homeAssistant = HomeAssistantSettings("http://ha.local:8123", Secret("eyJ-token"))) }
    }

    @Test
    fun `the feature is called home`() {
        assertEquals("home", feature.name)
    }

    @Test
    fun `reading needs read, scenes and lights need power, settings need manage`() {
        assertEquals(Permission.READ, feature.permission("status"))
        assertEquals(Permission.READ, feature.permission("scenes.list"))
        assertEquals(Permission.POWER, feature.permission("scenes.activate"))
        assertEquals(Permission.POWER, feature.permission("bias.set"))
        assertEquals(Permission.NAVIGATE, feature.permission("doorbell.dismiss"))
        assertEquals(Permission.MANAGE, feature.permission("settings.get"))
        assertEquals(Permission.MANAGE, feature.permission("settings.set"))
        assertNull(feature.permission("settings.steal"))
    }

    @Test
    fun `status tells what is connected and switched on`() = runTest {
        assertEquals(
            args("""{"mqtt":"DISCONNECTED","discovery":false,"homeAssistant":false,"bias":false,"doorbell":null,"problem":null}"""),
            call("status"),
        )
        withHomeAssistant()
        assertEquals(JsonPrimitive(true), call("status").jsonObject["homeAssistant"])
    }

    @Test
    fun `settings go in with their secrets and come back without them`() = runTest {
        val answer = call(
            "settings.set",
            """{"mqtt":{"brokerUrl":"mqtt://broker.local","username":"tv","password":"hunter2","discovery":true},
                "homeAssistant":{"url":"http://ha.local:8123","token":"eyJ-token"},
                "scenes":{"onPlay":"scene.dim","onPause":"scene.half"},
                "bias":{"host":"wled.local","layout":{"top":30,"right":17,"bottom":30,"left":17,"start":"BOTTOM_LEFT","direction":"CLOCKWISE","depth":0.1}}}""",
        )
        assertEquals(Secret("hunter2"), store.settings.value.mqtt.password)
        assertEquals(Secret("eyJ-token"), store.settings.value.homeAssistant.token)
        assertEquals(SceneMapping(EntityId("scene.dim"), EntityId("scene.half")), store.settings.value.scenes)
        assertEquals(94, store.settings.value.bias.layout.ledCount)
        assertFalse(answer.toString().contains("hunter2"))
        assertFalse(answer.toString().contains("eyJ-token"))
        assertEquals(JsonPrimitive("tcp://broker.local:1883"), answer.jsonObject.getValue("mqtt").jsonObject["brokerUrl"])
    }

    @Test
    fun `reading settings never returns a secret`() = runTest {
        store.update {
            it.copy(
                mqtt = MqttSettings("tcp://broker.local:1883", "tv", Secret("hunter2")),
                homeAssistant = HomeAssistantSettings("http://ha.local:8123", Secret("eyJ-token")),
            )
        }
        val answer = call("settings.get")
        assertFalse(answer.toString().contains("hunter2"))
        assertFalse(answer.toString().contains("eyJ-token"))
        assertEquals(JsonPrimitive(true), answer.jsonObject.getValue("mqtt").jsonObject["passwordSet"])
        assertEquals(JsonPrimitive(true), answer.jsonObject.getValue("homeAssistant").jsonObject["tokenSet"])
    }

    @Test
    fun `settings that cannot work are a bad request and change nothing`() = runTest {
        val refused = refusal("settings.set", """{"mqtt":{"brokerUrl":"http://nope"},"bias":{"on":true}}""")
        assertEquals(ErrorCode.BAD_REQUEST, refused?.code)
        assertEquals("mqtt.brokerUrl is not a broker address", refused?.message)
        assertEquals(HomeSettings(), store.settings.value)
    }

    @Test
    fun `listing scenes gives home assistant's scenes and the named ones`() = runTest {
        withHomeAssistant()
        store.update { it.copy(namedScenes = listOf(NamedScene("Movie night", EntityId("scene.movie"), listOf(Command.GetStatus)))) }
        assertEquals(
            args("""{"scenes":[{"id":"scene.movie","name":"Movie"}],"named":[{"name":"Movie night","scene":"scene.movie","commands":1}]}"""),
            call("scenes.list"),
        )
    }

    @Test
    fun `without home assistant only the named scenes are listed`() = runTest {
        store.update { it.copy(namedScenes = listOf(NamedScene("Quiet", commands = listOf(Command.GetStatus)))) }
        val answer = call("scenes.list").jsonObject
        assertEquals(0, answer.getValue("scenes").jsonArray.size)
        assertEquals(JsonNull, answer.getValue("named").jsonArray.single().jsonObject["scene"])
        assertEquals(0, requests.size)
    }

    @Test
    fun `activating a scene turns it on in home assistant`() = runTest {
        withHomeAssistant()
        assertEquals(args("""{"activated":"scene.movie"}"""), call("scenes.activate", """{"scene":"scene.movie"}"""))
        val request = requests.single()
        assertEquals("http://ha.local:8123/api/services/scene/turn_on", request.url.toString())
        assertEquals("""{"entity_id":"scene.movie"}""", (request.body as TextContent).text)
    }

    @Test
    fun `movie night by name sets the scene and then runs its commands`() = runTest {
        withHomeAssistant()
        val commands = listOf(Command.Launch("com.netflix.mediaclient"), Command.Call("phone", "silence"))
        store.update { it.copy(namedScenes = listOf(NamedScene("Movie night", EntityId("scene.movie"), commands))) }
        assertEquals(args("""{"activated":"Movie night"}"""), call("scenes.activate", """{"name":"movie night"}"""))
        assertEquals("http://ha.local:8123/api/services/scene/turn_on", requests.single().url.toString())
        assertEquals(commands, sink.commands.toList())
    }

    @Test
    fun `a scene request that names nothing usable is refused`() = runTest {
        withHomeAssistant()
        assertEquals(ErrorCode.BAD_REQUEST, refusal("scenes.activate")?.code)
        assertEquals(ErrorCode.BAD_REQUEST, refusal("scenes.activate", """{"scene":"light.sofa"}""")?.code)
        assertEquals(ErrorCode.BAD_REQUEST, refusal("scenes.activate", """{"scene":"scene.a","name":"b"}""")?.code)
        assertEquals(ErrorCode.NOT_FOUND, refusal("scenes.activate", """{"name":"game night"}""")?.code)
        assertEquals(0, requests.size)
    }

    @Test
    fun `home assistant problems come back as unavailable`() = runTest {
        assertEquals(ErrorCode.UNAVAILABLE, refusal("scenes.activate", """{"scene":"scene.movie"}""")?.code)
        withHomeAssistant()
        haStatus = HttpStatusCode.Unauthorized
        val refused = refusal("scenes.list")
        assertEquals(ErrorCode.UNAVAILABLE, refused?.code)
        assertFalse(refused?.message.orEmpty().contains("eyJ-token"))
    }

    @Test
    fun `bias lighting is switched on and off once the strip is set up`() = runTest {
        assertEquals(ErrorCode.UNAVAILABLE, refusal("bias.set", """{"on":true}""")?.code)
        store.update { it.copy(bias = BiasSettings(host = "wled.local", layout = StripLayout(top = 30))) }
        assertEquals(args("""{"on":true}"""), call("bias.set", """{"on":true}"""))
        assertTrue(store.settings.value.bias.on)
        assertEquals(args("""{"on":false}"""), call("bias.set", """{"on":false}"""))
        assertFalse(store.settings.value.bias.on)
        assertEquals(ErrorCode.BAD_REQUEST, refusal("bias.set", """{"on":"yes"}""")?.code)
    }

    @Test
    fun `an unknown action is not found`() = runTest {
        assertEquals(ErrorCode.NOT_FOUND, refusal("lights.explode")?.code)
    }

    private fun TestScope.running(): List<FeatureEvent> {
        val events = CopyOnWriteArrayList<FeatureEvent>()
        backgroundScope.launch { feature.events.collect { events += it } }
        backgroundScope.launch { home.run() }
        runCurrent()
        return events
    }

    @Test
    fun `a ring reaches every remote as a feature event and can be dismissed`() = runTest {
        store.update {
            it.copy(
                mqtt = MqttSettings("tcp://broker.local:1883"),
                doorbell = DoorbellSettings(title = "Front door", topic = "bells/front"),
            )
        }
        val events = running()
        link.deliver("bells/front", "ON")
        runCurrent()
        val ring = events.single()
        assertNull(ring.to)
        assertEquals(JsonPrimitive("doorbell.ring"), ring.data.jsonObject["type"])
        assertEquals(JsonPrimitive("Front door"), ring.data.jsonObject["title"])
        assertEquals(JsonPrimitive(20_000), ring.data.jsonObject["dismissAfterMs"])
        assertEquals(JsonPrimitive("Front door"), call("status").jsonObject.getValue("doorbell").jsonObject["title"])

        assertEquals(args("""{"dismissed":true}"""), call("doorbell.dismiss"))
        runCurrent()
        assertEquals(args("""{"type":"doorbell.dismissed","id":1}"""), events.last().data)
        assertEquals(JsonNull, call("status").jsonObject["doorbell"])
        assertEquals(args("""{"dismissed":false}"""), call("doorbell.dismiss"))
    }

    @Test
    fun `a pop-up nobody dismisses tells the remotes when it goes`() = runTest {
        store.update {
            it.copy(mqtt = MqttSettings("tcp://broker.local:1883"), doorbell = DoorbellSettings(topic = "bells/front", dismissAfterMs = 10_000))
        }
        val events = running()
        link.deliver("bells/front", "ON")
        advanceTimeBy(10_001)
        assertEquals(
            listOf(JsonPrimitive("doorbell.ring"), JsonPrimitive("doorbell.dismissed")),
            events.map { it.data.jsonObject["type"] },
        )
    }
}
