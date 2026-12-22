package io.github.imrkhn03.cathode.stick.core

import java.net.URI
import java.net.URISyntaxException

const val SEEK_TAP_MS = 10_000L

/** How many times faster than real time a held seek key travels, by how long it has been down. */
fun holdSeekSpeed(heldMs: Long): Int = when {
    heldMs < 500 -> 0
    heldMs < 2_000 -> 20
    heldMs < 5_000 -> 60
    else -> 120
}

/** The distance a held seek key adds between two moments of the same hold. */
fun holdSeekMs(heldFromMs: Long, heldToMs: Long): Long =
    holdSeekSpeed(heldToMs) * (heldToMs - heldFromMs).coerceAtLeast(0)

fun seekTarget(positionMs: Long, deltaMs: Long, durationMs: Long?): Long {
    val moved = (positionMs + deltaMs).coerceAtLeast(0)
    return if (durationMs == null || durationMs <= 0) moved else moved.coerceAtMost(durationMs)
}

/** Where to pick a title up again, or null when it had barely started or was all but over. */
fun resumePoint(positionMs: Long, durationMs: Long?): Long? = when {
    positionMs < RESUME_AFTER_MS -> null
    durationMs != null && durationMs > 0 && durationMs - positionMs < RESUME_BEFORE_END_MS -> null
    else -> positionMs
}

fun formatPlayTime(millis: Long): String {
    val seconds = millis.coerceAtLeast(0) / 1_000
    val hours = seconds / 3_600
    val minutes = seconds % 3_600 / 60
    val rest = seconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, rest) else "%d:%02d".format(minutes, rest)
}

val PLAYBACK_SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

fun playbackSpeedWords(rate: Float): String {
    val hundredths = Math.round(rate * 100)
    val text = when {
        hundredths % 100 == 0 -> "${hundredths / 100}"
        hundredths % 10 == 0 -> "${hundredths / 100}.${hundredths % 100 / 10}"
        else -> "${hundredths / 100}.${"%02d".format(hundredths % 100)}"
    }
    return "$text×"
}

data class PixelShift(val x: Int, val y: Int)

/**
 * Where the idle screen sits at [step]: it walks the edge of a square [reach] units either side of centre,
 * one unit at a time, so no pixel shows the same thing for long.
 */
fun pixelShift(step: Long, reach: Int = PIXEL_SHIFT_REACH): PixelShift {
    if (reach <= 0) return PixelShift(0, 0)
    val side = reach * 2
    val along = step.mod(side * 4L).toInt()
    return when (along / side) {
        0 -> PixelShift(-reach + along, -reach)
        1 -> PixelShift(reach, -reach + along - side)
        2 -> PixelShift(reach - (along - side * 2), reach)
        else -> PixelShift(-reach, reach - (along - side * 3))
    }
}

data class RecentShot(val packageName: String, val atMs: Long)

class RecentsChange(val kept: List<RecentShot>, val evicted: List<String>)

/** The switcher's list after [packageName] was left at [atMs]: newest first, one card per app, at most [max]. */
fun recentsAfterLeaving(
    recents: List<RecentShot>,
    packageName: String,
    atMs: Long,
    max: Int = MAX_RECENT_APPS,
): RecentsChange {
    val ordered = (recents.filter { it.packageName != packageName } + RecentShot(packageName, atMs))
        .sortedByDescending { it.atMs }
    return RecentsChange(ordered.take(max), ordered.drop(max).map { it.packageName })
}

val SLEEP_PRESETS_MINUTES = listOf(15, 30, 45, 60, 90, 120)

fun sleepRemainingMs(endsAtMs: Long?, nowMs: Long): Long = if (endsAtMs == null) 0 else (endsAtMs - nowMs).coerceAtLeast(0)

fun sleepTimerWords(remainingMs: Long): String {
    if (remainingMs <= 0) return "Off"
    val minutes = wholeMinutes(remainingMs)
    return when {
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0 -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }
}

/** The preset one step [by] along from the timer as it stands, with Off before the shortest. Null is Off. */
fun sleepPresetAfter(remainingMs: Long, by: Int): Int? {
    val current = when {
        remainingMs <= 0 -> 0
        else -> {
            val minutes = wholeMinutes(remainingMs)
            val reached = SLEEP_PRESETS_MINUTES.indexOfFirst { it >= minutes }
            if (reached < 0) SLEEP_PRESETS_MINUTES.size else reached + 1
        }
    }
    val next = (current + by).coerceIn(0, SLEEP_PRESETS_MINUTES.size)
    return if (next == 0) null else SLEEP_PRESETS_MINUTES[next - 1]
}

private fun wholeMinutes(millis: Long): Int = ((millis + MINUTE_MS - 1) / MINUTE_MS).toInt()

/** A web app may only move between secure pages: no plain http, no files, no links that open other apps. */
fun webNavigationAllowed(url: String): Boolean {
    if (url == "about:blank") return true
    val parsed = try {
        URI(url.trim())
    } catch (_: URISyntaxException) {
        return false
    }
    return parsed.scheme.equals("https", ignoreCase = true) && !parsed.host.isNullOrBlank()
}

/**
 * The browser a TV-shaped site is told it runs in: this phone's own engine, described as a television
 * instead of a phone, because sites send their ten-foot pages only to browsers that are not mobile.
 */
fun tvUserAgent(webViewAgent: String): String {
    val android = ANDROID_VERSION.find(webViewAgent)?.groupValues?.get(1) ?: FALLBACK_ANDROID
    val chrome = CHROME_VERSION.find(webViewAgent)?.groupValues?.get(1) ?: FALLBACK_CHROME
    return "Mozilla/5.0 (Linux; Android $android; Cathode TV) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/$chrome Safari/537.36 SmartTV"
}

const val MAX_RECENT_APPS = 8
const val PIXEL_SHIFT_REACH = 4

private const val RESUME_AFTER_MS = 5_000L
private const val RESUME_BEFORE_END_MS = 10_000L
private const val MINUTE_MS = 60_000L
private const val FALLBACK_ANDROID = "14"
private const val FALLBACK_CHROME = "130.0.0.0"
private val ANDROID_VERSION = Regex("""Android ([0-9][0-9.]*)""")
private val CHROME_VERSION = Regex("""Chrome/([0-9][0-9.]*)""")
