package io.github.imrkhn03.cathode.web

import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.EditAction
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.protocol.Event
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.protocol.Packet
import io.github.imrkhn03.cathode.protocol.PowerAction
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.protocol.Reply
import io.ktor.websocket.Frame
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebServerTest {
    private var stage = Stage()

    @After
    fun stop() = stage.close()

    private fun restage(limits: WebLimits) {
        stage.close()
        stage = Stage(limits)
    }

    private fun forbidden(reply: Reply) = assertEquals(ErrorCode.FORBIDDEN, (reply as Reply.Error).code)

    private val say = buildJsonObject { put("text", "hi") }

    @Test
    fun `a guest presses a key and it reaches the TV`() = stage.within {
        stage.guest(stage.pass().token) {
            assertEquals(Reply.Ok, ask(Command.Key(RemoteKey.DPAD_UP)))
            assertEquals(Reply.Ok, ask(Command.Key(RemoteKey.VOLUME_UP)))
            assertEquals(listOf(RemoteKey.DPAD_UP, RemoteKey.VOLUME_UP), stage.device.keys.toList())
            assertEquals("GUEST", (ask(Command.GetStatus) as Reply.Status).status.role)
        }
    }

    @Test
    fun `a guest is told who they are and never their token`() = stage.within {
        val issued = stage.pass()
        stage.guest(issued.token, name = "Asha") {
            assertEquals("Asha", welcome.getValue("name").jsonPrimitive.content)
            assertEquals(issued.pass.expiresAtMs.toString(), welcome.getValue("expiresAtMs").jsonPrimitive.content)
            assertTrue(welcome.getValue("id").jsonPrimitive.content.startsWith("web-"))
            assertFalse(welcome.toString().contains(issued.token))
            assertEquals(listOf("Asha"), stage.server.guests.value.map { it.name })
        }
    }

    @Test
    fun `a guest receives a pushed status event`() = stage.within {
        stage.guest(stage.pass().token) {
            ask(Command.GetStatus)
            stage.device.volume = 11
            var pushed: Packet? = null
            while (pushed !is Packet.Push) {
                stage.device.statusChanges.emit(Unit)
                pushed = nextWithin(200)
            }
            val status = (pushed.event as Event.Status).status
            assertEquals(11, status.volume)
            assertEquals("GUEST", status.role)
        }
    }

    @Test
    fun `a guest receives text field and now playing events`() = stage.within {
        stage.guest(stage.pass().token) {
            assertEquals(Packet.Push(Event.Playing(null)), next())
            val song = NowPlaying(app = "Spotify", title = "Song", playing = true)
            stage.device.nowPlaying.value = song
            assertEquals(Packet.Push(Event.Playing(song)), next())
            val field = Event.TextField(focused = true, hint = "Search")
            var pushed: Packet? = null
            while (pushed == null) {
                stage.device.textFields.emit(field)
                pushed = nextWithin(200)
            }
            assertEquals(Packet.Push(field), pushed)
        }
    }

    @Test
    fun `a guest cannot run owner commands over the web socket`() = stage.within {
        stage.guest(stage.pass().token) {
            forbidden(ask(Command.Power(PowerAction.STANDBY)))
            forbidden(ask(Command.Launch("com.netflix.mediaclient")))
            forbidden(ask(Command.Text("hello")))
            forbidden(ask(Command.Edit(EditAction.CLEAR)))
            forbidden(ask(Command.Preview()))
            forbidden(ask(Command.Open("https://example.com")))
            assertEquals(emptyList<String>(), stage.device.launched.toList())
            assertEquals(emptyList<String>(), stage.device.typed.toList())
            assertEquals(emptyList<String>(), stage.device.opened.toList())
        }
    }

    @Test
    fun `a guest cannot call a feature action that needs MANAGE`() = stage.within {
        stage.guest(stage.pass().token, name = "Asha") {
            forbidden(ask(Command.Call("echo", "admin", say)))
            val said = (ask(Command.Call("echo", "say", say)) as Reply.Data).data as JsonObject
            assertEquals(JsonPrimitive("Asha"), said["from"])
            assertEquals(ErrorCode.NOT_FOUND, (ask(Command.Call("echo", "nope")) as Reply.Error).code)
        }
    }

    @Test
    fun `a guest claiming another role or name in hello is still a guest`() = stage.within {
        stage.socket {
            send(Frame.Text("""{"hello":"${stage.pass().token}","name":"Owner","role":"OWNER","id":"web-admin"}"""))
            incoming.receive()
            val guest = GuestSocket(this, JsonObject(emptyMap()))
            forbidden(guest.ask(Command.Call("echo", "admin", say)))
            assertEquals("GUEST", (guest.ask(Command.GetStatus) as Reply.Status).status.role)
        }
    }

    @Test
    fun `feature events for another device are not sent`() = stage.within {
        stage.guest(stage.pass().token) {
            val mine = welcome.getValue("id").jsonPrimitive.content
            ask(Command.GetStatus)
            var pushed: Packet? = null
            while (pushed !is Packet.Push || pushed.event !is Event.Feature) {
                stage.echo.events.emit(FeatureEvent(JsonPrimitive("theirs"), to = "someone-else"))
                stage.echo.events.emit(FeatureEvent(JsonPrimitive("mine"), to = mine))
                pushed = nextWithin(200)
            }
            assertEquals(Event.Feature("echo", JsonPrimitive("mine")), pushed.event)
            stage.echo.events.emit(FeatureEvent(JsonPrimitive("theirs"), to = "someone-else"))
            stage.echo.events.emit(FeatureEvent(JsonPrimitive("everyone")))
            var later = next()
            while (later == Packet.Push(Event.Feature("echo", JsonPrimitive("mine")))) later = next()
            assertEquals(Packet.Push(Event.Feature("echo", JsonPrimitive("everyone"))), later)
        }
    }

    @Test
    fun `a wrong token is turned away before any command runs`() = stage.within {
        stage.pass()
        stage.socket {
            send(Frame.Text("""{"hello":"AAAAAAAAAAAAAAAAAAAAAA","name":"Mallory"}"""))
            send(Frame.Text("""{"t":"req","id":1,"command":{"t":"key","key":"HOME"}}"""))
            assertEquals(4401.toShort(), closeReason.await()?.code)
        }
        assertEquals(emptyList<RemoteKey>(), stage.device.keys.toList())
    }

    @Test
    fun `a command sent instead of hello is turned away`() = stage.within {
        stage.socket {
            send(Frame.Text("""{"t":"req","id":1,"command":{"t":"key","key":"HOME"}}"""))
            assertEquals(4400.toShort(), closeReason.await()?.code)
        }
        assertEquals(emptyList<RemoteKey>(), stage.device.keys.toList())
    }

    @Test
    fun `a socket that never says hello is closed`() {
        restage(WebLimits(helloTimeoutMs = 150))
        stage.within {
            stage.socket { assertEquals(4400.toShort(), closeReason.await()?.code) }
        }
    }

    @Test
    fun `repeated bad tokens lock the address out even with a good token`() = stage.within {
        val good = stage.pass().token
        repeat(5) {
            stage.socket {
                send(Frame.Text("""{"hello":"wrong-token-number-$it","name":"Mallory"}"""))
                assertEquals(4401.toShort(), closeReason.await()?.code)
            }
        }
        stage.socket {
            send(Frame.Text("""{"hello":"$good","name":"Mallory"}"""))
            val reason = closeReason.await()
            assertEquals(4429.toShort(), reason?.code)
            assertEquals("30", reason?.message)
        }
        stage.clock.addAndGet(30_000)
        stage.guest(good) { assertEquals(Reply.Ok, ask(Command.Key(RemoteKey.OK))) }
    }

    @Test
    fun `revoking a pass closes its live socket`() = stage.within {
        val issued = stage.pass()
        stage.guest(issued.token) {
            assertEquals(Reply.Ok, ask(Command.Key(RemoteKey.OK)))
            stage.passes.revoke(issued.pass.id)
            assertEquals(4401.toShort(), closeCode())
        }
        stage.socket {
            send(Frame.Text("""{"hello":"${issued.token}","name":"Asha"}"""))
            assertEquals(4401.toShort(), closeReason.await()?.code)
        }
    }

    @Test
    fun `a pass expiring closes its live socket`() = stage.within {
        val issued = stage.pass()
        stage.guest(issued.token) {
            assertEquals(Reply.Ok, ask(Command.Key(RemoteKey.OK)))
            stage.clock.addAndGet(GuestPasses.DEFAULT_TTL_MS)
            assertEquals(4401.toShort(), closeCode())
        }
    }

    @Test
    fun `a guest leaving is reported once their last socket closes`() = stage.within {
        var id = ""
        stage.guest(stage.pass().token) {
            id = welcome.getValue("id").jsonPrimitive.content
            ask(Command.GetStatus)
        }
        while (stage.hooks.left.isEmpty()) delay(20)
        assertEquals(listOf(id), stage.hooks.left.toList())
        assertEquals(emptyList<ConnectedGuest>(), stage.server.guests.value)
    }

    @Test
    fun `a token in the query string is refused`() {
        val token = stage.pass().token
        assertEquals(400, stage.upgrade("/ws?t=$token").status)
        assertEquals(400, stage.upgrade("/ws?token=$token").status)
        assertEquals(400, stage.upgrade("/ws?x").status)
        assertEquals(101, stage.upgrade("/ws").status)
    }

    @Test
    fun `a web socket from another origin is refused`() {
        val port = stage.port
        assertEquals(403, stage.upgrade(origin = "http://evil.example").status)
        assertEquals(403, stage.upgrade(origin = "http://127.0.0.1:${port + 1}").status)
        assertEquals(403, stage.upgrade(origin = "http://127.0.0.2:$port").status)
        assertEquals(403, stage.upgrade(origin = "null").status)
        assertEquals(403, stage.upgrade(origin = null).status)
        assertEquals(403, stage.upgrade(origin = "http://127.0.0.1:$port/").status)
    }

    @Test
    fun `a host that is not an address or a local name is refused`() {
        val port = stage.port
        assertEquals(421, stage.request("GET", "/", host = "evil.example:$port").status)
        assertEquals(421, stage.request("GET", "/", host = "localhost:$port").status)
        assertEquals(421, stage.request("GET", "/", host = null).status)
        assertEquals(421, stage.upgrade(host = "evil.example:$port", origin = "http://evil.example:$port").status)
        assertEquals(200, stage.request("GET", "/", host = "cathode.local:$port").status)
        assertEquals(200, stage.request("GET", "/", host = "[::1]:$port").status)
        assertEquals(101, stage.upgrade(host = "cathode.local:$port", origin = "http://cathode.local:$port").status)
    }

    @Test
    fun `a state changing request from another origin is refused`() {
        assertEquals(403, stage.request("POST", "/admin/api/code", origin = "http://evil.example").status)
        assertEquals(403, stage.request("POST", "/admin/api/code", origin = null).status)
        assertEquals(403, stage.request("DELETE", "/admin/api/passes", origin = "http://evil.example").status)
        assertNull(stage.board.code)
    }

    @Test
    fun `a frame over the size limit closes the socket and runs nothing`() {
        restage(WebLimits(maxFrameBytes = 1024))
        stage.within {
            stage.guest(stage.pass().token) {
                assertEquals(Reply.Ok, ask(Command.Key(RemoteKey.OK)))
                sendRaw("""{"t":"req","id":9,"command":{"t":"text","text":"${"x".repeat(4000)}"}}""")
                assertNotNull(closeCode())
            }
            assertEquals(listOf(RemoteKey.OK), stage.device.keys.toList())
            assertEquals(emptyList<String>(), stage.device.typed.toList())
        }
    }

    @Test
    fun `commands past the rate limit are refused, not run`() {
        restage(WebLimits(commandBurst = 5, commandsPerSecond = 2))
        stage.within {
            stage.guest(stage.pass().token) {
                val replies = List(8) { ask(Command.Key(RemoteKey.DPAD_DOWN)) }
                assertEquals(List(5) { Reply.Ok }, replies.take(5))
                replies.drop(5).forEach { assertEquals(ErrorCode.UNAVAILABLE, (it as Reply.Error).code) }
                assertEquals(5, stage.device.keys.size)
                stage.clock.addAndGet(1_000)
                assertEquals(listOf(Reply.Ok, Reply.Ok), List(2) { ask(Command.Key(RemoteKey.DPAD_DOWN)) })
                assertTrue(ask(Command.Key(RemoteKey.DPAD_DOWN)) is Reply.Error)
            }
        }
    }

    @Test
    fun `an idle socket is closed`() {
        restage(WebLimits(idleTimeoutMs = 200))
        stage.within {
            stage.guest(stage.pass().token) { assertEquals(4408.toShort(), closeCode()) }
        }
    }

    @Test
    fun `an unreadable packet closes the socket`() = stage.within {
        stage.guest(stage.pass().token) {
            sendRaw("""{"t":"req","id":1,"command":{"t":"selfDestruct"}}""")
            assertEquals(4400.toShort(), closeCode())
        }
    }

    @Test
    fun `no more sockets per pass than the limit`() {
        restage(WebLimits(maxSocketsPerPass = 1))
        stage.within {
            val token = stage.pass().token
            stage.guest(token) {
                ask(Command.GetStatus)
                stage.socket {
                    send(Frame.Text("""{"hello":"$token","name":"Second"}"""))
                    assertEquals(1013.toShort(), closeReason.await()?.code)
                }
            }
        }
    }
}
