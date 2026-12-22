package io.github.imrkhn03.cathode.voice

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceFeatureTest {
    private val caller = Caller("d1", "Asha's phone", DeviceRole.HOUSEHOLD)
    private val tv = FakeTv()
    private val claude = ScriptedLlm(id = "anthropic")
    private val local = ScriptedLlm(id = "local")
    private val meter = UsageMeter()
    private val providers = VoiceProviders(ProviderCatalog(llm = listOf(claude.metered(meter), local.metered(meter))))
    private val pipeline = VoicePipeline(tv, { providers.llm }, { 0L })
    private val agentEvents = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 4)
    private val feature = VoiceFeature(pipeline, providers, meter, agentEvents)

    private suspend fun call(action: String, args: String = "{}") = feature.call(caller, action, args.json())

    private suspend fun refusal(action: String, args: String): FeatureException =
        try {
            call(action, args)
            fail("expected a FeatureException")
            throw AssertionError()
        } catch (e: FeatureException) {
            e
        }

    @Test
    fun `it is the voice feature`() {
        assertEquals("voice", feature.name)
    }

    @Test
    fun `typing needs text permission, usage is readable, settings need manage`() {
        assertEquals(Permission.TEXT, feature.permission("say"))
        assertEquals(Permission.TEXT, feature.permission("cancel"))
        assertEquals(Permission.READ, feature.permission("usage"))
        assertEquals(Permission.MANAGE, feature.permission("getSettings"))
        assertEquals(Permission.MANAGE, feature.permission("setSettings"))
        assertNull(feature.permission("format"))
    }

    @Test
    fun `a typed request returns the reply card`() = runTest {
        val reply = call("say", """{"text":"pause"}""")
        assertEquals("""{"card":{"title":"Paused","body":"","visual":null,"error":false},"speech":""}""", reply.toString())
        assertEquals(listOf("mediaControl" to MediaAction.Pause), tv.calls)
    }

    @Test
    fun `a typed question is answered by the chosen assistant`() = runTest {
        local.onceScriptEnds = says("Christopher Nolan.")
        call("setSettings", """{"llm":"local"}""")
        val reply = call("say", """{"text":"who directed Inception"}""")
        assertEquals("Christopher Nolan.", reply.at("card", "body").jsonPrimitive.content)
        assertEquals(1, local.requests.size)
        assertEquals(0, claude.requests.size)
    }

    @Test
    fun `an empty or oversized request is refused`() = runTest {
        assertEquals(ErrorCode.BAD_REQUEST, refusal("say", "{}").code)
        assertEquals(ErrorCode.BAD_REQUEST, refusal("say", """{"text":"   "}""").code)
        assertEquals(ErrorCode.BAD_REQUEST, refusal("say", """{"text":"${"a".repeat(1001)}"}""").code)
        assertEquals(ErrorCode.BAD_REQUEST, refusal("say", """{"text":5}""").code)
    }

    @Test
    fun `cancel interrupts the request in flight`() = runTest {
        claude.gate = CompletableDeferred()
        val asking = async { call("say", """{"text":"tell me a long story"}""") }
        runCurrent()
        assertEquals("""{"cancelled":true}""", call("cancel").toString())
        assertEquals("""{"interrupted":true}""", asking.await().toString())
        assertEquals("""{"cancelled":false}""", call("cancel").toString())
    }

    @Test
    fun `usage counts the requests sent to each provider`() = runTest {
        claude.onceScriptEnds = says("Yes.")
        call("say", """{"text":"is it raining"}""")
        call("say", """{"text":"will it rain tomorrow"}""")
        call("say", """{"text":"pause"}""")
        assertEquals("""{"requests":{"anthropic":2}}""", call("usage").toString())
    }

    @Test
    fun `settings list what is chosen and what could be`() = runTest {
        assertEquals(
            """{"settings":{"llm":null,"stt":null,"tts":null},"available":{"llm":["anthropic","local"],"stt":[],"tts":[]}}""",
            call("getSettings").toString(),
        )
    }

    @Test
    fun `settings change one provider at a time and report the result`() = runTest {
        val changed = call("setSettings", """{"llm":"local"}""")
        assertEquals("local", changed.at("settings", "llm").jsonPrimitive.content)
        assertEquals(VoiceSettings(llm = "local"), providers.settings.value)
        call("setSettings", """{"llm":null}""")
        assertEquals(VoiceSettings(), providers.settings.value)
    }

    @Test
    fun `a provider that is not on offer or a setting that does not exist is refused`() = runTest {
        assertEquals(ErrorCode.BAD_REQUEST, refusal("setSettings", """{"llm":"skynet"}""").code)
        assertEquals(ErrorCode.BAD_REQUEST, refusal("setSettings", """{"wakeWord":true}""").code)
        assertEquals(ErrorCode.BAD_REQUEST, refusal("setSettings", """{"tts":7}""").code)
        assertEquals(VoiceSettings(), providers.settings.value)
    }

    @Test
    fun `an unknown action is not found`() = runTest {
        assertEquals(ErrorCode.NOT_FOUND, refusal("format", "{}").code)
    }

    @Test
    fun `progress and agent steps go out as feature events`() = runTest {
        val seen = mutableListOf<FeatureEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { feature.events.toList(seen) }

        call("say", """{"text":"pause"}""")
        agentEvents.emit(AgentEvent.Step(1, "Press \"Search\"", StepOutcome.DONE))

        assertEquals(
            listOf(
                """{"type":"heard","text":"pause","final":true}""",
                """{"type":"done","reply":{"card":{"title":"Paused","body":"","visual":null,"error":false},"speech":""}}""",
                """{"type":"agent_step","number":1,"action":"Press \"Search\"","outcome":"DONE","detail":null}""",
            ),
            seen.map { it.data.toString() },
        )
        assertEquals(listOf(null, null, null), seen.map { it.to })
    }

    @Test
    fun `usage survives being saved and loaded`() {
        val usage = Usage().counting("anthropic").counting("anthropic").counting("openai-tts")
        assertEquals(mapOf("anthropic" to 2L, "openai-tts" to 1L), usage.requests)
        assertEquals(usage, Json.decodeFromString(Usage.serializer(), Json.encodeToString(Usage.serializer(), usage)))
        assertEquals(usage.requests, UsageMeter(usage).usage.value.requests)
    }

    @Test
    fun `speech providers are metered when they are used`() = runTest {
        val stt = object : SpeechToText {
            override val id = "whisper"
            override fun transcribe(audio: Flow<ByteArray>, format: AudioFormat) = flowOf<Transcript>(Transcript.Final("pause"))
        }
        val tts = object : TextToSpeech {
            override val id = "piper"
            override suspend fun synthesize(text: String) = SpeechAudio(byteArrayOf(1), "audio/wav")
        }
        val transcript = stt.metered(meter).transcribe(flowOf(byteArrayOf(1)), AudioFormat.WAV)
        assertEquals(emptyMap<String, Long>(), meter.usage.value.requests)
        transcript.toList()
        assertArrayEquals(byteArrayOf(1), tts.metered(meter).synthesize("Paused").bytes)
        assertEquals(mapOf("whisper" to 1L, "piper" to 1L), meter.usage.value.requests)
        meter.reset()
        assertEquals(Usage(), meter.usage.value)
    }

    @Test
    fun `providers default to the first on offer and follow a new catalog`() {
        val first = ScriptedLlm(id = "a")
        val second = ScriptedLlm(id = "b")
        val chosen = VoiceProviders(ProviderCatalog(llm = listOf(first, second)))
        assertSame(first, chosen.llm)
        assertNull(chosen.stt)
        chosen.choose(VoiceSettings(llm = "b"))
        assertSame(second, chosen.llm)
        val rebuilt = ScriptedLlm(id = "b")
        chosen.offer(ProviderCatalog(llm = listOf(rebuilt)))
        assertSame(rebuilt, chosen.llm)
        chosen.offer(ProviderCatalog())
        assertNull(chosen.llm)
    }

    @Test
    fun `choosing a provider that is not on offer changes nothing`() {
        val chosen = VoiceProviders(ProviderCatalog(llm = listOf(ScriptedLlm(id = "a"))))
        try {
            chosen.choose(VoiceSettings(llm = "zz"))
            fail("expected a refusal")
        } catch (e: IllegalArgumentException) {
            assertEquals(VoiceSettings(), chosen.settings.value)
        }
    }
}
