package io.github.imrkhn03.cathode.stick.features

import io.github.imrkhn03.cathode.automation.WallClock
import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.stick.core.ResumeEntry
import io.github.imrkhn03.cathode.stick.core.decodeResumeBook
import io.github.imrkhn03.cathode.stick.core.encodeResumeBook
import io.github.imrkhn03.cathode.stick.core.resumeBookAfter

/** Where the built-in player left each title, kept encrypted because it is a record of what was watched. */
class Resumes internal constructor(private val store: BlobStore, private val clock: WallClock) {
    private val lock = Any()
    private var book: List<ResumeEntry>? = null

    fun positionOf(key: String): Long? = synchronized(lock) { loaded().firstOrNull { it.key == key }?.positionMs }

    fun note(key: String, positionMs: Long, durationMs: Long?) = synchronized(lock) {
        val next = resumeBookAfter(loaded(), key, positionMs, durationMs, clock.nowMs())
        book = next
        store.write(encodeResumeBook(next).encodeToByteArray())
    }

    private fun loaded(): List<ResumeEntry> =
        book ?: (store.read()?.decodeToString()?.let(::decodeResumeBook) ?: emptyList()).also { book = it }
}
