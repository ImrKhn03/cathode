package io.github.imrkhn03.cathode.voice

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class PipelineTest {
    private val tv = FakeTv()
    private var now = Instant.parse("2026-12-20T21:14:00Z").toEpochMilli()

    private fun pipeline(llm: LlmProvider?, maxSteps: Int = 6) =
        VoicePipeline(tv, { llm }, { now }, ZoneOffset.UTC, maxSteps = maxSteps)

    private fun TestScope.progressOf(pipeline: VoicePipeline): List<VoiceProgress> {
        val seen = mutableListOf<VoiceProgress>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { pipeline.progress.toList(seen) }
        return seen
    }

    @Test
    fun `a simple command is done on the device without the assistant`() = runTest {
        val llm = ScriptedLlm()
        val pipeline = pipeline(llm)
        val progress = progressOf(pipeline)

        val reply = pipeline.say("pause")

        assertEquals(listOf("mediaControl" to MediaAction.Pause), tv.calls)
        assertTrue(llm.requests.isEmpty())
        assertEquals(VoiceReply(ReplyCard("Paused"), speech = ""), reply)
        assertEquals(listOf(VoiceProgress.Heard("pause", final = true), VoiceProgress.Done(reply!!)), progress)
    }

    @Test
    fun `fast-path cards say what was done`() = runTest {
        val pipeline = pipeline(null)
        assertEquals("Turning off in 40 minutes", pipeline.say("turn off in forty minutes")?.card?.title)
        assertEquals("Back 30 seconds", pipeline.say("go back thirty seconds")?.card?.title)
        assertEquals("Opening Hotstar", pipeline.say("open Hotstar")?.card?.title)
        assertEquals("Volume 30%", pipeline.say("volume 30 percent")?.card?.title)
    }

    @Test
    fun `a simple command the tv cannot do becomes an error card that is read out`() = runTest {
        tv.failure = ToolException(ToolFailure.NOT_FOUND, "No app called Hotstar is installed.")
        val reply = pipeline(null).say("open Hotstar")!!
        assertTrue(reply.card.error)
        assertEquals("No app called Hotstar is installed.", reply.card.body)
        assertEquals("No app called Hotstar is installed.", reply.speech)
    }

    @Test
    fun `other requests go to the assistant, whose tool calls run before it answers`() = runTest {
        val llm = ScriptedLlm(asks(call("play_title", """{"title":"Panchayat","next_episode":true}""")), says("Playing the next episode."))
        val pipeline = pipeline(llm)
        val progress = progressOf(pipeline)

        val reply = pipeline.say("play the next episode of Panchayat")!!

        assertEquals(listOf("playTitle" to PlayRequest("Panchayat", nextEpisode = true)), tv.calls)
        assertEquals(ReplyCard("Play the next episode of Panchayat", "Playing the next episode."), reply.card)
        assertEquals("Playing the next episode.", reply.speech)
        assertEquals(
            listOf(
                VoiceProgress.Heard("play the next episode of Panchayat", final = true),
                VoiceProgress.Thinking,
                VoiceProgress.CallingTool("play_title"),
                VoiceProgress.Thinking,
                VoiceProgress.Done(reply),
            ),
            progress,
        )
    }

    @Test
    fun `the assistant is offered every tv tool plus the card and told the local time`() = runTest {
        val llm = ScriptedLlm(says("It is a quarter past nine."))
        pipeline(llm).say("what time is it")
        val request = llm.requests.single()
        assertEquals(TvToolRegistry.specs.map { it.name } + "show_card", request.tools.map { it.name })
        assertEquals(
            listOf<LlmMessage>(LlmMessage.User("Local time: Sunday 20 December 2026, 21:14\n\nwhat time is it")),
            request.messages,
        )
        assertTrue(request.system.isNotBlank())
    }

    @Test
    fun `tool results go back to the assistant after its own turn, errors included`() = runTest {
        tv.failure = ToolException(ToolFailure.NOT_FOUND, "No app called Hotstar is installed.")
        val wanted = asks(call("open_app", """{"app":"Hotstar"}"""))
        val llm = ScriptedLlm(wanted, says("Hotstar isn't installed."))
        pipeline(llm).say("could you get hotstar going")

        val second = llm.requests[1].messages
        assertEquals(llm.requests[0].messages, second.take(1))
        assertEquals(wanted.message, second[1])
        val result = (second[2] as LlmMessage.ToolResults).results.single()
        assertEquals("call_open_app", result.callId)
        assertTrue(result.isError)
        assertTrue(result.content.contains("No app called Hotstar is installed."))
    }

    @Test
    fun `a weather card is drawn from the assistant's show_card call without another round`() = runTest {
        val card = """
            {"title":"Mumbai","body":"Light rain, 27 degrees.","speech":"It's 27 and raining lightly in Mumbai.",
             "visual":{"type":"weather","location":"Mumbai","temperature":27,"unit":"C","condition":"light rain","high":29,"low":24,
                       "forecast":[{"day":"Monday","condition":"cloudy","high":30,"low":25}]}}
        """.trimIndent()
        val llm = ScriptedLlm(asks(call("show_card", card)))
        val reply = pipeline(llm).say("what's the weather in Mumbai")!!

        assertEquals(1, llm.requests.size)
        assertEquals("Mumbai", reply.card.title)
        assertEquals("It's 27 and raining lightly in Mumbai.", reply.speech)
        assertEquals(
            CardVisual.Weather("Mumbai", 27.0, "C", "light rain", high = 29.0, low = 24.0, forecast = listOf(ForecastDay("Monday", "cloudy", 30.0, 25.0))),
            reply.card.visual,
        )
    }

    @Test
    fun `scores and lists are drawn too`() = runTest {
        val score = """{"title":"India v Australia","visual":{"type":"score","home":"India","away":"Australia","home_score":"287/4","away_score":"250","status":"34.2 overs"}}"""
        val list = """{"title":"Thrillers under two hours","body":"Three picks.","visual":{"type":"list","numbered":true,"items":[{"title":"Andhadhun","detail":"2h 19m"},{"title":"Kahaani"}]}}"""
        assertEquals(
            CardVisual.Score("India", "Australia", "287/4", "250", status = "34.2 overs"),
            pipeline(ScriptedLlm(asks(call("show_card", score)))).say("what's the score")?.card?.visual,
        )
        val listReply = pipeline(ScriptedLlm(asks(call("show_card", list)))).say("thrillers under two hours on my services")!!
        assertEquals(CardVisual.Items(listOf(ListItem("Andhadhun", "2h 19m"), ListItem("Kahaani")), numbered = true), listReply.card.visual)
        assertEquals("Three picks.", listReply.speech)
    }

    @Test
    fun `a card that does not fit its type is sent back for the assistant to fix`() = runTest {
        val broken = """{"title":"Mumbai","visual":{"type":"weather","location":"Mumbai"}}"""
        val llm = ScriptedLlm(asks(call("show_card", broken)), says("It is 27 degrees in Mumbai."))
        val reply = pipeline(llm).say("what's the weather in Mumbai")!!

        val result = (llm.requests[1].messages.last() as LlmMessage.ToolResults).results.single()
        assertTrue(result.isError)
        assertTrue(result.content.contains("temperature"))
        assertEquals("It is 27 degrees in Mumbai.", reply.card.body)
    }

    @Test
    fun `the tool loop stops after the allowed number of rounds`() = runTest {
        val llm = ScriptedLlm().apply { onceScriptEnds = asks(call("navigate", """{"action":"down"}""")) }
        val reply = pipeline(llm, maxSteps = 3).say("keep going down forever")!!

        assertEquals(3, llm.requests.size)
        assertEquals(3, tv.calls.size)
        assertTrue(reply.card.error)
    }

    @Test
    fun `a new utterance cancels the one in flight`() = runTest {
        val llm = ScriptedLlm(asks(call("open_app", """{"app":"Hotstar"}"""))).apply { gate = CompletableDeferred() }
        val pipeline = pipeline(llm)
        val progress = progressOf(pipeline)

        val first = async { pipeline.say("what should we watch tonight") }
        runCurrent()
        assertEquals(1, llm.requests.size)
        val second = pipeline.say("pause")
        llm.gate!!.complete(Unit)

        assertNull(first.await())
        assertEquals(VoiceReply(ReplyCard("Paused")), second)
        assertEquals(listOf("mediaControl" to MediaAction.Pause), tv.calls)
        assertEquals(1, progress.count { it is VoiceProgress.Done })
    }

    @Test
    fun `cancel stops the request in flight and says so`() = runTest {
        val llm = ScriptedLlm(says("too late")).apply { gate = CompletableDeferred() }
        val pipeline = pipeline(llm)
        val progress = progressOf(pipeline)

        val request = async { pipeline.say("tell me a long story") }
        runCurrent()
        assertTrue(pipeline.cancel())
        llm.gate!!.complete(Unit)

        assertNull(request.await())
        assertEquals(VoiceProgress.Cancelled, progress.last())
        assertFalse(pipeline.cancel())
    }

    @Test
    fun `cancelling the caller is not mistaken for an interruption`() = runTest {
        val llm = ScriptedLlm(says("too late")).apply { gate = CompletableDeferred() }
        val pipeline = pipeline(llm)
        val request = async { pipeline.say("tell me a long story") }
        runCurrent()
        request.cancel()
        runCurrent()
        assertTrue(request.isCancelled)
    }

    @Test
    fun `without an assistant, questions get a setup card and commands still work`() = runTest {
        val pipeline = pipeline(null)
        val reply = pipeline.say("who directed this film")!!
        assertTrue(reply.card.error)
        assertEquals("No assistant set up", reply.card.title)
        assertEquals("Muted", pipeline.say("mute")?.card?.title)
    }

    @Test
    fun `a provider failure becomes a card in plain words`() = runTest {
        val llm = ScriptedLlm().apply {
            failure = ProviderException("anthropic", ProviderFailure.AUTH, "anthropic refused the request (HTTP 401 authentication_error)", 401)
        }
        val reply = pipeline(llm).say("who directed this film")!!
        assertTrue(reply.card.error)
        assertEquals("The assistant's key was not accepted. Check it in settings.", reply.card.body)
        assertFalse(reply.card.body.contains("401"))
    }

    @Test
    fun `a refusal becomes a card and no tool runs`() = runTest {
        val llm = ScriptedLlm(LlmResponse(LlmMessage.Assistant(""), StopReason.REFUSAL))
        val reply = pipeline(llm).say("do something you should not")!!
        assertTrue(reply.card.error)
        assertTrue(tv.calls.isEmpty())
    }

    @Test
    fun `tool calls in a reply cut off at the length limit are not run`() = runTest {
        val llm = ScriptedLlm(asks(call("open_app", """{"app":"Hotstar"}"""), stop = StopReason.MAX_TOKENS))
        val reply = pipeline(llm).say("open something for me to watch tonight maybe")!!
        assertTrue(tv.calls.isEmpty())
        assertTrue(reply.card.error)
    }

    @Test
    fun `spoken words show as they arrive and the final transcript is answered`() = runTest {
        val pipeline = pipeline(null)
        val progress = progressOf(pipeline)
        val transcripts = flowOf(Transcript.Partial("volume"), Transcript.Partial("volume up"), Transcript.Final("Volume up."))

        val reply = pipeline.listen(transcripts)

        assertEquals("Volume up", reply?.card?.title)
        assertEquals(
            listOf(
                VoiceProgress.Heard("volume", final = false),
                VoiceProgress.Heard("volume up", final = false),
                VoiceProgress.Heard("Volume up.", final = true),
                VoiceProgress.Done(reply!!),
            ),
            progress,
        )
    }

    @Test
    fun `silence ends quietly`() = runTest {
        val pipeline = pipeline(ScriptedLlm())
        val progress = progressOf(pipeline)
        assertNull(pipeline.listen(flowOf(Transcript.Final("  "))))
        assertNull(pipeline.listen(emptyFlow()))
        assertEquals(listOf(VoiceProgress.Cancelled, VoiceProgress.Cancelled), progress)
    }

    @Test
    fun `starting to speak interrupts the reply in flight before the sentence is finished`() = runTest {
        val llm = ScriptedLlm(says("too late")).apply { gate = CompletableDeferred() }
        val pipeline = pipeline(llm)
        val first = async { pipeline.say("tell me a long story") }
        runCurrent()

        val stillTalking = CompletableDeferred<Unit>()
        val second = async {
            pipeline.listen(
                flow {
                    emit(Transcript.Partial("pau"))
                    stillTalking.await()
                    emit(Transcript.Final("pause"))
                },
            )
        }
        runCurrent()
        assertNull(first.await())
        stillTalking.complete(Unit)
        assertEquals("Paused", second.await()?.card?.title)
    }

    @Test
    fun `a follow-up within a few minutes carries the earlier exchange`() = runTest {
        val llm = ScriptedLlm(says("Something light or something tense?"), says("Try Panchayat."))
        val pipeline = pipeline(llm)
        pipeline.say("what should we watch")
        now += 60_000
        pipeline.say("something light")

        assertEquals(
            listOf(
                LlmMessage.User("what should we watch"),
                LlmMessage.Assistant("Something light or something tense?"),
                LlmMessage.User("Local time: Sunday 20 December 2026, 21:15\n\nsomething light"),
            ),
            llm.requests[1].messages,
        )
    }

    @Test
    fun `an old exchange is forgotten`() = runTest {
        val llm = ScriptedLlm(says("Something light or something tense?"), says("Light what?"))
        val pipeline = pipeline(llm)
        pipeline.say("what should we watch")
        now += 10 * 60_000
        pipeline.say("something light")
        assertEquals(1, llm.requests[1].messages.size)
    }
}
