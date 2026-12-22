package io.github.imrkhn03.cathode.stick.listen

import java.util.Locale
import io.github.imrkhn03.cathode.stick.core.SpeechPack
import androidx.annotation.RequiresApi
import android.util.Log
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import io.github.imrkhn03.cathode.stick.core.CaptionBoard
import io.github.imrkhn03.cathode.stick.core.FRAME_BYTES
import io.github.imrkhn03.cathode.stick.core.FRAME_MS
import io.github.imrkhn03.cathode.stick.core.SPEECH_RATE
import io.github.imrkhn03.cathode.stick.core.toSpeechAudio
import io.github.imrkhn03.cathode.stick.core.wav
import io.github.imrkhn03.cathode.voice.AudioFormat
import io.github.imrkhn03.cathode.voice.ProviderException
import io.github.imrkhn03.cathode.voice.SpeechToText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Subtitles for whatever the TV plays, made from its sound. The phone's own recogniser is used when it can
 * take a sound stream, which keeps the sound on the phone; otherwise the speech provider chosen in Voice
 * settings hears it in short pieces.
 */
class LiveCaptions(
    private val context: Context,
    private val capture: SoundCapture,
    private val cloud: () -> SpeechToText?,
) {
    private val wanted = MutableStateFlow(false)
    private val shown = MutableStateFlow<List<String>>(emptyList())
    private val trouble = MutableStateFlow<String?>(null)
    private val board = CaptionBoard()

    val on: StateFlow<Boolean> = wanted.asStateFlow()
    val lines: StateFlow<List<String>> = shown.asStateFlow()
    val problem: StateFlow<String?> = trouble.asStateFlow()

    suspend fun set(on: Boolean): Boolean {
        if (on == wanted.value) return true
        if (!on) {
            wanted.value = false
            capture.release(HOLDER)
            return true
        }
        if (!onDeviceStreams() && cloud() == null) {
            trouble.value = "Subtitles need a speech recogniser. Add an OpenAI key in Voice settings"
            return false
        }
        if (!capture.hold(HOLDER)) {
            trouble.value = "The TV's sound could not be captured"
            return false
        }
        trouble.value = null
        wanted.value = true
        return true
    }

    suspend fun run() {
        wanted.collectLatest { on ->
            if (!on) {
                shown.value = emptyList()
                return@collectLatest
            }
            coroutineScope {
                launch {
                    while (isActive) {
                        shown.value = board.lines(System.currentTimeMillis())
                        delay(REFRESH_MS)
                    }
                }
                if (!onDeviceStreams() || !onDevice()) inPieces()
            }
        }
    }

    private fun onDeviceStreams(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    /**
     * One recognition at a time, fed from a pipe; each ends at a pause and the next starts at once. False
     * when the phone lacks the language or its recogniser keeps failing, and a cloud recogniser can take over.
     */
    private suspend fun onDevice(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        var language = awaitSpeechPack() ?: return false
        var failures = 0
        while (true) {
            val recognizer = withContext(Dispatchers.Main) { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }
            val (read, write) = ParcelFileDescriptor.createPipe()
            val done = CompletableDeferred<Int?>()
            val listener = Listener(done)
            val error = try {
                withContext(Dispatchers.Main) {
                    recognizer.setRecognitionListener(listener)
                    recognizer.startListening(streamRequest(read, language))
                }
                coroutineScope {
                    val feeding = launch(Dispatchers.IO) {
                        ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                            try {
                                capture.frames.collect { out.write(toSpeechAudio(it, it.size)) }
                            } catch (_: IOException) {
                            }
                        }
                    }
                    val watchdog = launch {
                        delay(ANSWER_MS)
                        if (!listener.answered) done.complete(SpeechRecognizer.ERROR_CLIENT)
                    }
                    done.await().also {
                        feeding.cancel()
                        watchdog.cancel()
                    }
                }
            } finally {
                read.close()
                withContext(Dispatchers.Main + NonCancellable) { recognizer.destroy() }
            }
            failures = if (error == null || error in QUIET_ERRORS) 0 else failures + 1
            if ((error in LANGUAGE_ERRORS || failures >= MAX_FAILURES) && cloud() != null) return false
            if (error != null && error !in QUIET_ERRORS) {
                Log.w(TAG, "Subtitles: the phone's recogniser stopped with error $error in $language")
                trouble.value = "The phone's speech recogniser is not answering. Trying again"
                delay(RETRY_MS)
                if (error in LANGUAGE_ERRORS || failures >= MAX_FAILURES) {
                    failures = 0
                    language = awaitSpeechPack() ?: return false
                }
            }
        }
    }

    /**
     * The language to recognise once its speech pack is on the phone. A pack that is missing is asked for and
     * waited on, as a freshly set up phone has none. Null when a cloud recogniser should take over instead.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun awaitSpeechPack(): String? {
        val packs = SpeechPacks(context)
        val wanted = Locale.getDefault().toLanguageTag()
        var asked = false
        while (true) {
            val pack = packs.find(wanted)
            Log.i(TAG, "Subtitles: speech pack for $wanted is $pack")
            when (pack) {
                is SpeechPack.Use -> return pack.language
                is SpeechPack.Download, is SpeechPack.Downloading -> {
                    if (cloud() != null) return null
                    val language = (pack as? SpeechPack.Download)?.language ?: (pack as SpeechPack.Downloading).language
                    if (pack is SpeechPack.Download && !asked) {
                        asked = true
                        packs.fetch(language)
                    }
                    trouble.value = "Fetching the speech pack for ${nameOf(language)}. Subtitles start by themselves once the phone has it"
                }
                SpeechPack.None -> {
                    if (cloud() != null) return null
                    trouble.value = "This phone cannot recognise ${nameOf(wanted)} on its own. Add an OpenAI key in Voice settings for subtitles"
                }
            }
            delay(PACK_CHECK_MS)
        }
    }

    private fun nameOf(language: String): String = Locale.forLanguageTag(language).displayName.ifBlank { language }

    private fun streamRequest(read: ParcelFileDescriptor, language: String) = speechRequest(language)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, read)
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
        .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SPEECH_RATE)

    private inner class Listener(private val done: CompletableDeferred<Int?>) : RecognitionListener {
        /** Whether the recogniser said anything at all, since one that failed to start may stay silent. */
        @Volatile
        var answered = false

        override fun onPartialResults(partialResults: Bundle) {
            answered = true
            best(partialResults)?.let { board.partial(it, System.currentTimeMillis()) }
        }

        override fun onResults(results: Bundle) {
            answered = true
            best(results)?.let { board.final(it, System.currentTimeMillis()) }
            trouble.value = null
            done.complete(null)
        }

        override fun onError(error: Int) {
            answered = true
            done.complete(error)
        }

        private fun best(bundle: Bundle): String? =
            bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }

        override fun onReadyForSpeech(params: Bundle?) {
            answered = true
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    /** A few seconds at a time to the cloud recogniser, each piece shown once it is back. */
    private suspend fun inPieces(): Unit = coroutineScope {
        val piece = java.io.ByteArrayOutputStream()
        val framesPerPiece = PIECE_MS / FRAME_MS
        var frames = 0
        capture.frames.collect { frame ->
            piece.write(toSpeechAudio(frame, FRAME_BYTES))
            if (++frames < framesPerPiece) return@collect
            val speech = piece.toByteArray()
            piece.reset()
            frames = 0
            val stt = cloud() ?: return@collect
            launch {
                try {
                    val heard = stt.transcribe(flowOf(wav(speech)), AudioFormat.WAV).last()
                    if (heard.text.isNotBlank()) board.final(heard.text, System.currentTimeMillis())
                    trouble.value = null
                } catch (e: ProviderException) {
                    trouble.value = e.message
                } catch (_: NoSuchElementException) {
                }
            }
        }
    }

    private companion object {
        const val HOLDER = "captions"
        const val REFRESH_MS = 250L
        const val RETRY_MS = 5_000L
        const val PIECE_MS = 4_000
        const val MAX_FAILURES = 3
        const val ANSWER_MS = 10_000L
        const val PACK_CHECK_MS = 20_000L
        const val TAG = "Cathode"
        val QUIET_ERRORS = setOf(SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        val LANGUAGE_ERRORS = setOf(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
    }
}
