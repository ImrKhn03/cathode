package io.github.imrkhn03.cathode.voice

sealed interface WakeEvent {
    /** The wake phrase was just heard, so the listening indicator should come on. */
    data object Woke : WakeEvent

    /** The request ended. [text] is what was asked and is empty when nothing was. */
    data class Command(val text: String) : WakeEvent

    /** The phone's own assistant was called by name. It does its own listening, so nothing is passed on. */
    data object Assistant : WakeEvent
}

/**
 * Follows one microphone's transcripts and reports "hey Cathode" once per utterance. The name said alone
 * waits for the request in the next utterance, as people pause after calling something. It holds no audio
 * and calls nothing, so wake-word detection stays on the device.
 */
data class WakeWordMatcher(
    private val awake: Boolean = false,
    private val assistant: String? = null,
    private val called: Boolean = false,
    private val waiting: Boolean = false,
) {
    /** The same matcher, answering to the phone's assistant by [name] too; null when the TV cannot show one. */
    fun withAssistant(name: String?): WakeWordMatcher = if (name == assistant) this else copy(assistant = name)

    /** The matcher to use for the next transcript, and what to do about this one. */
    fun accept(transcript: Transcript): Pair<WakeWordMatcher, WakeEvent?> {
        val command = commandAfterWakeWord(transcript.text)
        val calling = assistant != null && command == null &&
            wordsAfter(transcript.text, assistant.lowercase(), nameEdits = 1) != null
        val rested = WakeWordMatcher(assistant = assistant)
        return when {
            calling -> {
                val next = if (transcript is Transcript.Final) rested else copy(called = true)
                next to WakeEvent.Assistant.takeUnless { called }
            }
            transcript !is Transcript.Final -> if (command != null && !awake && !called && !waiting) copy(awake = true) to WakeEvent.Woke else this to null
            called -> rested to null
            command?.isBlank() == true -> copy(awake = false, waiting = true) to WakeEvent.Woke.takeUnless { awake || waiting }
            waiting -> rested to WakeEvent.Command(command ?: transcript.text.trim())
            command != null -> rested to WakeEvent.Command(command)
            else -> rested to null
        }
    }
}

/**
 * The words after "hey Cathode", or null when the phrase was not said. Recognisers rarely know the word,
 * so near misses such as "hey cathod", "a cathode", "hey kathode" and "hey cath ode" count.
 */
fun commandAfterWakeWord(text: String): String? = wordsAfter(text, NAME, nameEdits = 2)

/**
 * The two words that followed a clear greeting, for seeing what the recogniser wrote when someone called
 * the TV and it did not answer. Null when nobody greeted anything.
 */
fun heardAfterGreeting(text: String): String? {
    val words = WORD.findAll(text).map { it.value.letters() }.toList()
    val at = words.indexOfFirst { it in CLEAR_GREETINGS }
    return words.drop(at + 1).take(2).joinToString(" ").takeIf { at >= 0 && it.isNotBlank() }
}

/** The words after a greeting and [name], or null when they were not said. A name heard as two words must be closer. */
private fun wordsAfter(text: String, name: String, nameEdits: Int): String? {
    val words = WORD.findAll(text).toList()
    for (at in words.indices) {
        if (words[at].value.letters() !in GREETINGS) continue
        val nameEnd = when {
            words.getOrNull(at + 1)?.value?.letters().isNear(name, nameEdits) -> at + 1
            words.getOrNull(at + 1).joinedWith(words.getOrNull(at + 2)).isNear(name, nameEdits - 1) -> at + 2
            else -> continue
        }
        return text.substring(words[nameEnd].range.last + 1).trimStart(' ', ',', '.', '!', '?', ':', ';', '-').trim()
    }
    return null
}

private fun MatchResult?.joinedWith(next: MatchResult?): String? =
    if (this == null || next == null) null else value.letters() + next.value.letters()

private fun String?.isNear(name: String, maxEdits: Int): Boolean =
    this != null && length >= MIN_NAME_LENGTH && edits(this, name) <= maxEdits

private fun String.letters(): String = lowercase().filter { it.isLetter() }

private fun edits(a: String, b: String): Int {
    val row = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        var diagonal = row[0]
        row[0] = i
        for (j in 1..b.length) {
            val above = row[j]
            row[j] = minOf(row[j] + 1, row[j - 1] + 1, diagonal + if (a[i - 1] == b[j - 1]) 0 else 1)
            diagonal = above
        }
    }
    return row[b.length]
}

private val WORD = Regex("\\S+")
private val GREETINGS = setOf("hey", "hay", "hei", "hi", "he", "a", "eh", "ay", "aye", "ok", "okay")
private val CLEAR_GREETINGS = setOf("hey", "hay", "hei", "hi", "ok", "okay")
private const val NAME = "cathode"
private const val MIN_NAME_LENGTH = 5
