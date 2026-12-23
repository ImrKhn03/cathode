package io.github.imrkhn03.cathode.remote.client

import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.protocol.Event
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.stick.core.EchoFeature
import io.github.imrkhn03.cathode.stick.core.MemoryStore
import io.github.imrkhn03.cathode.stick.core.TestStick
import java.net.ServerSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteControllerTest {
    private val echo = EchoFeature()
    private var stick = TestStick(features = listOf(echo))
    private var port = stick.server.start()
    private val blobs = MemoryStore()
    private val store = TvStore(blobs)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val controller = RemoteController(scope, store, "Test phone", deviceTag = "test-phone", retryDelayMs = 100)

    @After
    fun stop() {
        scope.cancel()
        stick.server.stop()
    }

    private fun within(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60_000) { block() } }

    private suspend fun pair(): SavedTv {
        controller.pair("Living room", "127.0.0.1", port)
        controller.connection.first { it is Connection.NeedsCode }
        controller.submitCode(stick.board.codes.receive())
        return (controller.connection.first { it is Connection.Connected } as Connection.Connected).tv
    }

    private suspend fun untilKeys(count: Int) {
        while (stick.device.keys.size < count) delay(10)
    }

    @Test
    fun `pairing asks for the code, then connects and remembers the TV`() = within {
        val tv = pair()
        assertEquals("Living room", tv.name)
        assertEquals(7, controller.status.first { it != null }?.volume)
        assertEquals(listOf("Netflix", "Spotify"), controller.apps.first { it.isNotEmpty() }.map { it.label })
        val reloaded = TvStore(blobs).tvs.value.single()
        assertEquals(tv.deviceId, reloaded.deviceId)
        assertEquals("stick-1", store.tvs.first { it.single().stickId.isNotEmpty() }.single().stickId)
    }

    @Test
    fun `adding a TV this remote already knows by its address reconnects without a new code`() = within {
        val tv = pair()
        controller.disconnect()
        controller.connection.first { it is Connection.Idle }

        controller.pair("192.168.0.6", "localhost", port)
        val connected = controller.connection.first { it is Connection.Connected || it is Connection.NeedsCode }

        assertEquals(tv.deviceId, (connected as Connection.Connected).tv.deviceId)
        assertEquals("localhost", store.tvs.value.single().host)
        assertEquals(1, stick.registry.devices.value.size)
        assertTrue(stick.board.codes.tryReceive().isFailure)
    }

    @Test
    fun `a remote that forgot the TV and pairs again is listed once on the TV`() = within {
        val first = pair()
        controller.forget(first)
        controller.connection.first { it is Connection.Idle }

        val second = pair()

        assertEquals(listOf(second.deviceId), stick.registry.devices.value.map { it.id })
    }

    @Test
    fun `this phone's tag is the same every time, hides what it was made from, and is empty without a seed`() {
        assertEquals(remoteTag("a1b2c3d4e5f60718"), remoteTag("a1b2c3d4e5f60718"))
        assertTrue(remoteTag("a1b2c3d4e5f60718") != remoteTag("a1b2c3d4e5f60719"))
        assertTrue("a1b2c3d4e5f60718" !in remoteTag("a1b2c3d4e5f60718"))
        assertEquals(32, remoteTag("a1b2c3d4e5f60718").length)
        assertEquals("", remoteTag(null))
    }

    @Test
    fun `keys sent from the remote arrive in order`() = within {
        pair()
        val presses = listOf(RemoteKey.DPAD_DOWN, RemoteKey.DPAD_DOWN, RemoteKey.DPAD_RIGHT, RemoteKey.OK)
        presses.forEach { controller.send(Command.Key(it)) }
        untilKeys(presses.size)
        assertEquals(presses, stick.device.keys.toList())
    }

    @Test
    fun `a wrong code ends in a clear failure and saves nothing`() = within {
        controller.pair("Living room", "127.0.0.1", port)
        controller.connection.first { it is Connection.NeedsCode }
        val shown = stick.board.codes.receive()
        controller.submitCode(if (shown == "111111") "222222" else "111111")
        val failed = controller.connection.first { it is Connection.Failed } as Connection.Failed
        assertEquals(FailureReason.WRONG_CODE, failed.reason)
        assertTrue(store.tvs.value.isEmpty())
    }

    @Test
    fun `a TV that is switched off is reported as unreachable`() = within {
        val free = ServerSocket(0).use { it.localPort }
        controller.connect(SavedTv("0011223344556677", "Bedroom", "127.0.0.1", free, "AAAA"))
        val failed = controller.connection.first { it is Connection.Failed } as Connection.Failed
        assertEquals(FailureReason.UNREACHABLE, failed.reason)
    }

    @Test
    fun `the remote reconnects by itself when the TV comes back`() = within {
        val tv = pair()
        val paired = stick.registry.devices.value.single()
        stick.server.stop()
        controller.connection.first { it is Connection.Connecting }
        assertNull(controller.status.value)

        stick = TestStick(port).also { it.registry.add(paired.name, paired.keyBytes(), 0) }
        stick.server.start()
        controller.connection.first { it is Connection.Connected }
        controller.send(Command.Key(RemoteKey.HOME))
        untilKeys(1)
        assertEquals(tv.deviceId, (controller.connection.value as Connection.Connected).tv.deviceId)
    }

    @Test
    fun `a remote the TV has removed stops retrying and says it is not paired`() = within {
        val tv = pair()
        stick.registry.remove(tv.deviceId)
        controller.send(Command.Key(RemoteKey.OK))
        val failed = controller.connection.first { it is Connection.Failed } as Connection.Failed
        assertEquals(FailureReason.NOT_PAIRED, failed.reason)
    }

    @Test
    fun `a refused command is surfaced to the remote`() = within {
        val tv = pair()
        stick.registry.setRole(tv.deviceId, DeviceRole.GUEST)
        val refusal = async(start = CoroutineStart.UNDISPATCHED) { controller.refusals.first() }
        controller.send(Command.Text("hello"))
        assertEquals(ErrorCode.FORBIDDEN, refusal.await().code)
    }

    @Test
    fun `a focused text field on the TV is shown and cleared`() = within {
        pair()
        stick.device.textFields.subscriptionCount.first { it > 0 }
        stick.device.textFields.emit(Event.TextField(focused = true, hint = "Search"))
        assertEquals("Search", controller.textField.first { it != null }?.hint)
        stick.device.textFields.emit(Event.TextField(focused = false))
        controller.textField.first { it == null }
    }

    @Test
    fun `disconnecting goes idle and stops sending`() = within {
        pair()
        controller.disconnect()
        controller.connection.first { it is Connection.Idle }
        controller.send(Command.Key(RemoteKey.OK))
        delay(200)
        assertTrue(stick.device.keys.isEmpty())
    }

    @Test
    fun `icons are fetched once and then served from memory`() = within {
        pair()
        val first = controller.icon("com.spotify.music")
        stick.server.stop()
        assertTrue(first != null && first.contentEquals(controller.icon("com.spotify.music")))
        assertNull(controller.icon("com.example.missing"))
    }

    @Test
    fun `what is playing on the TV shows up on the remote and clears when it stops`() = within {
        pair()
        stick.device.nowPlaying.value = NowPlaying(app = "com.spotify.music", title = "Blue in Green", playing = true)
        assertEquals("Blue in Green", controller.nowPlaying.first { it != null }?.title)
        stick.device.nowPlaying.value = null
        assertNull(controller.nowPlaying.first { it == null })
    }

    @Test
    fun `a feature call returns the TV's answer, and a refusal says why`() = within {
        pair()
        val ok = controller.call("echo", "say", buildJsonObject { put("text", "hello") }) as CallResult.Ok
        assertEquals(JsonPrimitive("hello"), ok.data.jsonObject["said"])
        val refused = controller.call("echo", "fail") as CallResult.Refused
        assertEquals(ErrorCode.UNAVAILABLE to "Not now", refused.code to refused.message)
    }

    @Test
    fun `feature events from the TV reach the remote`() = within {
        pair()
        val seen = async(start = CoroutineStart.UNDISPATCHED) { controller.featureEvents.first() }
        while (!seen.isCompleted) {
            echo.events.tryEmit(FeatureEvent(JsonPrimitive("ping")))
            delay(20)
        }
        assertEquals("echo" to JsonPrimitive("ping"), seen.await().let { it.feature to it.data })
    }

    @Test
    fun `calling with no TV connected is reported as unreachable`() = within {
        assertEquals(CallResult.Unreachable, controller.call("echo", "say"))
    }
}
