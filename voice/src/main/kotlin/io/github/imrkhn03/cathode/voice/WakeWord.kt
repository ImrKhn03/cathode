package io.github.imrkhn03.cathode.voice

sealed interface WakeEvent {
    /** The wake phrase was just heard, so the listening indicator should come on. */
    data object Woke : WakeEvent

    /** The utterance ended. [text] is what followed the wake phrase and is empty when nothing did. */
    data class Command(val text: String) : WakeEvent
}

/**
 * Follows one microphone's transcripts and reports "hey Cathode" once per utterance. It holds no audio
 * and calls nothing, so wake-word detection stays on the device.
 */
data class WakeWordMatcher(private val awake: Boolean = false) {
    /** The matcher to use for the next transcript, and what to do about this one. */
    fun accept(transcript: Transcript): Pair<WakeWordMatcher, WakeEvent?> {
        val command = commandAfterWakeWord(transcript.text)
        return when (transcript) {
            is Transcript.Final -> WakeWordMatcher() to command?.let { WakeEvent.Command(it) }
            is Transcript.Partial -> when {
                command != null && !awake -> WakeWordMatcher(awake = true) to WakeEvent.Woke
                else -> this to null
            }
        }
    }
}

/**
 * The words after "hey Cathode", or null when the phrase was not said. Recognisers rarely know the word,
 * so near misses such as "hey cathod", "a cathode", "hey kathode" and "hey cath ode" count.
 */
fun commandAfterWakeWord(text: String): String? {
    val words = WORD.findAll(text).toList()
    for (at in words.indices) {
        if (words[at].value.letters() !in GREETINGS) continue
        val nameEnd = when {
            words.getOrNull(at + 1).isNear(maxEdits = 2) -> at + 1
            words.getOrNull(at + 1).joinedWith(words.getOrNull(at + 2)).isNear(maxEdits = 1) -> at + 2
            else -> continue
        }
        return text.substring(words[nameEnd].range.last + 1).trimStart(' ', ',', '.', '!', '?', ':', ';', '-').trim()
    }
    return null
}

private fun MatchResult?.isNear(maxEdits: Int): Boolean = this?.value?.letters().isNear(maxEdits)

private fun MatchResult?.joinedWith(next: MatchResult?): String? =
    if (this == null || next == null) null else value.letters() + next.value.letters()

private fun String?.isNear(maxEdits: Int): Boolean =
    this != null && length >= MIN_NAME_LENGTH && edits(this, NAME) <= maxEdits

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
private const val NAME = "cathode"
private const val MIN_NAME_LENGTH = 5
