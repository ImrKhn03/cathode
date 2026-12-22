package io.github.imrkhn03.cathode.vision

/** Both eyes closed, from the face model's blink scores, which run from 0 for open to 1 for shut. */
fun eyesClosed(leftBlink: Float, rightBlink: Float, threshold: Float = 0.55f): Boolean = minOf(leftBlink, rightBlink) >= threshold

/**
 * Notices someone dozing off: eyes closed for [closedForMs] with only blinks of opening in between. It
 * reports once per doze; eyes open for [openForMs] start a new watch, and so does losing the face for
 * [lostForMs], since someone who turned away is not asleep in front of the TV.
 */
class DozeWatch(
    private val closedForMs: Long = 2 * 60_000,
    private val openForMs: Long = 3_000,
    private val lostForMs: Long = 30_000,
) {
    private var closedSince: Long? = null
    private var openSince: Long? = null
    private var lastFace: Long? = null
    private var reported = false

    /** [closed] is null when no face was seen. True once, when the doze is noticed. */
    fun see(timeMs: Long, closed: Boolean?): Boolean {
        when (closed) {
            null -> {
                val last = lastFace
                if (last != null && timeMs - last >= lostForMs) reset()
                return false
            }
            true -> {
                lastFace = timeMs
                openSince = null
                val since = closedSince ?: timeMs.also { closedSince = it }
                if (reported || timeMs - since < closedForMs) return false
                reported = true
                return true
            }
            false -> {
                lastFace = timeMs
                val since = openSince ?: timeMs.also { openSince = it }
                if (timeMs - since >= openForMs) {
                    closedSince = null
                    reported = false
                }
                return false
            }
        }
    }

    private fun reset() {
        closedSince = null
        openSince = null
        lastFace = null
        reported = false
    }
}
