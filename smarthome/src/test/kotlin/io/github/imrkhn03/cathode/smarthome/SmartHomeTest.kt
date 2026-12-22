package io.github.imrkhn03.cathode.smarthome

import io.github.imrkhn03.cathode.protocol.AppCategory
import io.github.imrkhn03.cathode.protocol.AppEntry
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

private const val AVAILABILITY = "cathode/cathode_stick-1/availability"
private const val WHITE = 0xFFFFFFFF.toInt()
private const val BLACK = 0xFF000000.toInt()

@OptIn(ExperimentalCoroutinesApi::class)
class SmartHomeTest {
    private val store = HomeSettingsStore(MemoryBlobs())
    private val link = FakeMqttLink()
    private val sink = RecordingSink()
    private val udp = RecordingUdp()
    private val requests = CopyOnWriteArrayList<HttpRequestData>()
    private var doorbellState = "off"
    private var refuseToken = false
    private var frame: Frame? = solidFrame(8, 8, WHITE)

    private val broker = MqttSettings("tcp://broker.local:1883", "tv", Secret("hunter2"), discovery = true)
    private val homeAssistant = HomeAssistantSettings("http://ha.local:8123", Secret("eyJ-token"))

    private fun TestScope.home(): SmartHome {
        val http = haClient(StandardTestDispatcher(testScheduler)) { request ->
            requests += request
            if (refuseToken) return@haClient json("401: Unauthorized", HttpStatusCode.Unauthorized)
            when (request.url.encodedPath) {
                "/api/states/binary_sensor.doorbell" ->
                    json("""{"entity_id":"binary_sensor.doorbell","state":"$doorbellState","attributes":{}}""")
                "/api/states/camera.front_door" ->
                    json("""{"entity_id":"camera.front_door","state":"idle","attributes":{"entity_picture":"/api/camera_proxy/camera.front_door?token=abc"}}""")
                else -> json("[]")
            }
        }
        return SmartHome(store, link, http, sink, udp, { frame }, "stick-1") { testScheduler.currentTime }
    }

    private fun TestScope.running(): SmartHome {
        val home = home()
        home.onStatus(stickStatus())
        home.onApps(listOf(AppEntry("com.netflix.mediaclient", "Netflix", AppCategory.STREAMING)))
        backgroundScope.launch { home.run() }
        runCurrent()
        return home
    }

    private fun sceneCalls(): List<String> = requests
        .filter { it.method == HttpMethod.Post && it.url.encodedPath == "/api/services/scene/turn_on" }
        .map { (it.body as TextContent).text }

    @Test
    fun `with discovery on the stick connects with its last will and appears in home assistant`() = runTest {
        store.update { it.copy(mqtt = broker) }
        running()
        val session = link.sessions.single()
        assertEquals("tcp://broker.local:1883", session.brokerUrl)
        assertEquals("tv", session.username)
        assertEquals(Secret("hunter2"), session.password)
        assertEquals(MqttWill(AVAILABILITY, "offline", retained = true), session.will)
        assertEquals("online", link.retainedOnBroker()[AVAILABILITY])
        assertTrue(link.retainedOnBroker().containsKey("homeassistant/select/cathode_stick-1/launch_app/config"))
        assertEquals("Netflix", link.retainedOnBroker()["cathode/cathode_stick-1/app/state"])
    }

    @Test
    fun `nothing connects until a broker is set and wanted`() = runTest {
        running()
        store.update { it.copy(mqtt = MqttSettings("tcp://broker.local:1883")) }
        runCurrent()
        assertEquals(0, link.sessions.size)
    }

    @Test
    fun `changes on the stick reach home assistant`() = runTest {
        store.update { it.copy(mqtt = broker) }
        val home = running()
        home.onNowPlaying(playing(title = "Dune"))
        home.onStatus(stickStatus(volume = 11))
        runCurrent()
        assertEquals("playing", link.retainedOnBroker()["cathode/cathode_stick-1/state/state"])
        assertEquals("Dune", link.retainedOnBroker()["cathode/cathode_stick-1/title/state"])
        assertEquals("11", link.retainedOnBroker()["cathode/cathode_stick-1/volume/state"])
    }

    @Test
    fun `switching the integration off removes the entities and disconnects`() = runTest {
        store.update { it.copy(mqtt = broker) }
        running()
        assertTrue(link.retainedOnBroker().isNotEmpty())
        store.update { it.copy(mqtt = broker.copy(discovery = false)) }
        runCurrent()
        assertEquals(emptyMap<String, String>(), link.retainedOnBroker())
        assertEquals(MqttConnectionState.DISCONNECTED, link.state.value)
        assertEquals(1, link.sessions.size)
    }

    @Test
    fun `moving to another broker cleans up the old one first`() = runTest {
        store.update { it.copy(mqtt = broker) }
        running()
        val before = link.published.size
        store.update { it.copy(mqtt = broker.copy(brokerUrl = "tcp://other.local:1883")) }
        runCurrent()
        val removal = link.published.subList(before, before + removalMessages(HaTopics("cathode_stick-1")).size)
        assertTrue(removal.all { it.payload.isEmpty() && it.retained })
        assertEquals(listOf("tcp://broker.local:1883", "tcp://other.local:1883"), link.sessions.map { it.brokerUrl })
        assertEquals("online", link.retainedOnBroker()[AVAILABILITY])
    }

    @Test
    fun `a broker that refuses is tried again with a growing wait`() = runTest {
        link.refusals = 2
        store.update { it.copy(mqtt = broker) }
        running()
        assertEquals(0, link.sessions.size)
        advanceTimeBy(1_001)
        assertEquals(0, link.sessions.size)
        advanceTimeBy(2_000)
        assertEquals(1, link.sessions.size)
        assertEquals("online", link.retainedOnBroker()[AVAILABILITY])
    }

    @Test
    fun `stopping marks the stick offline, keeps its entities and disconnects`() = runTest {
        store.update { it.copy(mqtt = broker) }
        val home = home()
        home.onStatus(stickStatus())
        val job = launch { home.run() }
        runCurrent()
        job.cancelAndJoin()
        assertEquals("offline", link.retainedOnBroker()[AVAILABILITY])
        assertTrue(link.retainedOnBroker().keys.any { it.endsWith("/config") })
        assertEquals(MqttConnectionState.DISCONNECTED, link.state.value)
    }

    @Test
    fun `play and pause set the scenes the user mapped once playback settles`() = runTest {
        store.update {
            it.copy(homeAssistant = homeAssistant, scenes = SceneMapping(onPlay = EntityId("scene.dim"), onPause = EntityId("scene.half")))
        }
        val home = running()
        home.onNowPlaying(playing())
        advanceTimeBy(1_400)
        assertEquals(emptyList<String>(), sceneCalls())
        advanceTimeBy(200)
        assertEquals(listOf("""{"entity_id":"scene.dim"}"""), sceneCalls())
        home.onNowPlaying(playing(playing = false))
        advanceTimeBy(1_600)
        assertEquals(listOf("""{"entity_id":"scene.dim"}""", """{"entity_id":"scene.half"}"""), sceneCalls())
    }

    @Test
    fun `a pause that lasts a moment, as on skipping a track, leaves the lights alone`() = runTest {
        store.update {
            it.copy(homeAssistant = homeAssistant, scenes = SceneMapping(onPlay = EntityId("scene.dim"), onPause = EntityId("scene.half")))
        }
        val home = running()
        home.onNowPlaying(playing())
        advanceTimeBy(1_600)
        home.onNowPlaying(playing(playing = false))
        advanceTimeBy(500)
        home.onNowPlaying(playing(title = "Dune: Part Two"))
        advanceTimeBy(5_000)
        assertEquals(listOf("""{"entity_id":"scene.dim"}"""), sceneCalls())
    }

    @Test
    fun `a scene that could not be set shows as a problem until one works`() = runTest {
        store.update { it.copy(homeAssistant = homeAssistant, scenes = SceneMapping(onPlay = EntityId("scene.dim"))) }
        val home = running()
        refuseToken = true
        home.onNowPlaying(playing())
        advanceTimeBy(1_600)
        assertEquals("Home Assistant refused the token", home.status().problem)
        refuseToken = false
        home.onNowPlaying(null)
        advanceTimeBy(1_600)
        home.onNowPlaying(playing())
        advanceTimeBy(1_600)
        assertNull(home.status().problem)
    }

    @Test
    fun `an event with no scene mapped calls nothing`() = runTest {
        store.update { it.copy(homeAssistant = homeAssistant, scenes = SceneMapping(onPause = EntityId("scene.half"))) }
        val home = running()
        home.onNowPlaying(playing())
        advanceTimeBy(5_000)
        assertEquals(emptyList<String>(), sceneCalls())
    }

    @Test
    fun `a ring on the doorbell topic pops up once with the camera's snapshot`() = runTest {
        store.update {
            it.copy(
                mqtt = MqttSettings("tcp://broker.local:1883"),
                homeAssistant = homeAssistant,
                doorbell = DoorbellSettings(title = "Front door", topic = "bells/front", camera = EntityId("camera.front_door")),
            )
        }
        val home = running()
        assertEquals(listOf("bells/front"), link.subscriptions.toList())
        assertNull(link.sessions.single().will)
        assertEquals(emptyList<MqttMessage>(), link.published.toList())

        advanceTimeBy(1_000)
        link.deliver("bells/front", "ON")
        link.deliver("bells/front", "ON")
        advanceTimeBy(100)
        link.deliver("bells/front", "OFF")
        runCurrent()
        assertEquals(
            DoorbellEvent(1, "Front door", "http://ha.local:8123/api/camera_proxy/camera.front_door?token=abc", 1_000, 20_000),
            home.doorbell.value,
        )
        advanceTimeBy(20_000)
        assertNull(home.doorbell.value)
    }

    @Test
    fun `a retained ring replayed by the broker is not a press`() = runTest {
        store.update {
            it.copy(mqtt = MqttSettings("tcp://broker.local:1883"), doorbell = DoorbellSettings(topic = "bells/front"))
        }
        val home = running()
        link.deliver("bells/front", "ON", retained = true)
        runCurrent()
        assertNull(home.doorbell.value)
    }

    @Test
    fun `the doorbell topic is subscribed again after the connection returns`() = runTest {
        store.update {
            it.copy(mqtt = MqttSettings("tcp://broker.local:1883"), doorbell = DoorbellSettings(topic = "bells/front"))
        }
        running()
        link.drop()
        runCurrent()
        link.restore()
        runCurrent()
        assertEquals(listOf("bells/front"), link.subscriptions.toList())
    }

    @Test
    fun `a home assistant doorbell entity turning on pops up, but not what it read first`() = runTest {
        doorbellState = "on"
        store.update {
            it.copy(homeAssistant = homeAssistant, doorbell = DoorbellSettings(entity = EntityId("binary_sensor.doorbell")))
        }
        val home = running()
        advanceTimeBy(2_100)
        assertNull(home.doorbell.value)
        doorbellState = "off"
        advanceTimeBy(2_000)
        doorbellState = "on"
        advanceTimeBy(2_000)
        assertEquals(1L, home.doorbell.value?.id)
        assertNull(home.doorbell.value?.snapshotUrl)
    }

    @Test
    fun `bias lighting streams the picture's edge colours to the strip`() = runTest {
        store.update {
            it.copy(bias = BiasSettings(on = true, host = "wled.local", layout = StripLayout(top = 2), smoothing = 0f, framesPerSecond = 20))
        }
        running()
        val first = udp.sent.first()
        assertEquals("wled.local", first.host)
        assertEquals(21324, first.port)
        assertArrayEquals(byteArrayOf(2, 2, -1, -1, -1, -1, -1, -1), first.payload)
        advanceTimeBy(1_000)
        assertEquals(20, udp.sent.size)
    }

    @Test
    fun `switching bias lighting off stops the stream`() = runTest {
        val bias = BiasSettings(on = true, host = "wled.local", layout = StripLayout(top = 2))
        store.update { it.copy(bias = bias) }
        running()
        store.update { it.copy(bias = bias.copy(on = false)) }
        runCurrent()
        val sent = udp.sent.size
        advanceTimeBy(5_000)
        assertEquals(sent, udp.sent.size)
    }

    @Test
    fun `when protected video grabs as black the strip takes the artwork's colours`() = runTest {
        frame = solidFrame(8, 8, BLACK)
        store.update {
            it.copy(bias = BiasSettings(on = true, host = "wled.local", layout = StripLayout(top = 1), smoothing = 0f, framesPerSecond = 20))
        }
        val home = running()
        home.onArtworkColours(listOf(Rgb(200, 40, 0)))
        advanceTimeBy(1_000)
        assertArrayEquals(byteArrayOf(2, 2, 200.toByte(), 40, 0), udp.sent.last().payload)
        assertArrayEquals(byteArrayOf(2, 2, 0, 0, 0), udp.sent.first().payload)
    }

    @Test
    fun `status reflects the connection and the switches`() = runTest {
        store.update { it.copy(mqtt = broker, homeAssistant = homeAssistant) }
        val home = running()
        assertEquals(HomeStatus(MqttConnectionState.CONNECTED, discovery = true, homeAssistant = true, bias = false, doorbell = null), home.status())
    }
}
