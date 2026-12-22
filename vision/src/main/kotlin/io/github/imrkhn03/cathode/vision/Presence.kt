package io.github.imrkhn03.cathode.vision

import kotlinx.serialization.Serializable

enum class RoomChange { EMPTIED, OCCUPIED }

/**
 * Whether anyone is in the room, from how many people the camera sees. A person must be seen for
 * [arriveAfterMs] to count, so one stray detection does not wake the TV, and the room must look empty for
 * [leaveAfterMs], so a moment behind the sofa does not pause the film. The first reading only sets the
 * starting state; changes after it are reported.
 */
class RoomWatch(private val arriveAfterMs: Long = 1_000, private val leaveAfterMs: Long = 10_000) {
    var occupied: Boolean? = null
        private set
    var emptySinceMs: Long? = null
        private set

    private var seenSince: Long? = null
    private var unseenSince: Long? = null

    fun see(timeMs: Long, people: Int): RoomChange? {
        if (people > 0) {
            unseenSince = null
            val since = seenSince ?: timeMs.also { seenSince = it }
            if (occupied != true && timeMs - since >= arriveAfterMs) return settle(true, timeMs)
        } else {
            seenSince = null
            val since = unseenSince ?: timeMs.also { unseenSince = it }
            if (occupied != false && timeMs - since >= leaveAfterMs) return settle(false, since)
        }
        return null
    }

    private fun settle(now: Boolean, atMs: Long): RoomChange? {
        val before = occupied
        occupied = now
        emptySinceMs = if (now) null else atMs
        return when {
            before == null -> null
            now -> RoomChange.OCCUPIED
            else -> RoomChange.EMPTIED
        }
    }
}

@Serializable
data class PresenceSettings(
    val pauseWhenAway: Boolean = true,
    /** How long the room stays empty before what plays is paused. */
    val pauseAfterEmptyMinutes: Int = 4,
    val resumeOnReturn: Boolean = true,
    /** Zero leaves the TV on however long the room is empty. */
    val standbyAfterEmptyMinutes: Int = 20,
    val wakeOnEntry: Boolean = true,
)

enum class PresenceAction { PAUSE, RESUME, STANDBY, WAKE }

/**
 * What the TV does as people come and go. It pauses once per absence, resumes only what it paused itself, and
 * only if they come back within [resumeWindowMs]; anything pressed in between, or a long absence, means the
 * film stays put.
 */
class PresencePolicy(private val resumeWindowMs: Long = 30 * MINUTE_MS) {
    private var pausedAtMs: Long? = null
    private var pausedThisAbsence = false
    private var playingSinceMs: Long? = null
    private var stoodBy = false

    /** Told what is playing on every look, so a pause the TV made stops standing once something plays again. */
    fun onPlaying(playing: Boolean, timeMs: Long) {
        if (!playing) {
            playingSinceMs = null
            return
        }
        pausedAtMs = null
        if (playingSinceMs == null) playingSinceMs = timeMs
    }

    fun onRoom(change: RoomChange, timeMs: Long, playing: Boolean, asleep: Boolean, settings: PresenceSettings): PresenceAction? =
        when (change) {
            RoomChange.EMPTIED -> {
                pausedThisAbsence = false
                null
            }
            RoomChange.OCCUPIED -> {
                stoodBy = false
                pausedThisAbsence = false
                val pausedAt = pausedAtMs
                pausedAtMs = null
                when {
                    asleep -> PresenceAction.WAKE.takeIf { settings.wakeOnEntry }
                    pausedAt != null && !playing && settings.resumeOnReturn && timeMs - pausedAt <= resumeWindowMs ->
                        PresenceAction.RESUME
                    else -> null
                }
            }
        }

    /**
     * Checked now and then while the room is empty: a pause once nobody has been there for the set time, then
     * standby after the longer one. Something started from another room gets the same wait from when it began.
     */
    fun onEmpty(emptySinceMs: Long, timeMs: Long, playing: Boolean, asleep: Boolean, settings: PresenceSettings): PresenceAction? {
        val unwatchedSince = maxOf(emptySinceMs, playingSinceMs ?: emptySinceMs)
        if (settings.pauseWhenAway && playing && !asleep && !pausedThisAbsence &&
            timeMs - unwatchedSince >= settings.pauseAfterEmptyMinutes * MINUTE_MS
        ) {
            pausedThisAbsence = true
            pausedAtMs = timeMs
            return PresenceAction.PAUSE
        }
        val minutes = settings.standbyAfterEmptyMinutes
        if (asleep || stoodBy || minutes <= 0 || timeMs - unwatchedSince < minutes * MINUTE_MS) return null
        stoodBy = true
        return PresenceAction.STANDBY
    }

    private companion object {
        const val MINUTE_MS = 60_000L
    }
}
