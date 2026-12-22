package io.github.imrkhn03.cathode.adapters

import io.github.imrkhn03.cathode.protocol.AppEntry

/** Three quarters of the letters must agree: "spotifi" finds Spotify, "maps" does not find Max. */
const val VOICE_MATCH_THRESHOLD = 0.75

/**
 * The installed package a spoken app name means, or null when nothing is close. Case, spacing and
 * punctuation are ignored. An exact hit on a label, catalogue name or alias wins over a near one.
 */
fun resolveSpokenApp(spoken: String, installed: List<AppEntry>, catalogue: Catalogue): String? {
    val heard = spokenKey(spoken)
    if (heard.isEmpty()) return null
    val scored = installed.map { app ->
        val adapter = catalogue.find(app.packageName)
        val names = listOfNotNull(app.label, adapter?.name) + adapter?.voiceAliases.orEmpty()
        app.packageName to names.maxOf { similarity(heard, spokenKey(it)) }
    }
    return scored.filter { it.second >= VOICE_MATCH_THRESHOLD }.maxByOrNull { it.second }?.first
}

private fun spokenKey(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

private fun similarity(a: String, b: String): Double {
    if (a.isEmpty() || b.isEmpty()) return 0.0
    return 1.0 - editDistance(a, b).toDouble() / maxOf(a.length, b.length)
}

private fun editDistance(a: String, b: String): Int {
    var previous = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val current = IntArray(b.length + 1)
        current[0] = i
        for (j in 1..b.length) {
            val substitution = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
            current[j] = minOf(substitution, previous[j] + 1, current[j - 1] + 1)
        }
        previous = current
    }
    return previous[b.length]
}
