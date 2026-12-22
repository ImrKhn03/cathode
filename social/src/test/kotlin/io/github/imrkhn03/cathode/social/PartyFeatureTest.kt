package io.github.imrkhn03.cathode.social

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.pairing.allows
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PartyFeatureTest {
    private val heat = PickTitle("heat", "Heat", "https://tv.example/heat")
    private val up = PickTitle("up", "Up", "https://tv.example/up")
    private val capital = QuizQuestion("Capital of France?", listOf("Paris", "Rome", "Oslo"), answer = 0)
    private val sum = QuizQuestion("Two plus two?", listOf("Three", "Four"), answer = 1)

    private inner class Party(scope: TestScope, questions: QuestionSource? = null) {
        val player = RecordingPlayer()
        val rounds = mutableListOf<RoundRequest>()
        val feature = PartyFeature(
            player = player,
            suggestions = { _, count -> listOf(heat, up).take(count) },
            questions = questions ?: QuestionSource { request ->
                rounds += request
                listOf(capital, sum)
            },
            scope = scope.backgroundScope,
            nowMs = { scope.testScheduler.currentTime },
            itemsPerGuest = 2,
        )
        val events = mutableListOf<FeatureEvent>()

        init {
            scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) { feature.events.collect { events += it } }
        }

        fun sent(type: String): List<FeatureEvent> = events.filter { it.data.text("type") == type }

        suspend fun queue(caller: Caller, video: String): JsonObject = feature.ask(caller, "queue.add") {
            put("link", "https://videos.example/$video")
            put("title", video)
        }

        suspend fun vote(caller: Caller, title: PickTitle, yes: Boolean): JsonObject = feature.ask(caller, "pick.vote") {
            put("title", title.id)
            put("yes", yes)
        }

        suspend fun askingFirstQuestion(vararg players: Caller) {
            feature.ask(OWNER, "quiz.start") {
                put("rounds", 1)
                put("questions", 2)
                put("seconds", 20)
            }
            players.forEach { feature.ask(it, "quiz.join") }
            feature.ask(OWNER, "quiz.next")
        }
    }

    private val actions = listOf(
        "pick.start", "pick.join", "pick.vote", "pick.leave", "pick.cancel", "pick.state",
        "queue.join", "queue.add", "queue.voteSkip", "queue.withdraw", "queue.list", "queue.remove", "queue.move",
        "quiz.start", "quiz.join", "quiz.buzz", "quiz.answer", "quiz.next", "quiz.end", "quiz.state", "quiz.standings",
    )

    @Test
    fun `a guest can join, vote, queue, buzz and read, and cannot run or police the party`() = runTest {
        val feature = Party(this).feature
        val reachable = actions.filter { DeviceRole.GUEST.allows(checkNotNull(feature.permission(it))) }
        assertEquals(
            setOf(
                "pick.join", "pick.vote", "pick.leave", "pick.state",
                "queue.join", "queue.add", "queue.voteSkip", "queue.withdraw", "queue.list",
                "quiz.join", "quiz.buzz", "quiz.answer", "quiz.state", "quiz.standings",
            ),
            reachable.toSet(),
        )
        assertEquals(setOf(Permission.SOCIAL, Permission.READ), reachable.map { feature.permission(it) }.toSet())
        assertEquals(setOf(Permission.MANAGE), (actions - reachable.toSet()).map { feature.permission(it) }.toSet())
        assertTrue(actions.filter { it.endsWith(".state") || it.endsWith(".list") || it.endsWith(".standings") }.all { feature.permission(it) == Permission.READ })
        assertNull(feature.permission("pick.rig"))
        assertEquals(ErrorCode.NOT_FOUND, feature.refusal(OWNER, "karaoke.start"))
    }

    @Test
    fun `starting a pick deals the starter a deck that no other remote receives`() = runTest {
        val party = Party(this)
        val reply = party.feature.ask(OWNER, "pick.start")
        assertEquals(listOf("heat", "up"), reply.texts("deck", "id"))
        val deck = party.sent("pick.deck").single()
        assertEquals("owner", deck.to)
        assertEquals(listOf("Heat", "Up"), deck.data.texts("deck", "title"))
        assertTrue(party.sent("pick.state").all { it.to == null && it.data.jsonObject["deck"] == null })
    }

    @Test
    fun `someone who joins late gets their own deck and everyone sees them arrive`() = runTest {
        val party = Party(this)
        party.feature.ask(OWNER, "pick.start")
        party.vote(OWNER, heat, yes = false)
        val joined = party.feature.ask(GUS, "pick.join")
        assertEquals(listOf("heat", "up"), joined.texts("deck", "id"))
        assertEquals(listOf("owner", "gus"), party.sent("pick.deck").map { it.to })
        assertEquals(listOf("Olive" to "1", "Gus" to "2"), party.sent("pick.state").last().data.jsonObject.getValue("members").jsonArray.map { it.text("name") to it.text("left") })
    }

    @Test
    fun `the title everyone says yes to starts playing`() = runTest {
        val party = Party(this)
        party.feature.ask(OWNER, "pick.start")
        party.feature.ask(GUS, "pick.join")
        party.vote(OWNER, heat, yes = true)
        party.vote(GUS, heat, yes = false)
        party.vote(GUS, up, yes = true)
        assertTrue(party.player.played.isEmpty())
        val decided = party.vote(OWNER, up, yes = true)
        assertEquals("match", decided.text("outcome"))
        assertEquals("up", decided.getValue("winner").text("id"))
        assertEquals(listOf("https://tv.example/up" to "Up"), party.player.played)
        assertEquals(PickOutcome.Match(up), party.feature.pick.value?.outcome())
    }

    @Test
    fun `when the list runs out the most liked title plays`() = runTest {
        val party = Party(this)
        party.feature.ask(OWNER, "pick.start")
        party.feature.ask(GUS, "pick.join")
        party.vote(OWNER, heat, yes = false)
        party.vote(OWNER, up, yes = true)
        party.vote(GUS, heat, yes = false)
        val decided = party.vote(GUS, up, yes = false)
        assertEquals("most_liked", decided.text("outcome"))
        assertEquals(listOf("https://tv.example/up" to "Up"), party.player.played)
    }

    @Test
    fun `only one pick runs at a time, and a finished or cancelled one makes room`() = runTest {
        val party = Party(this)
        party.feature.ask(OWNER, "pick.start")
        assertEquals(ErrorCode.UNAVAILABLE, party.feature.refusal(OWNER, "pick.start"))
        assertEquals("cancelled", party.feature.ask(OWNER, "pick.cancel").text("outcome"))
        assertTrue(party.player.played.isEmpty())
        assertEquals(ErrorCode.NOT_FOUND, party.feature.refusal(GUS, "pick.join"))
        party.feature.ask(OWNER, "pick.start")
        party.vote(OWNER, heat, yes = true)
        assertEquals(listOf("heat", "up"), party.feature.ask(OWNER, "pick.start").texts("deck", "id"))
    }

    @Test
    fun `a remote that drops off stops holding up the pick`() = runTest {
        val party = Party(this)
        party.feature.ask(OWNER, "pick.start")
        party.feature.ask(GUS, "pick.join")
        party.vote(OWNER, heat, yes = true)
        party.vote(GUS, heat, yes = false)
        party.feature.remoteLeft("gus")
        assertEquals(listOf("https://tv.example/heat" to "Heat"), party.player.played)
        assertEquals("match", party.sent("pick.state").last().data.text("outcome"))
    }

    @Test
    fun `a vote is refused from someone who has not joined, for a title not in the list, or without a yes or no`() = runTest {
        val party = Party(this)
        party.feature.ask(OWNER, "pick.start")
        assertEquals(ErrorCode.BAD_REQUEST, party.feature.refusal(GUS, "pick.vote") { put("title", "heat"); put("yes", true) })
        assertEquals(ErrorCode.BAD_REQUEST, party.feature.refusal(OWNER, "pick.vote") { put("title", "jaws"); put("yes", true) })
        assertEquals(ErrorCode.BAD_REQUEST, party.feature.refusal(OWNER, "pick.vote") { put("title", "heat"); put("yes", "true") })
        assertNull(party.feature.pick.value?.outcome())
    }

    @Test
    fun `a guest's video plays straight away when nothing else is queued and everyone sees the queue`() = runTest {
        val party = Party(this)
        val reply = party.queue(GUS, "one")
        assertEquals("one", reply.getValue("item").text("title"))
        assertEquals(listOf("https://videos.example/one" to "one"), party.player.played)
        val shared = party.sent("queue.state").single()
        assertNull(shared.to)
        assertEquals("Gus", shared.data.jsonObject.getValue("current").text("byName"))
    }

    @Test
    fun `a guest is held to the limit and the owner is not`() = runTest {
        val party = Party(this)
        party.queue(OWNER, "playing")
        party.queue(GUS, "g1")
        party.queue(GUS, "g2")
        assertEquals(ErrorCode.UNAVAILABLE, party.feature.refusal(GUS, "queue.add") { put("link", "https://videos.example/g3"); put("title", "g3") })
        listOf("o1", "o2", "o3").forEach { party.queue(OWNER, it) }
        assertEquals(listOf("g1", "g2", "o1", "o2", "o3"), party.feature.ask(GIA, "queue.list").texts("upcoming", "title"))
    }

    @Test
    fun `links that are not web links, repeats and untitled videos are refused`() = runTest {
        val party = Party(this)
        party.queue(GUS, "one")
        for (link in listOf("file:///sdcard/a.mp4", "javascript:alert(1)", "not a link", "https://videos.example/one/")) {
            assertEquals(link, ErrorCode.BAD_REQUEST, party.feature.refusal(GIA, "queue.add") { put("link", link); put("title", "x") })
        }
        assertEquals(ErrorCode.BAD_REQUEST, party.feature.refusal(GIA, "queue.add") { put("link", "https://videos.example/two"); put("title", " ") })
        assertEquals(ErrorCode.BAD_REQUEST, party.feature.refusal(GIA, "queue.add") { put("link", "https://videos.example/two") })
        assertEquals(1, party.player.played.size)
    }

    @Test
    fun `the skip vote that tips past half plays the next video`() = runTest {
        val party = Party(this)
        party.queue(GUS, "one")
        party.queue(GIA, "two")
        party.feature.ask(OWNER, "queue.join")
        val first = party.feature.ask(GIA, "queue.voteSkip")
        assertEquals(1 to 2, first.getValue("skipVotes").jsonPrimitive.int to first.getValue("skipVotesNeeded").jsonPrimitive.int)
        assertEquals("one", first.getValue("current").text("title"))
        val second = party.feature.ask(OWNER, "queue.voteSkip")
        assertEquals("two", second.getValue("current").text("title"))
        assertEquals(listOf("one", "two"), party.player.played.map { it.second })
    }

    @Test
    fun `skipping the last video stops the player, and there is nothing to skip after that`() = runTest {
        val party = Party(this)
        party.queue(GUS, "one")
        party.feature.ask(GUS, "queue.voteSkip")
        assertEquals(1, party.player.stops)
        assertEquals(ErrorCode.UNAVAILABLE, party.feature.refusal(GUS, "queue.voteSkip"))
    }

    @Test
    fun `when a video ends by itself the next one plays`() = runTest {
        val party = Party(this)
        party.queue(GUS, "one")
        party.queue(GIA, "two")
        party.feature.queueItemEnded()
        assertEquals(listOf("one", "two"), party.player.played.map { it.second })
        assertEquals(0, party.player.stops)
    }

    @Test
    fun `a guest can withdraw their own video but not someone else's, and the owner can remove and reorder any`() = runTest {
        val party = Party(this)
        party.queue(OWNER, "playing")
        val gus = party.queue(GUS, "g1").getValue("item").jsonObject.getValue("id").jsonPrimitive.int
        val gia = party.queue(GIA, "a1").getValue("item").jsonObject.getValue("id").jsonPrimitive.int
        val later = party.queue(GUS, "g2").getValue("item").jsonObject.getValue("id").jsonPrimitive.int
        assertEquals(ErrorCode.FORBIDDEN, party.feature.refusal(GUS, "queue.withdraw") { put("id", gia) })
        assertEquals(listOf("a1", "g2"), party.feature.ask(GUS, "queue.withdraw") { put("id", gus) }.texts("upcoming", "title"))
        assertEquals(
            listOf("g2", "a1"),
            party.feature.ask(OWNER, "queue.move") {
                put("id", later)
                put("to", 0)
            }.texts("upcoming", "title"),
        )
        assertEquals(listOf("g2"), party.feature.ask(OWNER, "queue.remove") { put("id", gia) }.texts("upcoming", "title"))
        assertEquals(ErrorCode.NOT_FOUND, party.feature.refusal(OWNER, "queue.remove") { put("id", gia) })
    }

    @Test
    fun `the buzz the TV receives first wins, and only that player is told so`() = runTest {
        val party = Party(this)
        party.askingFirstQuestion(GUS, GIA)
        assertEquals("first", party.feature.ask(GIA, "quiz.buzz").text("result"))
        val late = party.feature.ask(GUS, "quiz.buzz")
        assertEquals("too_late", late.text("result"))
        assertEquals("Gia", late.getValue("answering").text("name"))
        assertEquals(listOf("gia"), party.sent("quiz.buzz").map { it.to })
        assertTrue(party.sent("quiz.state").all { it.to == null })
    }

    @Test
    fun `a wrong answer tells only that player they are locked out and lets the others buzz`() = runTest {
        val party = Party(this)
        party.askingFirstQuestion(GUS, GIA)
        party.feature.ask(GIA, "quiz.buzz")
        val wrong = party.feature.ask(GIA, "quiz.answer") { put("choice", 1) }
        assertEquals("wrong", wrong.text("result"))
        assertEquals("open", wrong.text("phase"))
        assertEquals(listOf("gia"), party.sent("quiz.locked").map { it.to })
        assertEquals("locked_out", party.feature.ask(GIA, "quiz.buzz").text("result"))
        assertEquals("first", party.feature.ask(GUS, "quiz.buzz").text("result"))
        val right = party.feature.ask(GUS, "quiz.answer") { put("choice", 0) }
        assertEquals("correct", right.text("result"))
        assertEquals("Gus", right.getValue("answeredBy").text("name"))
        assertEquals(listOf("Gus" to "10", "Gia" to "0"), right.getValue("standings").jsonArray.map { it.text("name") to it.text("score") })
    }

    @Test
    fun `the answer is kept back until the question is over`() = runTest {
        val party = Party(this)
        party.askingFirstQuestion(GUS)
        val live = party.feature.ask(GUS, "quiz.state")
        assertEquals("Capital of France?", live.text("question"))
        assertEquals(3, live.getValue("choices").jsonArray.size)
        assertTrue(party.events.none { "answer" in it.data.jsonObject })
        party.feature.ask(GUS, "quiz.buzz")
        assertEquals(0, party.feature.ask(GUS, "quiz.answer") { put("choice", 0) }.getValue("answer").jsonPrimitive.int)
    }

    @Test
    fun `a question closes itself when its time is up, on the TV's clock`() = runTest {
        val party = Party(this)
        party.askingFirstQuestion(GUS)
        advanceTimeBy(5_000)
        assertEquals(15_000, party.feature.ask(GUS, "quiz.state").getValue("remainingMs").jsonPrimitive.long)
        advanceTimeBy(14_999)
        runCurrent()
        assertEquals("open", party.sent("quiz.state").last().data.text("phase"))
        advanceTimeBy(1)
        runCurrent()
        val closed = party.sent("quiz.state").last().data
        assertEquals("revealed", closed.text("phase"))
        assertNull(closed.jsonObject["answeredBy"])
        assertEquals("closed", party.feature.ask(GUS, "quiz.buzz").text("result"))
    }

    @Test
    fun `time running out on the player answering closes the question and their late answer scores nothing`() = runTest {
        val party = Party(this)
        party.askingFirstQuestion(GUS)
        party.feature.ask(GUS, "quiz.buzz")
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals("revealed", party.sent("quiz.state").last().data.text("phase"))
        val late = party.feature.ask(GUS, "quiz.answer") { put("choice", 0) }
        assertEquals("not_your_turn", late.text("result"))
        assertEquals(listOf("0"), late.texts("standings", "score"))
    }

    @Test
    fun `the clock of an earlier question cannot close a later one`() = runTest {
        val party = Party(this)
        party.askingFirstQuestion(GUS)
        advanceTimeBy(15_000)
        party.feature.ask(OWNER, "quiz.next")
        party.feature.ask(OWNER, "quiz.next")
        advanceTimeBy(10_000)
        runCurrent()
        val second = party.feature.ask(GUS, "quiz.state")
        assertEquals("open", second.text("phase"))
        assertEquals("Two plus two?", second.text("question"))
        assertEquals(10_000, second.getValue("remainingMs").jsonPrimitive.long)
    }

    @Test
    fun `a quiz runs through its rounds to final standings with ties ranked together`() = runTest {
        val party = Party(this)
        party.feature.ask(OWNER, "quiz.start") {
            put("topic", "Europe")
            put("rounds", 2)
            put("questions", 1)
        }
        listOf(GUS, GIA, OWNER).forEach { party.feature.ask(it, "quiz.join") }
        for (winner in listOf(GUS, GIA)) {
            party.feature.ask(OWNER, "quiz.next")
            party.feature.ask(winner, "quiz.buzz")
            party.feature.ask(winner, "quiz.answer") { put("choice", 0) }
        }
        assertEquals(listOf(RoundRequest("Europe", 1, 1), RoundRequest("Europe", 2, 1)), party.rounds)
        val finished = party.feature.ask(OWNER, "quiz.next")
        assertEquals("finished", finished.text("phase"))
        val standings = party.feature.ask(GIA, "quiz.standings")
        assertTrue(standings.getValue("final").jsonPrimitive.boolean)
        assertEquals(
            listOf("1" to "Gus", "1" to "Gia", "3" to "Olive"),
            standings.getValue("standings").jsonArray.map { it.text("rank") to it.text("name") },
        )
        assertEquals(ErrorCode.NOT_FOUND, party.feature.refusal(GUS, "quiz.buzz"))
    }

    @Test
    fun `questions the source got wrong are dropped, and a round with none left fails the start`() = runTest {
        val mixed = Party(this, QuestionSource { listOf(capital.copy(answer = 9), sum, capital.copy(choices = listOf("Paris"))) })
        mixed.feature.ask(OWNER, "quiz.start")
        assertEquals("Two plus two?", mixed.feature.ask(OWNER, "quiz.next").text("question"))
        assertEquals(1, mixed.feature.ask(OWNER, "quiz.state").getValue("of").jsonPrimitive.int)

        val broken = Party(this, QuestionSource { listOf(capital.copy(answer = 9)) })
        assertEquals(ErrorCode.UNAVAILABLE, broken.feature.refusal(OWNER, "quiz.start"))
        assertNull(broken.feature.quiz.value)
    }

    @Test
    fun `one quiz runs at a time, the host can end it, and buzzing needs a seat`() = runTest {
        val party = Party(this)
        party.askingFirstQuestion(GUS)
        assertEquals(ErrorCode.UNAVAILABLE, party.feature.refusal(OWNER, "quiz.start"))
        assertEquals(ErrorCode.BAD_REQUEST, party.feature.refusal(GIA, "quiz.buzz"))
        assertEquals(ErrorCode.BAD_REQUEST, party.feature.refusal(GUS, "quiz.answer") { put("choice", 6) })
        assertEquals("finished", party.feature.ask(OWNER, "quiz.end").text("phase"))
        assertEquals("lobby", party.feature.ask(OWNER, "quiz.start").text("phase"))
    }

    @Test
    fun `a player who drops off while answering hands the question back to the others`() = runTest {
        val party = Party(this)
        party.askingFirstQuestion(GUS, GIA)
        party.feature.ask(GUS, "quiz.buzz")
        party.feature.remoteLeft("gus")
        assertEquals("open", party.sent("quiz.state").last().data.text("phase"))
        assertEquals("first", party.feature.ask(GIA, "quiz.buzz").text("result"))
        assertFalse(party.feature.quiz.value!!.present.contains("gus"))
    }
}
