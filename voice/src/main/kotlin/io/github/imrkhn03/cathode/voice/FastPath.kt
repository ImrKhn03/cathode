package io.github.imrkhn03.cathode.voice

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.PowerAction
import io.github.imrkhn03.cathode.protocol.RemoteKey

enum class Direction { UP, DOWN, LEFT, RIGHT }

sealed interface VoiceIntent {
    data object Pause : VoiceIntent
    data object Play : VoiceIntent
    data class VolumeStep(val up: Boolean) : VoiceIntent
    data class SetVolume(val percent: Int) : VoiceIntent
    data class Mute(val muted: Boolean) : VoiceIntent
    data class OpenApp(val name: String) : VoiceIntent
    data object Back : VoiceIntent
    data object Home : VoiceIntent
    data class PowerOff(val afterMinutes: Int = 0) : VoiceIntent
    data class SeekBy(val deltaMs: Long) : VoiceIntent
    data object Next : VoiceIntent
    data object Previous : VoiceIntent
    data class Scroll(val direction: Direction) : VoiceIntent
    data object Select : VoiceIntent

    /** [index] counts from 1, as spoken. */
    data class SelectItem(val index: Int) : VoiceIntent
    data class Search(val query: String, val app: String? = null) : VoiceIntent
    data class NightMode(val on: Boolean) : VoiceIntent
}

/**
 * The remote command that does exactly this, when there is one. Pause, play and mute have none because
 * PLAY_PAUSE and MUTE toggle, so saying "pause" twice would start playback again.
 */
fun VoiceIntent.toCommand(): Command? = when (this) {
    is VoiceIntent.VolumeStep -> Command.Key(if (up) RemoteKey.VOLUME_UP else RemoteKey.VOLUME_DOWN)
    VoiceIntent.Back -> Command.Key(RemoteKey.BACK)
    VoiceIntent.Home -> Command.Key(RemoteKey.HOME)
    VoiceIntent.Next -> Command.Key(RemoteKey.NEXT)
    VoiceIntent.Previous -> Command.Key(RemoteKey.PREVIOUS)
    VoiceIntent.Select -> Command.Key(RemoteKey.OK)
    is VoiceIntent.SeekBy -> Command.SeekBy(deltaMs)
    is VoiceIntent.PowerOff -> if (afterMinutes == 0) Command.Power(PowerAction.STANDBY) else null
    VoiceIntent.Pause,
    VoiceIntent.Play,
    is VoiceIntent.Mute,
    is VoiceIntent.SetVolume,
    is VoiceIntent.OpenApp,
    is VoiceIntent.Scroll,
    is VoiceIntent.SelectItem,
    is VoiceIntent.Search,
    is VoiceIntent.NightMode,
    -> null
}

/**
 * Null when the transcript is not a fast-path command and needs the assistant. [appNames] are the
 * installed apps' labels: with them "search for X on Y" only splits when Y is one of them.
 */
fun parseFastPath(transcript: String, appNames: Collection<String> = emptyList()): VoiceIntent? {
    val text = tidy(transcript)
    if (text.isEmpty()) return null
    return RULES.firstNotNullOfOrNull { rule -> rule.pattern.matchEntire(text)?.let { rule.intent(it, appNames) } }
}

internal fun parseNumber(words: String): Int? {
    val text = words.trim().lowercase()
    text.toIntOrNull()?.let { return it }
    val tokens = text.split(' ', '-').filter { it.isNotEmpty() && it != "and" }
    if (tokens.isEmpty()) return null
    return tokens.fold(0) { total, token ->
        when {
            token == "hundred" -> maxOf(total, 1) * 100
            token in SMALL_NUMBERS -> total + SMALL_NUMBERS.getValue(token)
            else -> return null
        }
    }
}

private class Rule(pattern: String, val intent: (MatchResult, Collection<String>) -> VoiceIntent?) {
    val pattern = Regex(pattern, RegexOption.IGNORE_CASE)
}

private fun rule(pattern: String, intent: VoiceIntent) = Rule(pattern) { _, _ -> intent }

private fun rule(pattern: String, intent: (MatchResult) -> VoiceIntent?) = Rule(pattern) { match, _ -> intent(match) }

private fun tidy(transcript: String): String =
    transcript.replace(',', ' ')
        .trim()
        .trimEnd('.', '!', '?', ' ')
        .replace(SPACES, " ")
        .replace(POLITE_START, "")
        .replace(POLITE_END, "")
        .trim()

private val SPACES = Regex("\\s+")
private val POLITE_START = Regex("^(?:please |(?:can|could|would|will) you (?:please )?)+", RegexOption.IGNORE_CASE)
private val POLITE_END = Regex("(?: please| for me| now)+$", RegexOption.IGNORE_CASE)

private val SMALL_NUMBERS = mapOf(
    "zero" to 0, "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
    "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12,
    "thirteen" to 13, "fourteen" to 14, "fifteen" to 15, "sixteen" to 16, "seventeen" to 17,
    "eighteen" to 18, "nineteen" to 19, "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50,
    "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90,
)

private val ORDINALS = mapOf(
    "first" to 1, "second" to 2, "third" to 3, "fourth" to 4, "fifth" to 5,
    "sixth" to 6, "seventh" to 7, "eighth" to 8, "ninth" to 9, "tenth" to 10,
)

private val NUMBER_WORD = (SMALL_NUMBERS.keys + "hundred" + "and").sortedByDescending { it.length }.joinToString("|", "(?:", ")")
private val NUMBER = "(?:\\d+|$NUMBER_WORD(?:[ -]$NUMBER_WORD)*)"
private const val TIME_UNIT = "(?:seconds?|secs?|minutes?|mins?|hours?|hrs?)"
private val DURATION = "(?:(?:half an?|$NUMBER) ?$TIME_UNIT(?: and | )?)+"
private val DURATION_PART = Regex("(half an?|$NUMBER) ?(sec|min|hour|hr)[a-z]*", RegexOption.IGNORE_CASE)
private val ORDINAL = "(?:${ORDINALS.keys.joinToString("|")}|\\d+(?:st|nd|rd|th))"

private const val A_BIT = "(?: a (?:bit|little))?"
private const val WATCHED = "(?:video|movie|film|show|music|song|playback)"
private const val VOLUME_HI = "(?:awaaz|awaz|aawaz|aawaaz|volume|sound)"
private const val MEDIA_HI = "(?:ise|isse|yeh|video|gaana|gana|movie|film)"
private const val CHOOSE = "(?:(?:select|choose|pick|open|play|click(?: on)?|go to) )?"
private const val POWER_OFF =
    "(?:turn off|turn (?:it|the tv|the screen) off|turn off (?:the )?(?:tv|television|screen)|" +
        "switch off(?: the (?:tv|screen))?|switch (?:it|the tv) off|power off|power down|shut down|shut it down|" +
        "tv off|go to sleep|sleep)"

private const val DEFAULT_SEEK_MS = 10_000L
private const val MAX_DELAY_MINUTES = 24 * 60
private const val MAX_ITEM_INDEX = 50
private const val MAX_APP_WORDS = 4
private const val MAX_GUESSED_APP_WORDS = 3

private val RULES = listOf(
    rule("(?:go back|go backwards?|rewind|skip back(?:wards?)?|jump back(?:wards?)?|back(?:wards?)?)(?: by)? ($DURATION)") { m ->
        durationMs(m.groupValues[1])?.let { VoiceIntent.SeekBy(-it) }
    },
    rule(
        "(?:skip ahead|skip forwards?|skip|fast forward|go forwards?|go ahead|jump ahead|jump forwards?|forwards?)" +
            "(?: by)? ($DURATION)",
    ) { m -> durationMs(m.groupValues[1])?.let { VoiceIntent.SeekBy(it) } },
    rule("(?:rewind|skip back(?:wards?)?|jump back(?:wards?)?)$A_BIT", VoiceIntent.SeekBy(-DEFAULT_SEEK_MS)),
    rule("(?:fast forward|skip ahead|skip forwards?|jump ahead|jump forwards?)$A_BIT", VoiceIntent.SeekBy(DEFAULT_SEEK_MS)),

    rule("(?:pause|stop|hold)(?: it| this| that| (?:the )?(?:$WATCHED|tv))?", VoiceIntent.Pause),
    rule("(?:$MEDIA_HI )?(?:roko|ruko|rok do|pause karo|pause kar do)", VoiceIntent.Pause),
    rule("(?:video|gaana|gana|movie|film) band kar(?:o| do)", VoiceIntent.Pause),
    rule("(?:play|resume|continue|unpause|keep playing)(?: it| this| that| playing| watching| playback| the $WATCHED)?", VoiceIntent.Play),
    rule("(?:$MEDIA_HI )?(?:chalao|chala do|chalu karo|chalu kar do|play karo|play kar do|shuru karo)", VoiceIntent.Play),

    rule("(?:mute|silence)(?: it| (?:the )?(?:tv|sound|volume|audio))?", VoiceIntent.Mute(true)),
    rule("(?:$VOLUME_HI band kar(?:o| do)|mute kar(?:o| do)|chup)", VoiceIntent.Mute(true)),
    rule("unmute(?: it| (?:the )?(?:tv|sound|volume|audio))?", VoiceIntent.Mute(false)),
    rule("(?:unmute kar(?:o| do)|$VOLUME_HI (?:chalu|wapas) kar(?:o| do))", VoiceIntent.Mute(false)),

    rule("(?:set |turn |put |make )?(?:the )?volume (?:to |at )?($NUMBER)(?: ?percent| ?%)?") { m ->
        parseNumber(m.groupValues[1])?.takeIf { it in 0..100 }?.let { VoiceIntent.SetVolume(it) }
    },
    rule(
        "(?:(?:turn |put )?(?:the )?volume up|turn up (?:the )?volume|turn (?:it|the (?:tv|sound)) up|" +
            "(?:increase|raise) (?:the )?volume|louder|make it louder|volume higher)$A_BIT",
        VoiceIntent.VolumeStep(up = true),
    ),
    rule(
        "(?:(?:turn |put )?(?:the )?volume down|turn down (?:the )?volume|turn (?:it|the (?:tv|sound)) down|" +
            "(?:decrease|lower|reduce) (?:the )?volume|quieter|softer|make it quieter|volume lower)$A_BIT",
        VoiceIntent.VolumeStep(up = false),
    ),
    rule("$VOLUME_HI (?:badhao|badha do|badhado|tez karo|tez kar do|zyada karo|upar karo)", VoiceIntent.VolumeStep(up = true)),
    rule(
        "$VOLUME_HI (?:kam karo|kam kar do|ghatao|ghata do|dheere karo|dheemi karo|dheema karo|neeche karo)",
        VoiceIntent.VolumeStep(up = false),
    ),

    rule("$POWER_OFF(?: (?:in|after) ($DURATION))?") { m -> powerOff(m.groupValues[1]) },
    rule("(?:set (?:a |the )?)?sleep timer(?: for| to| of)? ($DURATION)") { m ->
        powerOff(m.groupValues[1])?.takeIf { it.afterMinutes > 0 }
    },
    rule("(?:(?:tv|ise|isse|yeh) )?band kar(?:o| do)|tv band", VoiceIntent.PowerOff()),

    rule("(?:next|skip)(?: one| it| this| this one| (?:the |this )?(?:episode|song|track|video))?", VoiceIntent.Next),
    rule("(?:play |go to )?(?:the )?next (?:episode|song|track|video|one)", VoiceIntent.Next),
    rule("agla(?: gaana| gana| episode| video)?|next kar(?:o| do)", VoiceIntent.Next),
    rule("(?:play |go to )?(?:the )?previous(?: one| episode| song| track| video)?", VoiceIntent.Previous),
    rule("pichla(?: gaana| gana| episode| video)?|previous kar(?:o| do)", VoiceIntent.Previous),

    rule("back|go back|go backwards?|return|previous screen|go to the previous screen", VoiceIntent.Back),
    rule("wapas|wapas jao|peeche|peeche jao|back jao", VoiceIntent.Back),
    rule("home|go home|home screen|go to (?:the )?home(?: screen)?|take me home", VoiceIntent.Home),
    rule("home jao|home pe jao|ghar jao", VoiceIntent.Home),

    rule("(?:scroll|page) (up|down|left|right)(?: a (?:bit|little)| more)?") { m ->
        VoiceIntent.Scroll(Direction.valueOf(m.groupValues[1].uppercase()))
    },

    rule("$CHOOSE(?:the )?($ORDINAL)(?: (?:one|item|result|option|video|show|movie|tile|card))?") { m ->
        item(ordinal(m.groupValues[1]))
    },
    rule("$CHOOSE(?:number|option) ($NUMBER)") { m -> item(parseNumber(m.groupValues[1])) },
    rule("select(?: it| this| that)?|press (?:ok|okay|select|enter)|click(?: it| this)?", VoiceIntent.Select),

    rule("(?:turn |switch |put )?night mode (on|off)") { m -> VoiceIntent.NightMode(m.groupValues[1].equals("on", ignoreCase = true)) },
    rule("(?:turn|switch|put) (on|off) (?:the )?night mode") { m -> VoiceIntent.NightMode(m.groupValues[1].equals("on", ignoreCase = true)) },
    rule("(enable|disable) (?:the )?night mode") { m -> VoiceIntent.NightMode(m.groupValues[1].equals("enable", ignoreCase = true)) },
    Rule("search(?: for)? (.+)") { m, apps -> search(m.groupValues[1], apps) },
    rule("(.+) (?:search karo|search kar do|dhundo|dhoondo|khojo)") { m -> VoiceIntent.Search(m.groupValues[1].trim()) },

    rule("(?:open|launch)(?: up)? (?:the )?(.+?)(?: app| application)?") { m -> openApp(m.groupValues[1], MAX_APP_WORDS) },
    rule("(.+?) (?:kholo|khol do|chalao|chala do|chalu karo|open karo|open kar do)") { m ->
        openApp(m.groupValues[1], MAX_GUESSED_APP_WORDS)
    },
)

private fun durationMs(text: String): Long? {
    val parts = DURATION_PART.findAll(text).toList()
    if (parts.isEmpty()) return null
    return parts.sumOf { part ->
        val amount = part.groupValues[1].lowercase()
        val unitMs = when (part.groupValues[2].lowercase()) {
            "sec" -> 1_000L
            "min" -> 60_000L
            else -> 3_600_000L
        }
        if (amount.startsWith("half")) unitMs / 2 else (parseNumber(amount) ?: return null) * unitMs
    }
}

private fun powerOff(delay: String): VoiceIntent.PowerOff? {
    if (delay.isEmpty()) return VoiceIntent.PowerOff()
    val ms = durationMs(delay) ?: return null
    val minutes = ms / 60_000
    return if (ms % 60_000 == 0L && minutes in 1..MAX_DELAY_MINUTES) VoiceIntent.PowerOff(minutes.toInt()) else null
}

private fun ordinal(word: String): Int? = ORDINALS[word.lowercase()] ?: word.takeWhile { it.isDigit() }.toIntOrNull()

private fun item(index: Int?): VoiceIntent.SelectItem? =
    index?.takeIf { it in 1..MAX_ITEM_INDEX }?.let { VoiceIntent.SelectItem(it) }

private val COMPOUND = Regex("\\b(?:and|then|aur|phir)\\b", RegexOption.IGNORE_CASE)
private val VAGUE_START = Regex("^(?:the|a|an|my|this|that)\\b", RegexOption.IGNORE_CASE)

private fun openApp(spoken: String, maxWords: Int): VoiceIntent.OpenApp? {
    val name = spoken.trim()
    val plausible = name.isNotEmpty() && name.split(' ').size <= maxWords && !COMPOUND.containsMatchIn(name)
    return if (plausible) VoiceIntent.OpenApp(name) else null
}

private fun search(spoken: String, appNames: Collection<String>): VoiceIntent.Search {
    val split = spoken.lastIndexOf(" on ", ignoreCase = true)
    val query = spoken.take(maxOf(split, 0)).trim()
    val app = spoken.drop(split + " on ".length).trim()
    val named = when {
        split <= 0 || query.isEmpty() || app.isEmpty() -> false
        appNames.isNotEmpty() -> appNames.any { it.equals(app, ignoreCase = true) }
        else -> app.split(' ').size <= MAX_GUESSED_APP_WORDS && !VAGUE_START.containsMatchIn(app)
    }
    return if (named) VoiceIntent.Search(query, app) else VoiceIntent.Search(spoken.trim())
}
