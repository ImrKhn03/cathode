package io.github.imrkhn03.cathode.remote.client

import io.github.imrkhn03.cathode.protocol.NowPlaying

/**
 * Where playback has reached [nowMs], given a reading that arrived at [receivedAtMs]. The TV only
 * reports when something changes, so the position in between is worked out from the speed.
 */
fun NowPlaying.positionAt(receivedAtMs: Long, nowMs: Long): Long {
    val elapsed = (nowMs - receivedAtMs).coerceAtLeast(0)
    val reached = if (playing) positionMs + (elapsed * speed).toLong() else positionMs
    val end = durationMs?.takeIf { it > 0 } ?: Long.MAX_VALUE
    return reached.coerceIn(0, end)
}

/** The line being sung at [positionMs] among lines starting at [timesMs] in order, or -1 before the first. */
fun lyricIndexAt(timesMs: List<Long>, positionMs: Long): Int {
    var low = 0
    var high = timesMs.size - 1
    var found = -1
    while (low <= high) {
        val middle = (low + high) ushr 1
        if (timesMs[middle] <= positionMs) {
            found = middle
            low = middle + 1
        } else {
            high = middle - 1
        }
    }
    return found
}

/** A position as the clock a player shows: 4:07, or 1:02:09 once there are hours. */
fun clockText(positionMs: Long): String {
    val seconds = positionMs.coerceAtLeast(0) / 1000
    val hours = seconds / 3600
    val minutes = seconds % 3600 / 60
    val rest = seconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, rest) else "%d:%02d".format(minutes, rest)
}

enum class FrameOutcome { CHANGED, SAME, FAILED }

/**
 * Paces requests for the TV's picture: four a second while it is changing, easing to two a second
 * while it sits still, and backing off from one second to eight while the TV does not answer.
 */
class PreviewPacer(
    private val fastMs: Long = 250,
    private val slowMs: Long = 500,
    private val retryMs: Long = 1_000,
    private val maxRetryMs: Long = 8_000,
    private val minGapMs: Long = 50,
) {
    private var intervalMs = fastMs
    private var failures = 0

    /** How long to wait before the next request, after one that took [tookMs]. */
    fun delayAfter(outcome: FrameOutcome, tookMs: Long): Long {
        when (outcome) {
            FrameOutcome.FAILED -> {
                failures++
                intervalMs = fastMs
                return (retryMs shl (failures - 1).coerceAtMost(MAX_SHIFT)).coerceAtMost(maxRetryMs)
            }
            FrameOutcome.CHANGED -> intervalMs = fastMs
            FrameOutcome.SAME -> intervalMs = (intervalMs + EASE_MS).coerceAtMost(slowMs)
        }
        failures = 0
        return (intervalMs - tookMs).coerceAtLeast(minGapMs)
    }

    /** The viewer touched the picture, so it is about to change. */
    fun touched() {
        intervalMs = fastMs
    }

    private companion object {
        const val EASE_MS = 50L
        const val MAX_SHIFT = 16
    }
}
