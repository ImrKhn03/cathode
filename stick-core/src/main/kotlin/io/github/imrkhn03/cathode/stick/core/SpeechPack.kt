package io.github.imrkhn03.cathode.stick.core

/** What to do about the speech pack the phone's own recogniser needs before it can write subtitles. */
sealed interface SpeechPack {
    data class Use(val language: String) : SpeechPack

    /** The phone is already fetching it. */
    data class Downloading(val language: String) : SpeechPack

    /** It can be fetched, and has to be asked for. */
    data class Download(val language: String) : SpeechPack

    data object None : SpeechPack
}

/**
 * Picks the pack for [wanted], a language tag such as `en-IN`. The exact language is best, and another region
 * of the same language is close enough to understand speech, so it is used rather than waiting for a download.
 */
fun speechPack(wanted: String, installed: List<String>, pending: List<String>, downloadable: List<String>): SpeechPack {
    fun closest(among: List<String>): String? =
        among.firstOrNull { it.equals(wanted, ignoreCase = true) } ?: among.firstOrNull { languageOf(it) == languageOf(wanted) }
    closest(installed)?.let { return SpeechPack.Use(it) }
    closest(pending)?.let { return SpeechPack.Downloading(it) }
    closest(downloadable)?.let { return SpeechPack.Download(it) }
    return SpeechPack.None
}

private fun languageOf(tag: String): String = tag.substringBefore('-').substringBefore('_').lowercase()
