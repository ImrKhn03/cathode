package io.github.imrkhn03.cathode.stick.features

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import io.github.imrkhn03.cathode.automation.RoutineEngine
import io.github.imrkhn03.cathode.automation.RoutineStore
import io.github.imrkhn03.cathode.automation.SleepTimer
import io.github.imrkhn03.cathode.library.Library
import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.smarthome.SmartHome
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.KeyName
import io.github.imrkhn03.cathode.stick.voice.AgentQuestions
import io.github.imrkhn03.cathode.stick.voice.QuestionsFeature
import io.github.imrkhn03.cathode.stick.voice.SpokenBy
import io.github.imrkhn03.cathode.stick.voice.StickAgentDevice
import io.github.imrkhn03.cathode.stick.voice.StickTvTools
import io.github.imrkhn03.cathode.stick.voice.ToolParts
import io.github.imrkhn03.cathode.stick.voice.WakeWordListener
import io.github.imrkhn03.cathode.voice.PlayRequest
import io.github.imrkhn03.cathode.voice.ToolException
import io.github.imrkhn03.cathode.voice.AgentRunner
import io.github.imrkhn03.cathode.voice.AnthropicLlm
import io.github.imrkhn03.cathode.voice.OpenAiCompatibleLlm
import io.github.imrkhn03.cathode.voice.OpenAiCompatibleSpeechToText
import io.github.imrkhn03.cathode.voice.OpenAiCompatibleTextToSpeech
import io.github.imrkhn03.cathode.voice.ProviderCatalog
import io.github.imrkhn03.cathode.voice.ProviderException
import io.github.imrkhn03.cathode.voice.UsageMeter
import io.github.imrkhn03.cathode.voice.VoiceFeature
import io.github.imrkhn03.cathode.voice.VoicePipeline
import io.github.imrkhn03.cathode.voice.VoiceProgress
import io.github.imrkhn03.cathode.voice.VoiceProviders
import io.github.imrkhn03.cathode.voice.VoiceSettings
import io.github.imrkhn03.cathode.voice.metered
import io.ktor.client.HttpClient
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class VoiceParts(
    val context: Context,
    val runtime: StickRuntime,
    val keys: Keys,
    val http: () -> HttpClient,
    val saved: BlobStore,
    val library: Library,
    val home: SmartHome,
    val routines: RoutineStore,
    val engine: RoutineEngine,
    val sleep: SleepTimer,
    val wakeStore: BlobStore,
    val sensors: StateFlow<Boolean>,
)

/** Voice, built from the keys the owner saved. Adding or changing a key offers its provider straight away. */
class StickVoice internal constructor(private val parts: VoiceParts) {
    val usage = UsageMeter()
    val providers = VoiceProviders(catalog(), load())
    val questions = AgentQuestions()
    internal val device = StickAgentDevice(parts.runtime)
    val agent = AgentRunner(device, llm = { providers.llm }, confirm = questions::ask)

    internal val tools = StickTvTools(
        ToolParts(parts.runtime, parts.library, parts.home, parts.routines, parts.engine, parts.sleep, device) { agent },
    )

    /**
     * Plays [title] the way the assistant would, as someone at the TV: the TV's own copy first, otherwise the
     * streaming app that has it. Null once it started, or why it could not.
     */
    suspend fun playTitle(title: String): String? = try {
        tools.playTitle(PlayRequest(title))
        null
    } catch (e: ToolException) {
        e.message
    }

    val pipeline = VoicePipeline(
        tv = tools,
        llm = { providers.llm },
        nowMs = System::currentTimeMillis,
        appNames = { parts.runtime.apps.apps.value.map { it.label } },
    )

    val wake = WakeWordListener(
        parts.context,
        parts.wakeStore,
        allowed = combine(parts.sensors, parts.runtime.assistant.showing) { on, assistantShowing -> on && !assistantShowing },
        assistant = { parts.runtime.assistant.name.value },
        callAssistant = { parts.runtime.assistant.open() },
    ) { text -> pipeline.say(text) }

    internal val features: List<Feature> = listOf(
        SpokenBy(VoiceFeature(pipeline, providers, usage, agent.events)),
        QuestionsFeature(questions),
        WakeFeature(wake),
    )

    /** Runs until cancelled: follows key changes, keeps the chosen providers, and speaks replies. */
    suspend fun run() = coroutineScope {
        launch { parts.keys.state.drop(1).collect { providers.offer(catalog()) } }
        launch { providers.settings.drop(1).collect(::save) }
        launch { wake.run() }
        launch {
            pipeline.progress.collect { progress ->
                if (progress is VoiceProgress.Done && progress.reply.speech.isNotBlank()) speak(progress.reply.speech)
            }
        }
    }

    private fun catalog(): ProviderCatalog {
        val keys = parts.keys
        val http = parts.http()
        val anthropic = keys[KeyName.ANTHROPIC_KEY]?.let { key ->
            AnthropicLlm(
                http,
                key,
                model = keys[KeyName.ANTHROPIC_MODEL] ?: AnthropicLlm.DEFAULT_MODEL,
                baseUrl = debugBase(parts.context, "anthropic-base", ANTHROPIC_API),
            )
        }
        val openAiKey = keys[KeyName.OPENAI_KEY]
        val base = keys[KeyName.OPENAI_BASE_URL]
        fun <T> openAi(model: KeyName, build: (key: String, model: String) -> T): T? {
            val key = openAiKey ?: return null
            return keys[model]?.let { build(key, it) }
        }
        val llm = openAi(KeyName.OPENAI_LLM_MODEL) { key, model ->
            if (base != null) OpenAiCompatibleLlm(http, key, model, base) else OpenAiCompatibleLlm(http, key, model)
        }
        val stt = openAi(KeyName.OPENAI_STT_MODEL) { key, model ->
            if (base != null) OpenAiCompatibleSpeechToText(http, key, model, base) else OpenAiCompatibleSpeechToText(http, key, model)
        }
        val tts = openAi(KeyName.OPENAI_TTS_MODEL) { key, model ->
            val voice = keys[KeyName.OPENAI_TTS_VOICE] ?: DEFAULT_VOICE
            if (base != null) OpenAiCompatibleTextToSpeech(http, key, model, voice, base) else OpenAiCompatibleTextToSpeech(http, key, model, voice)
        }
        return ProviderCatalog(
            llm = listOfNotNull(anthropic, llm).map { it.metered(usage) },
            stt = listOfNotNull(stt).map { it.metered(usage) },
            tts = listOfNotNull(tts).map { it.metered(usage) },
        )
    }

    private fun load(): VoiceSettings = try {
        parts.saved.read()?.let { Json.decodeFromString(VoiceSettings.serializer(), it.decodeToString()) } ?: VoiceSettings()
    } catch (_: SerializationException) {
        VoiceSettings()
    } catch (_: IllegalArgumentException) {
        VoiceSettings()
    }

    private fun save(settings: VoiceSettings) = parts.saved.write(Json.encodeToString(VoiceSettings.serializer(), settings).encodeToByteArray())

    /** Choosing a speech voice is how the owner asks the TV to answer out loud. */
    private suspend fun speak(text: String) {
        val tts = providers.tts ?: return
        val audio = try {
            tts.synthesize(text)
        } catch (e: ProviderException) {
            Log.w(TAG, "Could not speak the reply: ${e.failure}")
            return
        }
        val file = withContext(Dispatchers.IO) {
            File(parts.context.cacheDir, "speech.${audio.mime.substringAfter('/').substringBefore(';')}").also { it.writeBytes(audio.bytes) }
        }
        try {
            withContext(Dispatchers.Main) { play(file) }
        } catch (e: IOException) {
            Log.w(TAG, "Could not play the spoken reply", e)
        } finally {
            file.delete()
        }
    }

    private suspend fun play(file: File) = suspendCancellableCoroutine { done ->
        val player = MediaPlayer()
        player.setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        )
        player.setOnCompletionListener {
            it.release()
            if (done.isActive) done.resume(Unit)
        }
        player.setOnErrorListener { mp, _, _ ->
            mp.release()
            if (done.isActive) done.resume(Unit)
            true
        }
        done.invokeOnCancellation { player.release() }
        player.setDataSource(file.path)
        player.prepare()
        player.start()
    }

    private companion object {
        const val TAG = "Cathode"
        const val DEFAULT_VOICE = "alloy"
        const val ANTHROPIC_API = "https://api.anthropic.com"
    }
}

/** The TV microphone's wake word, for remotes: whether it is on and listening, and the switch. */
internal class WakeFeature(private val wake: WakeWordListener) : Feature {
    override val name = "wake"

    override fun permission(action: String): Permission? = when (action) {
        "status" -> Permission.READ
        "set" -> Permission.MANAGE
        else -> null
    }

    override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement {
        when (action) {
            "status" -> Unit
            "set" -> wake.setEnabled(
                (args["on"] as? JsonPrimitive)?.booleanOrNull ?: throw FeatureException(ErrorCode.BAD_REQUEST, "on is true or false"),
            )
            else -> throw FeatureException(ErrorCode.NOT_FOUND, "wake has no $action")
        }
        val now = wake.wake.value
        return buildJsonObject {
            put("enabled", now.enabled)
            put("available", now.available)
            put("listening", now.listening)
            put("micOpen", now.micOpen)
            put("problem", now.problem)
        }
    }
}
