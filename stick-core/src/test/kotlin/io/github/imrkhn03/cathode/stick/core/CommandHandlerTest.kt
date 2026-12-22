package io.github.imrkhn03.cathode.stick.core

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.protocol.PowerAction
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.protocol.Reply
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandHandlerTest {
    private val device = FakeDevice()
    private val handler = CommandHandler(device, listOf(EchoFeature()))

    private fun ask(role: DeviceRole, command: Command): Reply = runBlocking { handler.handle(Caller("remote-1", "Pixel", role), command) }

    private fun errorCode(reply: Reply): ErrorCode = (reply as Reply.Error).code

    @Test
    fun `a key press reaches the device`() {
        assertEquals(Reply.Ok, ask(DeviceRole.OWNER, Command.Key(RemoteKey.DPAD_DOWN)))
        assertEquals(listOf(RemoteKey.DPAD_DOWN), device.keys.toList())
    }

    @Test
    fun `a key pressed while the TV sleeps wakes it and is not passed to what is behind the dark screen`() {
        device.screenOn = false
        assertEquals(Reply.Ok, ask(DeviceRole.GUEST, Command.Key(RemoteKey.OK)))
        assertEquals(listOf(PowerAction.WAKE), device.powers.toList())
        assertTrue(device.keys.isEmpty())
    }

    @Test
    fun `launching an app while the TV sleeps wakes it first`() {
        device.screenOn = false
        assertEquals(Reply.Ok, ask(DeviceRole.OWNER, Command.Launch("com.spotify.music")))
        assertEquals(listOf(PowerAction.WAKE), device.powers.toList())
        assertEquals(listOf("com.spotify.music"), device.launched.toList())
    }

    @Test
    fun `a guest is refused text, launch and power, and nothing reaches the device`() {
        assertEquals(ErrorCode.FORBIDDEN, errorCode(ask(DeviceRole.GUEST, Command.Text("hello"))))
        assertEquals(ErrorCode.FORBIDDEN, errorCode(ask(DeviceRole.GUEST, Command.Launch("com.spotify.music"))))
        assertEquals(ErrorCode.FORBIDDEN, errorCode(ask(DeviceRole.GUEST, Command.Power(PowerAction.STANDBY))))
        assertTrue(device.typed.isEmpty() && device.launched.isEmpty())
    }

    @Test
    fun `a guest can still navigate and pause`() {
        assertEquals(Reply.Ok, ask(DeviceRole.GUEST, Command.Key(RemoteKey.OK)))
        assertEquals(Reply.Ok, ask(DeviceRole.GUEST, Command.Key(RemoteKey.PLAY_PAUSE)))
    }

    @Test
    fun `launching an app that is not installed says not found`() {
        assertEquals(ErrorCode.NOT_FOUND, errorCode(ask(DeviceRole.OWNER, Command.Launch("com.example.missing"))))
    }

    @Test
    fun `a device that cannot act says unavailable`() {
        device.working = false
        assertEquals(ErrorCode.UNAVAILABLE, errorCode(ask(DeviceRole.OWNER, Command.Key(RemoteKey.BACK))))
    }

    @Test
    fun `oversized text is refused before it reaches the device`() {
        assertEquals(ErrorCode.BAD_REQUEST, errorCode(ask(DeviceRole.OWNER, Command.Text("x".repeat(5000)))))
        assertTrue(device.typed.isEmpty())
    }

    @Test
    fun `apps, icons and status are returned`() {
        assertEquals(device.installed, (ask(DeviceRole.HOUSEHOLD, Command.ListApps) as Reply.Apps).apps)
        assertEquals("iVBORw0KGgo=", (ask(DeviceRole.OWNER, Command.AppIcon("com.spotify.music")) as Reply.Icon).pngBase64)
        assertEquals(ErrorCode.NOT_FOUND, errorCode(ask(DeviceRole.OWNER, Command.AppIcon("com.example.missing"))))
        assertEquals("GUEST", (ask(DeviceRole.GUEST, Command.GetStatus) as Reply.Status).status.role)
    }

    @Test
    fun `cursor moves are clamped to one screen width`() {
        assertEquals(Reply.Ok, ask(DeviceRole.GUEST, Command.Pointer(dx = 5f, dy = -0.25f)))
        assertEquals(listOf(1f to -0.25f), device.pointerMoves.toList())
    }

    @Test
    fun `a touch outside the picture is refused and never reaches the device`() {
        assertEquals(ErrorCode.BAD_REQUEST, errorCode(ask(DeviceRole.OWNER, Command.TapAt(1.2f, 0.5f))))
        assertEquals(ErrorCode.BAD_REQUEST, errorCode(ask(DeviceRole.OWNER, Command.TapAt(Float.NaN, 0.5f))))
        assertEquals(ErrorCode.BAD_REQUEST, errorCode(ask(DeviceRole.OWNER, Command.SwipeAt(0.1f, 0.1f, 0.5f, -0.1f))))
        assertTrue(device.taps.isEmpty())
    }

    @Test
    fun `a guest cannot see the screen or send links, but can scrub`() {
        device.nowPlaying.value = NowPlaying(app = "com.spotify.music", title = "Song", playing = true, canSeek = true)
        assertEquals(ErrorCode.FORBIDDEN, errorCode(ask(DeviceRole.GUEST, Command.Preview())))
        assertEquals(ErrorCode.FORBIDDEN, errorCode(ask(DeviceRole.GUEST, Command.Open("https://example.com"))))
        assertEquals(Reply.Ok, ask(DeviceRole.GUEST, Command.Seek(42_000)))
        assertEquals(42_000L, device.seekedTo)
    }

    @Test
    fun `links into the phone's own files are refused`() {
        assertEquals(ErrorCode.BAD_REQUEST, errorCode(ask(DeviceRole.OWNER, Command.Open("file:///sdcard/secret.txt"))))
        assertEquals(ErrorCode.BAD_REQUEST, errorCode(ask(DeviceRole.OWNER, Command.Open("intent://scan/#Intent;end"))))
        assertEquals(Reply.Ok, ask(DeviceRole.OWNER, Command.Open("https://www.youtube.com/watch?v=abc")))
        assertEquals(listOf("https://www.youtube.com/watch?v=abc"), device.opened.toList())
    }

    @Test
    fun `seeking with nothing playing is unavailable`() {
        assertEquals(ErrorCode.UNAVAILABLE, errorCode(ask(DeviceRole.OWNER, Command.Seek(1_000))))
        assertEquals(ErrorCode.BAD_REQUEST, errorCode(ask(DeviceRole.OWNER, Command.Seek(-1))))
        assertEquals(ErrorCode.BAD_REQUEST, errorCode(ask(DeviceRole.OWNER, Command.Speed(9f))))
    }

    @Test
    fun `a feature call answers with the feature's data and knows who called`() {
        val reply = ask(DeviceRole.GUEST, Command.Call("echo", "say", buildJsonObject { put("text", "hi") }))
        assertEquals(buildJsonObject { put("from", "Pixel"); put("said", "hi") }, (reply as Reply.Data).data)
    }

    @Test
    fun `each feature action carries its own permission`() {
        assertEquals(ErrorCode.FORBIDDEN, errorCode(ask(DeviceRole.GUEST, Command.Call("echo", "admin"))))
        assertTrue(ask(DeviceRole.HOUSEHOLD, Command.Call("echo", "admin")) is Reply.Data)
    }

    @Test
    fun `unknown features and actions are not found, and a feature's refusal comes back as its error`() {
        assertEquals(ErrorCode.NOT_FOUND, errorCode(ask(DeviceRole.OWNER, Command.Call("nope", "say"))))
        assertEquals(ErrorCode.NOT_FOUND, errorCode(ask(DeviceRole.OWNER, Command.Call("echo", "nope"))))
        val refused = ask(DeviceRole.OWNER, Command.Call("echo", "fail")) as Reply.Error
        assertEquals(ErrorCode.UNAVAILABLE to "Not now", refused.code to refused.message)
    }
}
