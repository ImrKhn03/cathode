package io.github.imrkhn03.cathode.stick.voice

import java.util.Locale
import io.github.imrkhn03.cathode.stick.listen.SpeechPacks
import io.github.imrkhn03.cathode.stick.core.SpeechPack
import android.util.Log
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.voice.Transcript
import io.github.imrkhn03.cathode.voice.WakeEvent
import io.github.imrkhn03.cathode.voice.WakeWordMatcher
import io.github.imrkhn03.cathode.voice.heardAfterGreeting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** [listening] is true from "hey Cathode" until the request ends, which is when the TV shows the mic. */
/** [micOpen] is true while the recogniser holds the microphone; [listening] only once it heard the wake phrase. */
data class WakeState(
    val enabled: Boolean = false,
    val available: Boolean = false,
    val listening: Boolean = false,
    val problem: String? = null,
    val micOpen: Boolean = false,
)

/**
 * "Hey Cathode", and the phone's own assistant by its name, heard by the TV phone's own microphones.
 * Android's speech recogniser runs on the device and the words go no further unless they start with the
 * wake phrase. Off until the owner switches it on.
 */
class WakeWordListener(
    private val context: Context,
    private val store: BlobStore,
    private val allowed: Flow<Boolean>,
    private val assistant: () -> String?,
    private val callAssistant: suspend () -> Unit,
    private val say: suspend (String) -> Unit,
) {
    private val state = MutableStateFlow(WakeState(enabled = store.read()?.decodeToString() == ON))

    val wake: StateFlow<WakeState> = state.asStateFlow()

    fun setEnabled(on: Boolean) {
        store.write((if (on) ON else OFF).encodeToByteArray())
        state.value = state.value.copy(enabled = on, listening = false, problem = null)
    }

    /** Listens while switched on, until cancelled. */
    suspend fun run() {
        combine(state.map { it.enabled }, allowed) { enabled, allowed -> enabled && allowed }.distinctUntilChanged().collectLatest { enabled ->
            if (!enabled) {
                Log.i(TAG, "Wake word: not listening, it is ${if (state.value.enabled) "waiting for the microphone" else "switched off"}")
                state.value = state.value.copy(listening = false)
                return@collectLatest
            }
            val problem = whyUnavailable()
            Log.i(TAG, "Wake word: ${problem ?: "starting to listen"}")
            state.value = state.value.copy(available = problem == null, problem = problem)
            if (problem == null) listen()
        }
    }

    private fun whyUnavailable(): String? = when {
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
            "Cathode may not use the microphone"
        !recognitionAvailable() -> "This phone has no speech recogniser that works on the device"
        else -> null
    }

    private fun recognitionAvailable(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        SpeechRecognizer.isOnDeviceRecognitionAvailable(context) || SpeechRecognizer.isRecognitionAvailable(context)
    } else {
        SpeechRecognizer.isRecognitionAvailable(context)
    }

    private suspend fun listen() {
        val heard = Channel<Heard>(Channel.UNLIMITED)
        val recognizer = withContext(Dispatchers.Main) { create().apply { setRecognitionListener(Listener(heard)) } }
        var matcher = WakeWordMatcher()
        var failures = 0
        var wokeAtMs = 0L
        val language = awaitLanguage()
        state.value = state.value.copy(micOpen = true, problem = null)
        muteBeeps(true)
        try {
            while (true) {
                withContext(Dispatchers.Main) { recognizer.startListening(request(language)) }
                utterance@ while (true) {
                    when (val next = heard.receive()) {
                        is Heard.Words -> {
                            val (after, event) = matcher.withAssistant(assistant()).accept(next.transcript)
                            matcher = after
                            when (event) {
                                WakeEvent.Assistant -> {
                                    Log.i(TAG, "Wake word: heard the assistant's name")
                                    withContext(Dispatchers.Main) { recognizer.cancel() }
                                    while (heard.tryReceive().isSuccess) Unit
                                    matcher = WakeWordMatcher()
                                    state.value = state.value.copy(listening = false)
                                    callAssistant()
                                    break@utterance
                                }
                                WakeEvent.Woke -> {
                                    Log.i(TAG, "Wake word: heard its name")
                                    wokeAtMs = SystemClock.elapsedRealtime()
                                    state.value = state.value.copy(listening = true)
                                }
                                is WakeEvent.Command -> {
                                    Log.i(TAG, "Wake word: ${if (event.text.isBlank()) "nothing was asked" else "passing on what was asked"}")
                                    state.value = state.value.copy(listening = false)
                                    if (event.text.isNotBlank()) say(event.text)
                                }
                                null -> Unit
                            }
                            if (next.transcript is Transcript.Final) {
                                if (event == null) heardAfterGreeting(next.transcript.text)?.let { Log.d(TAG, "Wake word: after a greeting it heard \"$it\", not a name it answers to") }
                                failures = 0
                                if (state.value.problem != null) state.value = state.value.copy(problem = null)
                                break@utterance
                            }
                        }
                        is Heard.Failed -> {
                            val stillWaiting = next.quiet && SystemClock.elapsedRealtime() - wokeAtMs < FOLLOW_UP_MS
                            if (!stillWaiting) matcher = WakeWordMatcher()
                            val missingLanguage = next.error in LANGUAGE_ERRORS
                            if (missingLanguage) withContext(Dispatchers.Main) { fetchLanguage(recognizer) }
                            if (missingLanguage) Log.i(TAG, "Wake word: the phone has no speech pack for ${language ?: "its language"} yet")
                            state.value = state.value.copy(
                                listening = state.value.listening && stillWaiting,
                                problem = packProblem(language).takeIf { missingLanguage },
                            )
                            failures = if (next.quiet) 0 else failures + 1
                            delay(
                                when {
                                    next.quiet -> QUIET_RESTART_MS
                                    missingLanguage -> LANGUAGE_RETRY_MS
                                    else -> backoff(failures)
                                },
                            )
                            break@utterance
                        }
                    }
                }
            }
        } finally {
            muteBeeps(false)
            state.value = state.value.copy(listening = false, micOpen = false)
            withContext(Dispatchers.Main + NonCancellable) { recognizer.destroy() }
        }
    }

    /**
     * The phone's recogniser plays a beep on the notification stream each time it starts and stops, which
     * is every few seconds here, so that stream stays muted while this listens.
     */
    private fun muteBeeps(muted: Boolean) {
        context.getSystemService(AudioManager::class.java).adjustStreamVolume(
            AudioManager.STREAM_NOTIFICATION,
            if (muted) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE,
            0,
        )
    }

    private fun create(): SpeechRecognizer =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }

    /**
     * The language to listen in: the phone's own when its speech pack is installed, another pack of the same
     * language otherwise, and fetched when there is none. Null where the recogniser cannot say what it has.
     */
    private suspend fun awaitLanguage(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return null
        val packs = SpeechPacks(context)
        val wanted = Locale.getDefault().toLanguageTag()
        var checks = 0
        while (true) {
            val pack = packs.find(wanted)
            Log.i(TAG, "Wake word: speech pack for $wanted is $pack")
            val problem = when (pack) {
                is SpeechPack.Use -> return pack.language
                is SpeechPack.Download -> {
                    if (checks++ % ASK_AGAIN_CHECKS == 0) {
                        Log.i(TAG, "Wake word: asking the phone to fetch ${pack.language}")
                        packs.fetch(pack.language)
                    }
                    FETCHING_PACK
                }
                is SpeechPack.Downloading -> FETCHING_PACK
                SpeechPack.None -> "This phone cannot recognise speech in ${Locale.getDefault().displayLanguage} on its own, so it cannot listen for its name"
            }
            state.value = state.value.copy(listening = false, problem = problem)
            delay(PACK_CHECK_MS)
        }
    }

    /** Some phones fetch a speech pack only for the language the phone itself is set to. */
    private fun packProblem(language: String?): String {
        val own = Locale.getDefault()
        if (language == null || language.equals(own.toLanguageTag(), ignoreCase = true)) return FETCHING_PACK
        return "This phone has no speech pack for ${own.displayName} and may refuse another language's. If listening " +
            "does not start, choose ${Locale.forLanguageTag(language).displayName} under System, Date, time and language"
    }

    private fun request(language: String? = null) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .apply { if (language != null) putExtra(RecognizerIntent.EXTRA_LANGUAGE, language) }
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)

    private var askedForLanguage = false

    /** Asks Android once to download the on-device recogniser's language, which it does in the background. */
    private fun fetchLanguage(recognizer: SpeechRecognizer) {
        if (askedForLanguage || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        askedForLanguage = true
        try {
            recognizer.triggerModelDownload(request())
        } catch (_: RuntimeException) {
        }
    }

    private fun backoff(failures: Int): Long = minOf(MAX_BACKOFF_MS, FIRST_BACKOFF_MS shl minOf(failures, BACKOFF_STEPS))

    private sealed interface Heard {
        data class Words(val transcript: Transcript) : Heard

        /** [quiet] is the recogniser hearing nothing, which is the normal end of a quiet stretch. */
        data class Failed(val error: Int) : Heard {
            val quiet: Boolean get() = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
        }
    }

    private class Listener(private val heard: Channel<Heard>) : RecognitionListener {
        override fun onPartialResults(partialResults: Bundle) {
            best(partialResults)?.let { heard.trySend(Heard.Words(Transcript.Partial(it))) }
        }

        override fun onResults(results: Bundle) {
            heard.trySend(Heard.Words(Transcript.Final(best(results).orEmpty())))
        }

        override fun onError(error: Int) {
            heard.trySend(Heard.Failed(error))
        }

        private fun best(bundle: Bundle): String? =
            bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }

        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private companion object {
        const val ON = "on"
        const val OFF = "off"
        const val QUIET_RESTART_MS = 250L
        const val FIRST_BACKOFF_MS = 1_000L
        const val MAX_BACKOFF_MS = 30_000L
        const val BACKOFF_STEPS = 5
        const val LANGUAGE_RETRY_MS = 60_000L
        const val TAG = "Cathode"
        const val PACK_CHECK_MS = 20_000L

        /** How long after its name alone a quiet stretch still leaves it waiting for the request. */
        const val FOLLOW_UP_MS = 8_000L

        /** A request the phone's speech service dropped is made again after five minutes. */
        const val ASK_AGAIN_CHECKS = 15
        const val FETCHING_PACK = "The phone is fetching its speech pack. Listening starts by itself once it has it"
        val LANGUAGE_ERRORS = setOf(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
    }
}
