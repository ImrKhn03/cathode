package io.github.imrkhn03.cathode.stick.core

/** Where a player is: the track it names, and how far into it. */
data class Spot(val track: String?, val positionMs: Long)

/**
 * Players answer "previous" by going back to the start of the song when it is more than a few seconds in. True
 * when that is what happened between [before] and [after], so the song before it is still one press away.
 */
fun onlyRewound(before: Spot, after: Spot): Boolean =
    before.track != null && before.track == after.track && after.positionMs < before.positionMs
