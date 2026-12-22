package io.github.imrkhn03.cathode.smarthome

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.RemoteKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HaBridgeTest {
    private val topics = HaTopics("cathode_stick-1")
    private val link = FakeMqttLink()
    private val sink = RecordingSink()
    private val bridge = HaBridge(link, sink, topics)
    private val view = HaView(stickStatus(), playing(), listOf(NETFLIX, SPOTIFY))
    private val availability = "cathode/cathode_stick-1/availability"

    private suspend fun TestScope.connected() {
        bridge.show(view)
        backgroundScope.launch { bridge.run() }
        link.connect(MqttSession("tcp://broker:1883", "cathode", will = bridge.will))
        runCurrent()
    }

    @Test
    fun `the last will marks the stick offline with a retained message`() {
        assertEquals(MqttWill(availability, "offline", retained = true), bridge.will)
    }

    @Test
    fun `on connect the stick announces itself, comes online and publishes its state`() = runTest {
        connected()
        val topicsInOrder = link.published.map { it.topic }
        val configs = discoveryMessages(topics, view.device).map { it.topic }
        assertEquals(configs, topicsInOrder.take(configs.size))
        assertEquals(availability, topicsInOrder[configs.size])
        assertEquals("online", link.retainedOnBroker()[availability])
        assertEquals("playing", link.retainedOnBroker()["cathode/cathode_stick-1/state/state"])
        assertEquals("7", link.retainedOnBroker()["cathode/cathode_stick-1/volume/state"])
        assertEquals(listOf("cathode/cathode_stick-1/+/set", "homeassistant/status"), link.subscriptions.toList())
    }

    @Test
    fun `nothing is announced before the stick's state is known`() = runTest {
        backgroundScope.launch { bridge.run() }
        link.connect(MqttSession("tcp://broker:1883", "cathode"))
        runCurrent()
        assertEquals(emptyList<MqttMessage>(), link.published.toList())
    }

    @Test
    fun `only the state that changed is published again`() = runTest {
        connected()
        link.published.clear()
        bridge.show(view.copy(status = stickStatus(volume = 9)))
        runCurrent()
        assertEquals(listOf(MqttMessage("cathode/cathode_stick-1/volume/state", "9", retained = true)), link.published.toList())
    }

    @Test
    fun `a new app list announces the select again`() = runTest {
        connected()
        link.published.clear()
        bridge.show(view.copy(apps = listOf(NETFLIX)))
        runCurrent()
        val select = link.payloadsOn("homeassistant/select/cathode_stick-1/launch_app/config").single()
        assertTrue(select.contains("\"options\":[\"Netflix\"]"))
    }

    @Test
    fun `a message on a command topic reaches the sink as a protocol command`() = runTest {
        connected()
        link.deliver("cathode/cathode_stick-1/play_pause/set", "PRESS")
        link.deliver("cathode/cathode_stick-1/launch_app/set", "Spotify")
        runCurrent()
        assertEquals(
            listOf(Command.Key(RemoteKey.PLAY_PAUSE), Command.Launch("com.spotify.music")),
            sink.commands.toList(),
        )
    }

    @Test
    fun `after the connection drops and returns it subscribes and announces again`() = runTest {
        connected()
        link.published.clear()
        link.drop()
        runCurrent()
        link.restore()
        runCurrent()
        assertEquals(listOf("cathode/cathode_stick-1/+/set", "homeassistant/status"), link.subscriptions.toList())
        assertEquals(listOf("online"), link.payloadsOn(availability))
        assertEquals(1, link.payloadsOn("homeassistant/switch/cathode_stick-1/power/config").size)
        assertEquals(listOf("playing"), link.payloadsOn("cathode/cathode_stick-1/state/state"))
    }

    @Test
    fun `home assistant starting up gets the announcement again`() = runTest {
        connected()
        link.published.clear()
        link.deliver("homeassistant/status", "online")
        runCurrent()
        assertEquals(1, link.payloadsOn("homeassistant/sensor/cathode_stick-1/state/config").size)
        assertEquals(listOf("online"), link.payloadsOn(availability))
        assertEquals(listOf("7"), link.payloadsOn("cathode/cathode_stick-1/volume/state"))
    }

    @Test
    fun `home assistant going away announces nothing`() = runTest {
        connected()
        link.published.clear()
        link.deliver("homeassistant/status", "offline")
        runCurrent()
        assertEquals(emptyList<MqttMessage>(), link.published.toList())
    }

    @Test
    fun `removing the stick leaves nothing retained on the broker`() = runTest {
        connected()
        assertTrue(link.retainedOnBroker().isNotEmpty())
        bridge.remove()
        assertEquals(emptyMap<String, String>(), link.retainedOnBroker())
    }

    @Test
    fun `going offline says so while the entities stay`() = runTest {
        connected()
        bridge.goOffline()
        assertEquals("offline", link.retainedOnBroker()[availability])
        assertTrue(link.retainedOnBroker().keys.any { it.endsWith("/config") })
    }

    @Test
    fun `a publish that fails is tried again while the connection holds`() = runTest {
        val flaky = object : MqttLink by link {
            var failures = 1
            override suspend fun publish(topic: String, payload: String, retain: Boolean) {
                if (failures > 0) {
                    failures--
                    throw MqttLinkException("Too many publishes in progress")
                }
                link.publish(topic, payload, retain)
            }
        }
        val retrying = HaBridge(flaky, sink, topics)
        retrying.show(view)
        backgroundScope.launch { retrying.run() }
        link.connect(MqttSession("tcp://broker:1883", "cathode"))
        runCurrent()
        assertEquals(null, link.retainedOnBroker()[availability])
        advanceTimeBy(6_000)
        assertEquals("online", link.retainedOnBroker()[availability])
    }
}
