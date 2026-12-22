package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.protocol.Command
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import java.time.Instant

fun at(iso: String): Long = Instant.parse(iso).toEpochMilli()

/** A Monday. */
val START = at("2026-12-21T10:00:00Z")

const val SECOND = 1_000L
const val MINUTE = 60_000L
const val HOUR = 3_600_000L

val OWNER = Caller("remote-1", "Sofa phone", DeviceRole.OWNER)

@OptIn(ExperimentalCoroutinesApi::class)
fun TestScope.wallClock(startMs: Long = START) = WallClock { startMs + currentTime }

@OptIn(ExperimentalCoroutinesApi::class)
fun TestScope.advance(ms: Long) {
    advanceTimeBy(ms)
    runCurrent()
}

class MemoryStore(private var bytes: ByteArray? = null) : BlobStore {
    override fun read(): ByteArray? = bytes
    override fun write(bytes: ByteArray) {
        this.bytes = bytes
    }
}

class RecordingSink(private val clock: WallClock, var level: Int = 8, private val startMs: Long = START) : ActionSink {
    val log = mutableListOf<String>()
    val timed = mutableListOf<Pair<Long, String>>()
    val refusing = mutableSetOf<String>()
    val exploding = mutableSetOf<String>()

    override suspend fun send(command: Command) = did("send $command")
    override suspend fun volume(): Int = level
    override suspend fun setVolume(level: Int) = did("volume $level").also { if (it) this.level = level }
    override suspend fun setBrightness(percent: Int) = did("brightness $percent")
    override suspend fun pause() = did("pause")
    override suspend fun resume() = did("resume")
    override suspend fun scene(name: String) = did("scene $name")
    override suspend fun reboot() = did("reboot")

    private fun did(what: String): Boolean {
        check(what !in exploding) { "$what blew up" }
        if (what in refusing) return false
        log += what
        timed += (clock.nowMs() - startMs) to what
        return true
    }
}
