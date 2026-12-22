package io.github.imrkhn03.cathode.stick.media

/** Extras the built-in player reads beside the address it plays. */
object PlayerIntents {
    /** Names the title for resuming when its address changes from one play to the next, as put.io's do. */
    const val KEY = "io.github.imrkhn03.cathode.extra.RESUME_KEY"

    /** Where to start, in milliseconds, when the source keeps its own place, as put.io does. */
    const val START_MS = "io.github.imrkhn03.cathode.extra.START_MS"
}
