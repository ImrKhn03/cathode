package io.github.imrkhn03.cathode.smarthome

import io.github.imrkhn03.cathode.protocol.Command
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSettingsTest {
    private fun patch(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private fun problemWith(json: String, from: HomeSettings = HomeSettings()): String? =
        try {
            from.patched(patch(json))
            null
        } catch (e: InvalidSettingsException) {
            e.message
        }

    @Test
    fun `settings survive a restart`() {
        val blobs = MemoryBlobs()
        val saved = HomeSettingsStore(blobs).update {
            it.copy(
                mqtt = MqttSettings("tcp://broker.local:1883", "tv", Secret("hunter2"), discovery = true),
                namedScenes = listOf(NamedScene("Movie night", EntityId("scene.movie"), listOf(Command.Launch("com.netflix.mediaclient")))),
            )
        }
        assertEquals(saved, HomeSettingsStore(blobs).settings.value)
    }

    @Test
    fun `an unreadable store starts from defaults`() {
        assertEquals(HomeSettings(), HomeSettingsStore(MemoryBlobs("{broken".encodeToByteArray())).settings.value)
        assertEquals(HomeSettings(), HomeSettingsStore(MemoryBlobs()).settings.value)
    }

    @Test
    fun `a patch changes only the fields it names`() {
        val before = HomeSettings(
            mqtt = MqttSettings("tcp://broker.local:1883", "tv", Secret("hunter2")),
            bias = BiasSettings(host = "wled.local", layout = StripLayout(top = 30, left = 17)),
        )
        val after = before.patched(patch("""{"mqtt":{"discovery":true},"bias":{"layout":{"right":17}}}"""))
        assertEquals(before.mqtt.copy(discovery = true), after.mqtt)
        assertEquals(StripLayout(top = 30, right = 17, left = 17), after.bias.layout)
        assertEquals("wled.local", after.bias.host)
    }

    @Test
    fun `a secret is set by its field and cleared by null`() {
        val set = HomeSettings().patched(patch("""{"homeAssistant":{"url":"http://ha.local:8123/","token":"abc"}}"""))
        assertEquals(HomeAssistantSettings("http://ha.local:8123", Secret("abc")), set.homeAssistant)
        assertNull(set.patched(patch("""{"homeAssistant":{"token":null}}""")).homeAssistant.token)
    }

    @Test
    fun `what a remote sees says whether a secret is set but never what it is`() {
        val settings = HomeSettings(
            mqtt = MqttSettings("tcp://broker.local:1883", "tv", Secret("hunter2")),
            homeAssistant = HomeAssistantSettings("http://ha.local:8123", null),
        )
        val seen = settings.redacted()
        assertFalse(seen.toString().contains("hunter2"))
        assertEquals(JsonPrimitive(true), seen.getValue("mqtt").jsonObject["passwordSet"])
        assertNull(seen.getValue("mqtt").jsonObject["password"])
        assertEquals(JsonPrimitive(false), seen.getValue("homeAssistant").jsonObject["tokenSet"])
        assertNull(seen.getValue("homeAssistant").jsonObject["token"])
        assertEquals(JsonPrimitive("tv"), seen.getValue("mqtt").jsonObject["username"])
    }

    @Test
    fun `sending back what was read changes nothing`() {
        val settings = HomeSettings(
            mqtt = MqttSettings("tcp://broker.local:1883", "tv", Secret("hunter2"), discovery = true),
            scenes = SceneMapping(onPlay = EntityId("scene.dim")),
            namedScenes = listOf(NamedScene("Movie night", EntityId("scene.movie"), listOf(Command.Launch("com.netflix.mediaclient")))),
            bias = BiasSettings(host = "wled.local", layout = StripLayout(top = 30)),
        )
        assertEquals(settings, settings.patched(settings.redacted()))
    }

    @Test
    fun `commands in a named scene use the wire format`() {
        val after = HomeSettings().patched(
            patch("""{"namedScenes":[{"name":" Movie night ","scene":"scene.movie","commands":[{"t":"launch","packageName":"com.netflix.mediaclient"}]}]}"""),
        )
        assertEquals(
            listOf(NamedScene("Movie night", EntityId("scene.movie"), listOf(Command.Launch("com.netflix.mediaclient")))),
            after.namedScenes,
        )
    }

    @Test
    fun `addresses are stored in their normal form and blanks as unset`() {
        val after = HomeSettings().patched(
            patch("""{"mqtt":{"brokerUrl":"mqtt://broker.local","username":"  "},"doorbell":{"topic":" ","ringPayload":""},"bias":{"host":" wled.local "}}"""),
        )
        assertEquals("tcp://broker.local:1883", after.mqtt.brokerUrl)
        assertNull(after.mqtt.username)
        assertNull(after.doorbell.topic)
        assertNull(after.doorbell.ringPayload)
        assertEquals("wled.local", after.bias.host)
    }

    @Test
    fun `settings that cannot work are refused by name`() {
        assertEquals("mqtt.brokerUrl is not a broker address", problemWith("""{"mqtt":{"brokerUrl":"http://nope"}}"""))
        assertEquals("homeAssistant.url is not an http address", problemWith("""{"homeAssistant":{"url":"ha.local"}}"""))
        assertEquals("doorbell.topic must be one topic, not a filter", problemWith("""{"doorbell":{"topic":"bells/#"}}"""))
        assertEquals("doorbell.camera must be a camera entity", problemWith("""{"doorbell":{"camera":"light.porch"}}"""))
        assertEquals("doorbell.dismissAfterMs is out of range", problemWith("""{"doorbell":{"dismissAfterMs":0}}"""))
        assertEquals("bias.port is not a port", problemWith("""{"bias":{"port":70000}}"""))
        assertEquals("bias.host must be a host name or address", problemWith("""{"bias":{"host":"http://wled.local/"}}"""))
        assertEquals("bias.maxBrightness goes from 0 to 255", problemWith("""{"bias":{"maxBrightness":300}}"""))
        assertEquals("bias.layout counts cannot be negative", problemWith("""{"bias":{"layout":{"top":-1}}}"""))
        assertEquals("bias.layout holds at most 1500 LEDs", problemWith("""{"bias":{"layout":{"top":1000,"bottom":1000}}}"""))
        assertEquals("namedScenes need different names", problemWith("""{"namedScenes":[{"name":"Movie"},{"name":"movie"}]}"""))
    }

    @Test
    fun `a patch in the wrong shape is refused without echoing what was sent`() {
        val shape = "The settings are not in the expected shape"
        assertEquals(shape, problemWith("""{"homeAssistant":{"token":{"secret":"abc123"}}}"""))
        assertEquals(shape, problemWith("""{"unknownSection":{}}"""))
        assertEquals(shape, problemWith("""{"mqtt":{"brokerUrl":"tcp://broker.local","typo":1}}"""))
        assertEquals(shape, problemWith("""{"scenes":{"onPlay":"not an entity"}}"""))
        assertEquals(shape, problemWith("""{"bias":{"layout":{"start":"MIDDLE"}}}"""))
    }

    @Test
    fun `printing the settings hides the secrets`() {
        val text = HomeSettings(
            mqtt = MqttSettings(password = Secret("hunter2")),
            homeAssistant = HomeAssistantSettings(token = Secret("eyJ-token")),
        ).toString()
        assertFalse(text.contains("hunter2"))
        assertFalse(text.contains("eyJ-token"))
        assertTrue(text.contains("••••"))
    }

    @Test
    fun `secrets are stored so the stick can use them after a restart`() {
        val blobs = MemoryBlobs()
        HomeSettingsStore(blobs).update { it.copy(homeAssistant = HomeAssistantSettings("http://ha.local:8123", Secret("eyJ-token"))) }
        assertEquals(Secret("eyJ-token"), HomeSettingsStore(blobs).settings.value.homeAssistant.token)
        assertEquals(JsonNull, HomeSettings().redacted().getValue("doorbell").jsonObject["camera"])
    }
}
