package io.github.imrkhn03.cathode.vision

import kotlin.math.PI
import kotlin.math.abs

/**
 * Steadies a point the camera reads with a wobble, using the One Euro filter: heavy smoothing while the point
 * barely moves, so a still hand gives a still cursor, and less and less as it speeds up, so a sweep is not held
 * back. Speed is counted in the hand's own palm lengths a second, so it behaves the same near and far.
 */
class SteadyPoint(
    private val slowCutoffHz: Float = 1f,
    private val speedGain: Float = 2.5f,
    private val speedCutoffHz: Float = 1f,
) {
    private val across = Axis()
    private val down = Axis()
    private var lastMs: Long? = null

    fun reset() {
        lastMs = null
    }

    fun steady(timeMs: Long, raw: Point, palmSize: Float): Point {
        val seconds = lastMs?.let { (timeMs - it) / 1_000f }?.takeIf { it > 0f && it <= STALE_SECONDS }
        lastMs = timeMs
        if (seconds == null) {
            across.start(raw.x)
            down.start(raw.y)
            return raw
        }
        return Point(across.next(raw.x, seconds, palmSize), down.next(raw.y, seconds, palmSize))
    }

    private inner class Axis {
        private var value = 0f
        private var speed = 0f

        fun start(at: Float) {
            value = at
            speed = 0f
        }

        fun next(raw: Float, seconds: Float, palmSize: Float): Float {
            speed += share(speedCutoffHz, seconds) * ((raw - value) / seconds - speed)
            value += share(slowCutoffHz + speedGain * abs(speed) / palmSize, seconds) * (raw - value)
            return value
        }

        /** How much of the way to a new reading to go, for a low-pass filter with this cutoff. */
        private fun share(cutoffHz: Float, seconds: Float): Float {
            val lag = 1f / (2f * PI.toFloat() * cutoffHz)
            return 1f / (1f + lag / seconds)
        }
    }

    private companion object {
        const val STALE_SECONDS = 0.5f
    }
}
