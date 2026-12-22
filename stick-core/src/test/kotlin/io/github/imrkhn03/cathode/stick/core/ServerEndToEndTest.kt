package io.github.imrkhn03.cathode.stick.core

import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.LinkException
import io.github.imrkhn03.cathode.pairing.LinkFailure
import io.github.imrkhn03.cathode.pairing.PairedKey
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.protocol.Event
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.protocol.Reply
import io.github.imrkhn03.cathode.remote.client.RemoteClient
import io.github.imrkhn03.cathode.remote.client.RemoteSession
import io.github.imrkhn03.cathode.remote.client.UnreachableException
import java.net.ServerSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ServerEndToEndTest {
    private val echo = EchoFeature()
    private val stick = TestStick(features = listOf(echo))
    private val device = stick.device
    private val registry = stick.registry
    private val board = stick.board
    private val server = stick.server
    private val client = RemoteClient()
    private var port = 0

    @Before
    fun start() {
        port = server.start()
    }

    @After
    fun stop() {
        client.close()
        server.stop()
    }

    private fun within(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60_000) { block() } }

    private suspend fun CoroutineScope.pair(name: String = "Test phone"): Pair<PairedKey, RemoteSession> {
        var saved: PairedKey? = null
        val session = client.pairAndConnect(this, "127.0.0.1", port, name, { board.codes.receive() }) { saved = it }
        return saved!! to session
    }

    @Test
    fun `a paired remote presses keys on the TV`() = within {
        val (_, session) = pair()
        assertEquals(Reply.Ok, session.request(Command.Key(RemoteKey.DPAD_RIGHT)))
        assertEquals(Reply.Ok, session.request(Command.Key(RemoteKey.OK)))
        assertEquals(listOf(RemoteKey.DPAD_RIGHT, RemoteKey.OK), device.keys.toList())
        assertEquals("Test phone", server.connected.value.single().name)
        session.close()
    }

    @Test
    fun `the remote lists apps and launches one`() = within {
        val (_, session) = pair()
        val apps = (session.request(Command.ListApps) as Reply.Apps).apps
        assertEquals(listOf("Netflix", "Spotify"), apps.map { it.label })
        assertEquals(Reply.Ok, session.request(Command.Launch(apps.first().packageName)))
        assertEquals(listOf("com.netflix.mediaclient"), device.launched.toList())
        session.close()
    }

    @Test
    fun `the TV tells the remote when a text field gains focus`() = within {
        val (_, session) = pair()
        val seen = async { session.events.filterIsInstance<Event.TextField>().first() }
        device.textFields.subscriptionCount.first { it > 0 }
        device.textFields.emit(Event.TextField(focused = true, hint = "Search"))
        assertEquals(Event.TextField(focused = true, hint = "Search"), seen.await())
        session.close()
    }

    @Test
    fun `a status change is pushed with the remote's own role`() = within {
        val (saved, session) = pair()
        registry.setRole(saved.deviceId, DeviceRole.GUEST)
        val seen = async { session.events.filterIsInstance<Event.Status>().first() }
        device.statusChanges.subscriptionCount.first { it > 0 }
        device.volume = 9
        device.statusChanges.emit(Unit)
        val status = seen.await().status
        assertEquals(9, status.volume)
        assertEquals("GUEST", status.role)
        session.close()
    }

    @Test
    fun `a remote reconnects with its saved key and no code`() = within {
        val (saved, first) = pair()
        first.close()
        val again = client.connect(this, "127.0.0.1", port, saved)
        assertEquals(Reply.Ok, again.request(Command.Key(RemoteKey.BACK)))
        assertNull(board.showing)
        again.close()
    }

    @Test
    fun `demoting a remote to guest takes effect on its open connection`() = within {
        val (saved, session) = pair()
        assertEquals(Reply.Ok, session.request(Command.Text("first")))
        registry.setRole(saved.deviceId, DeviceRole.GUEST)
        assertEquals(ErrorCode.FORBIDDEN, (session.request(Command.Text("second")) as Reply.Error).code)
        assertEquals(Reply.Ok, session.request(Command.Key(RemoteKey.PLAY_PAUSE)))
        assertEquals(listOf("first"), device.typed.toList())
        session.close()
    }

    @Test
    fun `removing a remote cuts it off and it cannot come back`() = within {
        val (saved, session) = pair()
        registry.remove(saved.deviceId)
        assertEquals(ErrorCode.FORBIDDEN, (session.request(Command.Key(RemoteKey.OK)) as Reply.Error).code)
        assertTrue(device.keys.isEmpty())
        session.ended.join()
        val failure = runCatching { client.connect(this, "127.0.0.1", port, saved) }.exceptionOrNull()
        assertEquals(LinkFailure.UNKNOWN_DEVICE, (failure as LinkException).failure)
    }

    @Test
    fun `a wrong code is refused and nothing is paired`() = within {
        val failure = runCatching {
            client.pairAndConnect(this, "127.0.0.1", port, "Guesser", {
                if (board.codes.receive() == "111111") "222222" else "111111"
            }) {}
        }.exceptionOrNull()
        assertEquals(LinkFailure.WRONG_CODE, (failure as LinkException).failure)
        assertTrue(registry.devices.value.isEmpty())
    }

    @Test
    fun `a TV that is not there is reported as unreachable`() = within {
        val free = ServerSocket(0).use { it.localPort }
        val failure = runCatching {
            client.connect(this, "127.0.0.1", free, PairedKey("0011223344556677", ByteArray(32)))
        }.exceptionOrNull()
        assertTrue(failure is UnreachableException)
    }

    @Test
    fun `an event addressed to one remote is not shown to the others`() = within {
        val (key, first) = pair("First")
        val (_, second) = pair("Second")
        val firstSaw = async(start = CoroutineStart.UNDISPATCHED) { first.events.filterIsInstance<Event.Feature>().take(2).toList() }
        val secondSaw = async(start = CoroutineStart.UNDISPATCHED) { second.events.filterIsInstance<Event.Feature>().first() }
        while (!secondSaw.isCompleted) {
            echo.events.emit(FeatureEvent(JsonPrimitive("private"), to = key.deviceId))
            echo.events.emit(FeatureEvent(JsonPrimitive("everyone")))
            delay(20)
        }
        assertEquals(JsonPrimitive("everyone"), secondSaw.await().data)
        assertEquals(JsonPrimitive("private"), firstSaw.await().first().data)
        first.close()
        second.close()
    }

    @Test
    fun `the TV tells remotes what started playing`() = within {
        val (_, session) = pair()
        val seen = async(start = CoroutineStart.UNDISPATCHED) {
            session.events.filterIsInstance<Event.Playing>().first { it.nowPlaying != null }
        }
        device.nowPlaying.value = NowPlaying(app = "com.netflix.mediaclient", title = "Dark", playing = true)
        assertEquals("Dark", seen.await().nowPlaying?.title)
        session.close()
    }
}
