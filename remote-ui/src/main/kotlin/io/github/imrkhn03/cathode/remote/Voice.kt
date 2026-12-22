package io.github.imrkhn03.cathode.remote

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.remote.client.VoiceAnswer
import io.github.imrkhn03.cathode.remote.client.VoiceStep
import io.github.imrkhn03.cathode.remote.client.voiceAnswer
import io.github.imrkhn03.cathode.remote.client.voiceStep
import kotlinx.coroutines.launch

/** The phone's own speech recognition, one request at a time. Made and used on the main thread. */
private class Dictation(
    context: Context,
    private val onWords: (text: String, final: Boolean) -> Unit,
    private val onStopped: (problem: String?) -> Unit,
) {
    private val recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
        setRecognitionListener(
            object : RecognitionListener {
                override fun onPartialResults(partial: Bundle) = words(partial)?.let { onWords(it, false) } ?: Unit

                override fun onResults(results: Bundle) {
                    words(results)?.let { onWords(it, true) }
                    onStopped(null)
                }

                override fun onError(error: Int) = onStopped(
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I did not catch that"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "The microphone is not allowed for this app"
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs the internet on this phone"
                        else -> "Speech recognition is not working on this phone. Type the request instead."
                    },
                )

                override fun onReadyForSpeech(params: Bundle?) = Unit

                override fun onBeginningOfSpeech() = Unit

                override fun onRmsChanged(rmsdB: Float) = Unit

                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() = Unit

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            },
        )
    }

    fun start() = recognizer.startListening(
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true),
    )

    fun stop() = recognizer.stopListening()

    fun close() = recognizer.destroy()

    private fun words(bundle: Bundle): String? =
        bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
}

/** Ask the TV for something, by voice through this phone's microphone or by typing. */
@Composable
internal fun VoiceSheet(tv: Tv) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val canDictate = remember { SpeechRecognizer.isRecognitionAvailable(context) }
    var listening by remember { mutableStateOf(false) }
    var heard by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var typed by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf<String?>(null) }
    var answer by remember { mutableStateOf<VoiceAnswer?>(null) }

    fun ask(request: String) {
        val text = request.trim()
        if (text.isEmpty() || busy) return
        busy = true
        answer = null
        working = "Thinking…"
        scope.launch {
            val reply = tv.call("voice", "say", "text" to text, timeoutMs = REQUEST_TIMEOUT_MS)
            reply?.let(::voiceAnswer)?.let { answer = it }
            working = null
            busy = false
        }
    }

    val dictation = remember {
        if (!canDictate) {
            null
        } else {
            Dictation(
                context,
                onWords = { text, final ->
                    heard = text
                    if (final) ask(text)
                },
                onStopped = {
                    listening = false
                    problem = it
                },
            )
        }
    }
    DisposableEffect(dictation) { onDispose { dictation?.close() } }

    fun listen() {
        heard = ""
        problem = null
        listening = true
        dictation?.start()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listen() else problem = "Allow the microphone to talk to the TV, or type the request"
    }

    LaunchedEffect(tv) {
        tv.controller.featureEvents.collect { event ->
            if (event.feature != "voice" || !busy) return@collect
            when (val step = voiceStep(event.data)) {
                VoiceStep.Thinking -> working = "Thinking…"
                is VoiceStep.Working -> working = step.on.replace('_', ' ').replaceFirstChar { it.uppercase() }.ifBlank { "Working…" }
                is VoiceStep.Done -> answer = step.answer
                is VoiceStep.Heard, VoiceStep.Cancelled, null -> Unit
            }
        }
    }

    Column(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 28.dp).imePadding(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            when {
                listening && heard.isEmpty() -> "Listening…"
                heard.isNotEmpty() -> "“$heard”"
                else -> "Ask for a film, an app, a setting, or anything about what is on"
            },
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            color = if (heard.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
        if (dictation != null) {
            PressKey(
                name = if (listening) "Stop listening" else "Talk",
                onPress = {
                    when {
                        listening -> dictation.stop()
                        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> listen()
                        else -> permission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                size = 88.dp,
                color = if (listening) CathodeColors.Phosphor else CathodeColors.DeepPhosphor,
            ) { GlyphIcon(Glyph.MIC, Modifier.size(34.dp)) }
        }
        problem?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center) }
        OutlinedTextField(
            value = typed,
            onValueChange = { typed = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            enabled = !busy,
            placeholder = { Text("Or type it") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(
                onSend = {
                    heard = typed.trim()
                    ask(typed)
                    typed = ""
                },
            ),
        )
        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(working ?: "Working…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { scope.launch { tv.read("voice", "cancel") } }) { Text("Stop") }
            }
        }
        answer?.let { shown ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(shown.title, style = MaterialTheme.typography.titleMedium, color = if (shown.error) MaterialTheme.colorScheme.error else CathodeColors.Phosphor)
                if (shown.body.isNotBlank()) Text(shown.body)
            }
        }
    }
}

private const val REQUEST_TIMEOUT_MS = 180_000L
