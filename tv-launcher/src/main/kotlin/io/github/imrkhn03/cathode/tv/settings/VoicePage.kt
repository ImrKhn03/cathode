package io.github.imrkhn03.cathode.tv.settings

import io.github.imrkhn03.cathode.voice.AnthropicLlm
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.KeyName

/** The assistant's providers and keys, the TV microphone's wake word, and how many requests went out. */
@Composable
internal fun VoicePage(stick: StickRuntime) {
    val voice = stick.features.voice
    val keys = stick.features.keys
    val stored by keys.state.collectAsStateWithLifecycle()
    val wake by voice.wake.wake.collectAsStateWithLifecycle()
    val assistant by stick.assistant.name.collectAsStateWithLifecycle()
    val usage by voice.usage.usage.collectAsStateWithLifecycle()
    val chosen by voice.providers.settings.collectAsStateWithLifecycle()
    var anthropic by remember { mutableStateOf("") }
    var openAi by remember { mutableStateOf("") }
    var tmdb by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }

    Heading("Assistant")
    Fact("Thinking", voice.providers.llm?.id ?: "Not set up", tone = if (voice.providers.llm == null) CathodeColors.Amber else CathodeColors.Ivory)
    Fact("Listening", voice.providers.stt?.id ?: "The remote's own speech recognition")
    Fact("Reply voice", voice.providers.tts?.id ?: "Android's text to speech")
    val assistants = voice.providers.catalog.llm.map { it.id }
    if (assistants.size > 1) {
        ChoiceRow(
            "Assistant",
            assistants.map(::assistantName),
            assistants.indexOf(voice.providers.llm?.id).coerceAtLeast(0),
            detail = "Which of your keys answers requests",
        ) { voice.providers.choose(chosen.copy(llm = assistants[it])) }
    }
    Notice("Commands such as pause, volume, open an app and night mode work without an assistant.")

    fun save(name: KeyName, typed: String) {
        problem = if (typed.isBlank()) keys.clear(name).let { null } else keys.set(name, typed.trim())
    }

    Heading("Claude")
    Fact("Anthropic key", if (stored[KeyName.ANTHROPIC_KEY] != null) "Saved" else "None")
    TextEntryRow(anthropic, { anthropic = it }, "Anthropic API key", secret = true) {
        save(KeyName.ANTHROPIC_KEY, anthropic)
        anthropic = ""
    }
    NameEntry(stored[KeyName.ANTHROPIC_MODEL], "Model, ${AnthropicLlm.DEFAULT_MODEL} if left empty") { save(KeyName.ANTHROPIC_MODEL, it) }

    Heading("OpenAI or a compatible server")
    Fact("Key", if (stored[KeyName.OPENAI_KEY] != null) "Saved" else "None")
    TextEntryRow(openAi, { openAi = it }, "OpenAI API key", secret = true) {
        save(KeyName.OPENAI_KEY, openAi)
        openAi = ""
    }
    NameEntry(stored[KeyName.OPENAI_BASE_URL], "Server address, OpenAI's own if left empty", KeyboardType.Uri) { save(KeyName.OPENAI_BASE_URL, it) }
    NameEntry(stored[KeyName.OPENAI_LLM_MODEL], "Assistant model, such as gpt-5") { save(KeyName.OPENAI_LLM_MODEL, it) }
    NameEntry(stored[KeyName.OPENAI_STT_MODEL], "Listening model, for the TV's own microphone and subtitles") { save(KeyName.OPENAI_STT_MODEL, it) }
    NameEntry(stored[KeyName.OPENAI_TTS_MODEL], "Speaking model, to answer out loud") { save(KeyName.OPENAI_TTS_MODEL, it) }
    NameEntry(stored[KeyName.OPENAI_TTS_VOICE], "Speaking voice") { save(KeyName.OPENAI_TTS_VOICE, it) }
    Notice("Each part turns on once its model is named. A blank entry removes it.")

    Heading("Films and shows")
    Fact("TMDB key", if (stored[KeyName.TMDB_KEY] != null) "Saved" else "None", tone = if (stored[KeyName.TMDB_KEY] == null) CathodeColors.Amber else CathodeColors.Ivory)
    TextEntryRow(tmdb, { tmdb = it }, "TMDB key or read access token", secret = true) {
        save(KeyName.TMDB_KEY, tmdb)
        tmdb = ""
    }
    Notice("Searching for films and shows, the remote's second screen and where to watch all need a free key from themoviedb.org, under Settings, API.")
    Notice("Keys are sealed on this phone and sent only to their own provider.")
    problem?.let { Notice(it, CathodeColors.Amber) }

    Heading("Hey Cathode")
    ToggleRow(
        "Wake word",
        wake.enabled,
        detail = "The TV listens on its own microphones for \"Hey Cathode\". The words stay on the phone until it hears that",
    ) { voice.wake.setEnabled(it) }
    if (wake.enabled) {
        val names = listOfNotNull("Cathode", assistant).joinToString(" or ") { "\"Hey $it\"" }
        wake.problem?.let { Notice(it, CathodeColors.Amber) }
            ?: Notice(if (wake.listening) "Listening now" else "Waiting for $names", CathodeColors.Phosphor)
        assistant?.let { Notice("\"Hey $it\" opens $it on the TV, which then listens for itself.") }
    }

    Heading("Usage")
    if (usage.requests.isEmpty()) Notice("No requests sent yet.")
    for ((provider, count) in usage.requests.entries.sortedByDescending { it.value }) {
        Fact(provider, "$count ${if (count == 1L) "request" else "requests"}")
    }
}

/** A plain setting kept beside the keys, such as a model's name. Done saves it; empty removes it. */
@Composable
private fun NameEntry(saved: String?, hint: String, keyboard: KeyboardType = KeyboardType.Text, onDone: (String) -> Unit) {
    var typed by remember(saved) { mutableStateOf(saved.orEmpty()) }
    TextEntryRow(typed, { typed = it }, hint, keyboard = keyboard) { onDone(typed) }
}

private fun assistantName(id: String): String = when (id) {
    "anthropic" -> "Claude"
    "openai" -> "OpenAI"
    else -> id
}
