package io.github.imrkhn03.cathode.remote.client

import io.github.imrkhn03.cathode.automation.Toast
import io.github.imrkhn03.cathode.automation.ToastAction
import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.social.PartyFeature
import io.github.imrkhn03.cathode.stick.core.GamepadState
import io.github.imrkhn03.cathode.stick.core.PadButton
import io.github.imrkhn03.cathode.social.PartyPlayer
import io.github.imrkhn03.cathode.social.PickTitle
import io.github.imrkhn03.cathode.social.QuizQuestion
import io.github.imrkhn03.cathode.voice.ReplyCard
import io.github.imrkhn03.cathode.voice.VoiceProgress
import io.github.imrkhn03.cathode.voice.VoiceReply
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** The remote reads what the TV's own code writes: each test encodes with the TV's types and reads it back. */
class FeaturesTest {
    private val json = Json { encodeDefaults = true }
    private val owner = Caller("owner-phone", "Imran's phone", DeviceRole.OWNER)
    private val guest = Caller("guest-phone", "Sam's phone", DeviceRole.GUEST)

    private fun parse(text: String): JsonElement = Json.parseToJsonElement(text)

    private fun args(vararg pairs: Pair<String, Any>) = buildJsonObject {
        for ((key, value) in pairs) {
            when (value) {
                is String -> put(key, value)
                is Number -> put(key, value)
                is Boolean -> put(key, value)
                else -> error("unsupported")
            }
        }
    }

    private class Player : PartyPlayer {
        val played = mutableListOf<String>()

        override suspend fun play(uri: String, title: String) {
            played += title
        }

        override suspend fun stop() = Unit
    }

    private fun party(scope: TestScope, player: Player = Player()) = PartyFeature(
        player = player,
        suggestions = { _, count -> listOf(PickTitle("heat", "Heat", "https://tv.example/heat"), PickTitle("up", "Up", "https://tv.example/up")).take(count) },
        questions = { listOf(QuizQuestion("Capital of France?", listOf("Paris", "Rome", "Oslo"), answer = 0)) },
        scope = scope.backgroundScope,
        nowMs = { scope.testScheduler.currentTime },
    )

    @Test
    fun `an answer card from the assistant is read with its error mark`() {
        val reply = json.encodeToJsonElement(VoiceReply.serializer(), VoiceReply(ReplyCard("Paused", "The film is on hold"), speech = "Paused"))
        assertEquals(VoiceAnswer("Paused", "The film is on hold", error = false), voiceAnswer(reply))

        val failed = json.encodeToJsonElement(VoiceReply.serializer(), VoiceReply(ReplyCard("No assistant set up", error = true)))
        assertEquals(true, voiceAnswer(failed)?.error)

        assertNull("an interrupted request has no card", voiceAnswer(parse("""{"interrupted": true}""")))
    }

    @Test
    fun `each step of a spoken request is told apart`() {
        fun step(progress: VoiceProgress) = voiceStep(json.encodeToJsonElement(VoiceProgress.serializer(), progress))
        assertEquals(VoiceStep.Heard("play heat", final = true), step(VoiceProgress.Heard("play heat", final = true)))
        assertEquals(VoiceStep.Thinking, step(VoiceProgress.Thinking))
        assertEquals(VoiceStep.Working("search_titles"), step(VoiceProgress.CallingTool("search_titles")))
        assertEquals(VoiceStep.Done(VoiceAnswer("Playing Heat", "", false)), step(VoiceProgress.Done(VoiceReply(ReplyCard("Playing Heat")))))
        assertEquals(VoiceStep.Cancelled, step(VoiceProgress.Cancelled))
        assertNull(voiceStep(parse("""{"type": "something_new"}""")))
    }

    @Test
    fun `a group pick deals a deck, waits on the others and names the winner`() = runTest {
        val party = party(this)
        val started = partyUpdate(party.call(owner, "pick.start", JsonObject(emptyMap()))) as PartyUpdate.Pick
        assertTrue(started.state.open)
        assertEquals(listOf("Heat", "Up"), started.state.deck?.map { it.title })

        party.call(guest, "pick.join", JsonObject(emptyMap()))
        val waiting = partyUpdate(party.call(owner, "pick.vote", args("title" to "heat", "yes" to true))) as PartyUpdate.Pick
        assertEquals(listOf("Up"), waiting.state.deck?.map { it.title })
        assertTrue("the guest has not voted yet", "Sam's phone" in waiting.state.waitingOn)

        val matched = partyUpdate(party.call(guest, "pick.vote", args("title" to "heat", "yes" to true))) as PartyUpdate.Pick
        assertFalse(matched.state.open)
        assertEquals("match", matched.state.outcome)
        assertEquals("Heat", matched.state.winner?.title)
    }

    @Test
    fun `the party queue shows what is on and what is next`() = runTest {
        val player = Player()
        val party = party(this, player)
        party.call(owner, "queue.join", JsonObject(emptyMap()))
        party.call(owner, "queue.add", args("link" to "https://youtu.be/one", "title" to "First"))
        val state = (partyUpdate(party.call(guest, "queue.add", args("link" to "https://youtu.be/two", "title" to "Second"))) as PartyUpdate.Queue).state
        assertEquals("First", state.current?.title)
        assertEquals(listOf("Second"), state.upcoming.map { it.title })
        assertEquals("Sam's phone", state.upcoming.single().byName)
        assertEquals(listOf("First"), player.played)
    }

    @Test
    fun `a quiz question arrives with its choices and the standings`() = runTest {
        val party = party(this)
        party.call(owner, "quiz.start", args("topic" to "capitals", "rounds" to 1, "questions" to 1))
        party.call(owner, "quiz.join", JsonObject(emptyMap()))
        party.call(guest, "quiz.join", JsonObject(emptyMap()))
        val open = (partyUpdate(party.call(owner, "quiz.next", JsonObject(emptyMap()))) as PartyUpdate.Quiz).state
        assertEquals("open", open.phase)
        assertEquals("Capital of France?", open.question)
        assertEquals(listOf("Paris", "Rome", "Oslo"), open.choices)
        assertNull("the answer is not sent while the question is open", open.answer)

        party.call(guest, "quiz.buzz", JsonObject(emptyMap()))
        val revealed = (partyUpdate(party.call(guest, "quiz.answer", args("choice" to 0))) as PartyUpdate.Quiz).state
        assertEquals("revealed", revealed.phase)
        assertEquals(0, revealed.answer)
        assertEquals("Sam's phone", revealed.standings.first().name)
        assertTrue(revealed.standings.first().score > 0)
    }

    @Test
    fun `a toast on the TV is read with its button, and its going away is noticed`() {
        val toast = Toast(id = "match:1", title = "Kick-off in 5 minutes", body = "Arsenal v Spurs", action = ToastAction("Watch", Command.Key(RemoteKey.OK)))
        val shown = buildJsonObject {
            put("type", "toast")
            put("toast", json.encodeToJsonElement(Toast.serializer(), toast))
        }
        assertEquals(ToastUpdate.Showing(TvToast("match:1", "Kick-off in 5 minutes", "Arsenal v Spurs", "Watch")), toastUpdate(shown))
        assertEquals(ToastUpdate.Cleared, toastUpdate(parse("""{"type": "toast", "toast": null}""")))
        assertNull(toastUpdate(parse("""{"type": "matches", "matches": []}""")))
    }

    @Test
    fun `sound packets keep their order number and the decoder setup that comes first`() {
        val packet = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))
        val setup = Base64.getEncoder().encodeToString("OpusHead".encodeToByteArray())
        val first = listenEvent(parse("""{"t": "audio", "seq": 0, "data": "$packet", "level": -20.5, "setup": "$setup"}""")) as ListenEvent.Sound
        assertEquals(0, first.seq)
        assertEquals(listOf<Byte>(1, 2, 3), first.packet.toList())
        assertEquals("OpusHead", first.setup?.decodeToString())
        assertNull((listenEvent(parse("""{"t": "audio", "seq": 1, "data": "$packet"}""")) as ListenEvent.Sound).setup)
        assertEquals(ListenEvent.PrivateStopped, listenEvent(parse("""{"t": "stopped"}""")))
        assertEquals(ListenEvent.KaraokeStopped, listenEvent(parse("""{"t": "karaoke.stopped"}""")))
        assertNull("a packet that is not base64 is dropped", listenEvent(parse("""{"t": "audio", "seq": 2, "data": "***"}""")))

        assertEquals(48_000, soundFormat(parse("""{"codec": "opus", "rate": 48000, "channels": 2}"""))?.rate)
        assertNull(soundFormat(parse("""{"codec": "aac", "rate": 48000, "channels": 2}""")))
    }

    @Test
    fun `a put io folder lists folders and what can be played`() {
        val listing = putIoListing(
            parse(
                """{"type": "putio.files", "folder": {"id": 7, "name": "Films", "title": "Films", "kind": "folder", "parent": 0, "size": 0},
                   "files": [{"id": 8, "name": "heat.1995.mkv", "title": "Heat", "kind": "video", "parent": 7, "size": 4096},
                             {"id": 9, "name": "Extras", "title": "Extras", "kind": "folder", "parent": 7, "size": 0},
                             {"id": 10, "name": "notes.txt", "title": "notes.txt", "kind": "other", "parent": 7, "size": 12}],
                   "more": false}""",
            ),
        )!!
        assertEquals("Films", listing.folder?.title)
        assertEquals(0L, listing.parent)
        assertEquals(listOf(true, false, false), listing.entries.map { it.playable })
        assertEquals(listOf(false, true, false), listing.entries.map { it.folder })
        assertEquals(PutIoAccount("waiting", null, "ABCD12"), putIoAccount(parse("""{"type": "putio", "canLinkByCode": true, "state": "waiting", "code": "ABCD12", "linkAt": "https://put.io/link"}""")))
    }

    @Test
    fun `the channel lineup and what is on are read`() {
        val lineup = liveLineup(
            parse(
                """{"type": "live.state", "channels": 2, "current": {"number": 2, "name": "News", "source": "iptv", "favourite": true},
                   "list": [{"number": 1, "name": "Films", "source": "iptv", "group": "Cinema", "favourite": false},
                            {"number": 2, "name": "News", "source": "iptv", "favourite": true}]}""",
            ),
        )!!
        assertEquals(TvChannel(2, "News", null, favourite = true), lineup.current)
        assertEquals(listOf("Films", "News"), lineup.channels.map { it.name })
        assertEquals("Cinema", lineup.channels.first().group)
    }

    @Test
    fun `what is known about the film on screen is laid out for the second screen`() {
        val about = aboutPlaying(
            parse(
                """{"watching": {"title": "Severance", "season": 2, "episode": 3, "episodeTitle": "Who Is Alive?", "positionMs": 61000},
                   "credits": {"cast": [{"name": "Adam Scott", "role": "Mark"}], "crew": []},
                   "trivia": ["Shot in New Jersey"],
                   "lyrics": {"lines": [{"timeMs": 0, "text": "First line"}, {"timeMs": 60000, "text": "Second line"}], "current": 1},
                   "scorecard": {"status": "Half time", "lines": [{"side": "Arsenal", "score": "1"}, {"side": "Spurs", "score": "0", "detail": "45'"}]}}""",
            ),
        )!!
        assertEquals("Season 2, episode 3 · Who Is Alive?", about.episode)
        assertEquals(listOf(ScreenCredit("Adam Scott", "Mark")), about.cast)
        assertEquals(listOf("First line", "Second line"), about.lyrics)
        assertEquals(1, about.lyricNow)
        assertEquals(listOf("Half time", "Arsenal  1", "Spurs  0  45'"), about.score)
    }

    @Test
    fun `camera and wake word states are read, and a quieter level fills less of the meter`() {
        val camera = cameraState(parse("""{"sensors": true, "settings": {"gestures": true, "presence": false}, "running": true, "people": 2, "framesPerSecond": 6.5, "models": "READY", "problem": null}"""))!!
        assertTrue(camera.gestures)
        assertFalse(camera.awayPause)
        assertEquals(2, camera.people)
        assertEquals(WakeWord(enabled = true, micOpen = true, problem = null), wakeWord(parse("""{"enabled": true, "available": true, "listening": false, "micOpen": true, "problem": null}""")))
        assertEquals(0.5f, levelShare(JsonObject(mapOf("level" to JsonPrimitive(-30f)))), 0.001f)
        assertEquals(0f, levelShare(JsonObject(mapOf("level" to JsonPrimitive(-90f)))), 0f)
        assertEquals(1f, levelShare(JsonObject(mapOf("level" to JsonPrimitive(0f)))), 0f)
    }

    @Test
    fun `the empty-room pause is what the TV says it is, with how long it waits`() {
        val watching = """"settings": {"presence": true, "rules": {"pauseWhenAway": false, "pauseAfterEmptyMinutes": 7}}"""
        val camera = cameraState(parse("""{"sensors": true, "awayPause": false, $watching}"""))!!
        assertFalse("the room is watched for waking only", camera.awayPause)
        assertEquals(7, camera.pauseAfterEmptyMinutes)
        assertTrue(cameraState(parse("""{"sensors": true, "awayPause": true, "settings": {"presence": true}}"""))!!.awayPause)
    }

    @Test
    fun `a TV that does not say falls back to whether it watches the room, and waits four minutes`() {
        val camera = cameraState(parse("""{"sensors": true, "settings": {"presence": true}}"""))!!
        assertTrue(camera.awayPause)
        assertEquals(4, camera.pauseAfterEmptyMinutes)
    }

    @Test
    fun `the TV reads the gamepad the remote sends`() {
        val state = PadState(buttons = setOf("A", "UP", "R1"), leftX = 0.5f, leftY = -1f, rightTrigger = 0.75f)
        val read = Json.decodeFromJsonElement(GamepadState.serializer(), state.toJson())
        assertEquals(setOf(PadButton.A, PadButton.UP, PadButton.R1), read.buttons)
        assertEquals(0.5f, read.leftX, 0f)
        assertEquals(-1f, read.leftY, 0f)
        assertEquals(0.75f, read.rightTrigger, 0f)
    }

    @Test
    fun `a thumb stick rests in its dead zone, grows evenly and stops at the rim`() {
        assertEquals(0f to 0f, stickPosition(5f, 5f, radius = 100f))
        val half = stickPosition(56f, 0f, radius = 100f)
        assertEquals(0.5f, half.first, 0.001f)
        assertEquals(0f, half.second, 0f)
        val rim = stickPosition(0f, -400f, radius = 100f)
        assertEquals(-1f, rim.second, 0.001f)
        val diagonal = stickPosition(300f, 300f, radius = 100f)
        assertEquals(1f, kotlin.math.hypot(diagonal.first, diagonal.second), 0.001f)
    }

    @Test
    fun `routines come with when they next run, and the sleep timer with what is left`() {
        val entries = routineEntries(
            parse("""{"routines": [{"name": "Movie night", "actions": [], "enabled": true}, {"name": "Bedtime", "actions": [], "enabled": false}], "nextRuns": {"Bedtime": 1700000000000}}"""),
        )
        assertEquals(listOf(RoutineEntry("Movie night", true, null), RoutineEntry("Bedtime", false, 1_700_000_000_000)), entries)
        assertEquals(90_000L, sleepRemainingMs(parse("""{"running": true, "endsAtMs": 5, "remainingMs": 90000}""")))
        assertNull(sleepRemainingMs(parse("""{"running": false, "endsAtMs": null, "remainingMs": null}""")))
    }

    @Test
    fun `the phone's assistant has a name only while the TV can show it`() {
        assertEquals("Gemini", phoneAssistantName(parse("""{"name": "Gemini"}""")))
        assertNull(phoneAssistantName(parse("""{"name": null}""")))
    }
}
