package io.github.imrkhn03.cathode.stick.listen

import android.content.Context
import android.content.Intent
import android.os.Build
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import io.github.imrkhn03.cathode.stick.core.SpeechPack
import io.github.imrkhn03.cathode.stick.core.speechPack
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The speech packs the phone's own recogniser holds: which one to listen with, and fetching one that is missing. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class SpeechPacks(private val context: Context) {
    /** A recogniser that does not say what it has is simply tried with [wanted]. */
    suspend fun find(wanted: String): SpeechPack {
        val support = support(wanted) ?: return SpeechPack.Use(wanted)
        return speechPack(wanted, support.installedOnDeviceLanguages, support.pendingOnDeviceLanguages, support.supportedOnDeviceLanguages)
    }

    /**
     * Asks Android to download [language], which it does in the background. The request travels once the
     * recogniser has reached its service, so the recogniser is kept a while: destroyed at once, it drops it.
     */
    suspend fun fetch(language: String) = withContext(Dispatchers.Main) {
        val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        try {
            recognizer.triggerModelDownload(speechRequest(language))
            delay(REQUEST_TRAVEL_MS)
        } finally {
            recognizer.destroy()
        }
    }

    private suspend fun support(language: String): RecognitionSupport? = withContext(Dispatchers.Main) {
        val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        try {
            withTimeoutOrNull(SUPPORT_MS) {
                suspendCancellableCoroutine { waiting ->
                    recognizer.checkRecognitionSupport(
                        speechRequest(language),
                        context.mainExecutor,
                        object : RecognitionSupportCallback {
                            override fun onSupportResult(support: RecognitionSupport) {
                                if (waiting.isActive) waiting.resume(support)
                            }

                            override fun onError(error: Int) {
                                if (waiting.isActive) waiting.resume(null)
                            }
                        },
                    )
                }
            }
        } finally {
            recognizer.destroy()
        }
    }

    private companion object {
        const val SUPPORT_MS = 5_000L
        const val REQUEST_TRAVEL_MS = 3_000L
    }
}

internal fun speechRequest(language: String): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
