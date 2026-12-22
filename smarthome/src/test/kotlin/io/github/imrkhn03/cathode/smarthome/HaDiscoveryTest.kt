package io.github.imrkhn03.cathode.smarthome

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.PowerAction
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.protocol.StickMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HaDiscoveryTest {
    private val topics = HaTopics(haNodeId("stick-1"))
    private val device = HaDevice("Living room", volumeMax = 15, apps = listOf(NETFLIX, SPOTIFY))
    private val view = HaView(stickStatus(), playing(), listOf(NETFLIX, SPOTIFY))

    private fun config(component: String, objectId: String): JsonObject {
        val topic = "homeassistant/$component/cathode_stick-1/$objectId/config"
        val message = discoveryMessages(topics, device).single { it.topic == topic }
        return Json.parseToJsonElement(message.payload).jsonObject
    }

    private fun command(objectId: String, payload: String, retained: Boolean = false) =
        commandsFor(topics, view, MqttMessage("cathode/cathode_stick-1/$objectId/set", payload, retained))

    private fun states(view: HaView): Map<String, String> =
        stateMessages(topics, view).associate { it.topic.removePrefix("cathode/cathode_stick-1/").removeSuffix("/state") to it.payload }

    @Test
    fun `every entity is announced on the discovery topic of a component home assistant has over mqtt`() {
        val expected = listOf("state", "app", "title", "battery_temperature").map { "sensor" to it } +
            ("number" to "volume") + ("switch" to "power") +
            listOf("play_pause", "home", "back", "up", "down", "left", "right", "ok").map { "button" to it } +
            ("select" to "launch_app")
        assertEquals(
            expected.map { (component, objectId) -> "homeassistant/$component/cathode_stick-1/$objectId/config" },
            discoveryMessages(topics, device).map { it.topic },
        )
    }

    @Test
    fun `discovery configs are retained so home assistant finds them after a restart`() {
        assertTrue(discoveryMessages(topics, device).all { it.retained })
    }

    @Test
    fun `every entity has its own unique id and belongs to the one stick device`() {
        val configs = discoveryMessages(topics, device).map { Json.parseToJsonElement(it.payload).jsonObject }
        assertEquals(configs.size, configs.map { it["unique_id"] }.distinct().size)
        assertEquals(JsonPrimitive("cathode_stick-1_volume"), config("number", "volume")["unique_id"])
        val block = buildJsonObject {
            putJsonArray("identifiers") { add(JsonPrimitive("cathode_stick-1")) }
            put("name", "Living room")
            put("manufacturer", "Cathode")
            put("model", "Phone TV stick")
        }
        assertEquals(listOf(block), configs.map { it["device"] }.distinct())
    }

    @Test
    fun `every entity follows the stick's availability topic`() {
        val configs = discoveryMessages(topics, device).map { Json.parseToJsonElement(it.payload).jsonObject }
        assertEquals(listOf(JsonPrimitive("cathode/cathode_stick-1/availability")), configs.map { it["availability_topic"] }.distinct())
        assertEquals(listOf(JsonPrimitive("online")), configs.map { it["payload_available"] }.distinct())
        assertEquals(listOf(JsonPrimitive("offline")), configs.map { it["payload_not_available"] }.distinct())
    }

    @Test
    fun `sensors only report and buttons only take commands`() {
        val sensor = config("sensor", "title")
        assertEquals(JsonPrimitive("cathode/cathode_stick-1/title/state"), sensor["state_topic"])
        assertNull(sensor["command_topic"])
        val button = config("button", "home")
        assertEquals(JsonPrimitive("cathode/cathode_stick-1/home/set"), button["command_topic"])
        assertEquals(JsonPrimitive("PRESS"), button["payload_press"])
        assertNull(button["state_topic"])
    }

    @Test
    fun `the volume number runs from zero to the stick's top volume in whole steps`() {
        val volume = config("number", "volume")
        assertEquals(JsonPrimitive(0), volume["min"])
        assertEquals(JsonPrimitive(15), volume["max"])
        assertEquals(JsonPrimitive(1), volume["step"])
        assertEquals(JsonPrimitive("cathode/cathode_stick-1/volume/set"), volume["command_topic"])
        assertEquals(JsonPrimitive("cathode/cathode_stick-1/volume/state"), volume["state_topic"])
    }

    @Test
    fun `the battery temperature is a celsius measurement`() {
        val temperature = config("sensor", "battery_temperature")
        assertEquals(JsonPrimitive("temperature"), temperature["device_class"])
        assertEquals(JsonPrimitive("°C"), temperature["unit_of_measurement"])
        assertEquals(JsonPrimitive("measurement"), temperature["state_class"])
    }

    @Test
    fun `the power switch uses on and off`() {
        val power = config("switch", "power")
        assertEquals(JsonPrimitive("ON"), power["payload_on"])
        assertEquals(JsonPrimitive("OFF"), power["payload_off"])
    }

    @Test
    fun `the app select offers every installed app by its label`() {
        val expected = buildJsonArray {
            add(JsonPrimitive("Netflix"))
            add(JsonPrimitive("Spotify"))
        }
        assertEquals(expected, config("select", "launch_app")["options"])
    }

    @Test
    fun `with no apps known the select is withdrawn with an empty config`() {
        val messages = discoveryMessages(topics, device.copy(apps = emptyList()))
        assertEquals("", messages.single { it.topic.contains("/select/") }.payload)
        assertTrue(messages.filterNot { it.topic.contains("/select/") }.all { it.payload.isNotEmpty() })
    }

    @Test
    fun `a stick id with characters home assistant rejects still gives a valid node id`() {
        assertEquals("cathode_ab_12_cd-e", haNodeId("ab:12.cd-e"))
        assertThrows(IllegalArgumentException::class.java) { haNodeId("") }
    }

    @Test
    fun `state topics mirror the stick while something plays`() {
        assertEquals(
            mapOf(
                "state" to "playing",
                "app" to "Netflix",
                "title" to "Dune",
                "battery_temperature" to "31.5",
                "volume" to "7",
                "power" to "ON",
                "launch_app" to "Netflix",
            ),
            states(view),
        )
        assertTrue(stateMessages(topics, view).all { it.retained })
    }

    @Test
    fun `the state sensor tells paused, idle and standby apart`() {
        assertEquals("paused", states(view.copy(nowPlaying = playing(playing = false)))["state"])
        assertEquals("idle", states(view.copy(nowPlaying = null))["state"])
        val standby = states(view.copy(status = stickStatus(mode = StickMode.STANDBY, screenOn = false)))
        assertEquals("standby", standby["state"])
        assertEquals("OFF", standby["power"])
    }

    @Test
    fun `missing values are published as unknown rather than left stale`() {
        val bare = states(HaView(stickStatus(currentApp = null, batteryCelsius = null), null, listOf(NETFLIX)))
        assertEquals("", bare["title"])
        assertEquals("", bare["app"])
        assertEquals("None", bare["battery_temperature"])
        assertEquals("None", bare["launch_app"])
    }

    @Test
    fun `an app outside the list shows by package name and leaves the select unknown`() {
        val other = states(view.copy(status = stickStatus(currentApp = "org.example.player")))
        assertEquals("org.example.player", other["app"])
        assertEquals("None", other["launch_app"])
    }

    @Test
    fun `a title longer than home assistant's 255 character state limit is cut`() {
        assertEquals(255, states(view.copy(nowPlaying = playing(title = "x".repeat(300))))["title"]?.length)
    }

    @Test
    fun `each button press becomes its remote key`() {
        val keys = mapOf(
            "play_pause" to RemoteKey.PLAY_PAUSE,
            "home" to RemoteKey.HOME,
            "back" to RemoteKey.BACK,
            "up" to RemoteKey.DPAD_UP,
            "down" to RemoteKey.DPAD_DOWN,
            "left" to RemoteKey.DPAD_LEFT,
            "right" to RemoteKey.DPAD_RIGHT,
            "ok" to RemoteKey.OK,
        )
        keys.forEach { (objectId, key) ->
            assertEquals(objectId, listOf<Command>(Command.Key(key)), command(objectId, "PRESS"))
        }
    }

    @Test
    fun `the switch wakes the stick and sends it to standby`() {
        assertEquals(listOf<Command>(Command.Power(PowerAction.WAKE)), command("power", "ON"))
        assertEquals(listOf<Command>(Command.Power(PowerAction.STANDBY)), command("power", "OFF"))
    }

    @Test
    fun `a volume level becomes key presses from the current level`() {
        assertEquals(List(3) { Command.Key(RemoteKey.VOLUME_UP) }, command("volume", "10"))
        assertEquals(List(2) { Command.Key(RemoteKey.VOLUME_DOWN) }, command("volume", "5.0"))
        assertEquals(emptyList<Command>(), command("volume", "7"))
    }

    @Test
    fun `a volume beyond the range stops at the top`() {
        assertEquals(List(8) { Command.Key(RemoteKey.VOLUME_UP) }, command("volume", "99"))
    }

    @Test
    fun `picking an app in the select launches its package`() {
        assertEquals(listOf<Command>(Command.Launch("com.spotify.music")), command("launch_app", "Spotify"))
    }

    @Test
    fun `payloads that mean nothing give no command`() {
        assertEquals(emptyList<Command>(), command("volume", "loud"))
        assertEquals(emptyList<Command>(), command("volume", "NaN"))
        assertEquals(emptyList<Command>(), command("power", "TOGGLE"))
        assertEquals(emptyList<Command>(), command("home", "press me"))
        assertEquals(emptyList<Command>(), command("launch_app", "Unknown app"))
        assertEquals(emptyList<Command>(), command("title", "PRESS"))
        assertEquals(emptyList<Command>(), commandsFor(topics, view, MqttMessage("cathode/other_stick/home/set", "PRESS")))
    }

    @Test
    fun `a retained command is not replayed`() {
        assertEquals(emptyList<Command>(), command("home", "PRESS", retained = true))
    }

    @Test
    fun `switching the integration off empties every retained topic`() {
        val removal = removalMessages(topics)
        assertTrue(removal.all { it.retained && it.payload.isEmpty() })
        val cleared = removal.map { it.topic }.toSet()
        assertTrue(cleared.containsAll(discoveryMessages(topics, device).map { it.topic }))
        assertTrue(cleared.containsAll(stateMessages(topics, view).map { it.topic }))
        assertTrue("cathode/cathode_stick-1/availability" in cleared)
        assertFalse(cleared.any { it.endsWith("/set") })
    }
}
