package io.github.imrkhn03.cathode.stick.core

enum class NightSound {
    OFF,
    LIGHT,
    STRONG,
    ;

    companion object {
        fun parse(name: String?): NightSound = entries.firstOrNull { it.name == name } ?: OFF
    }
}

/**
 * How night mode shapes the sound: a compressor that squeezes loud scenes, make-up gain that brings quiet
 * ones up, a lift across the speech band, a cut to the rumble under it, and a limiter so nothing clips.
 */
data class NightTuning(
    val thresholdDb: Float,
    val ratio: Float,
    val attackMs: Float,
    val releaseMs: Float,
    val makeUpGainDb: Float,
    val dialogueLowHz: Float,
    val dialogueHighHz: Float,
    val dialogueGainDb: Float,
    val rumbleBelowHz: Float,
    val rumbleCutDb: Float,
    val limiterDb: Float,
)

fun nightTuning(level: NightSound): NightTuning? = when (level) {
    NightSound.OFF -> null
    NightSound.LIGHT -> NightTuning(
        thresholdDb = -24f,
        ratio = 3f,
        attackMs = 10f,
        releaseMs = 250f,
        makeUpGainDb = 8f,
        dialogueLowHz = 1_000f,
        dialogueHighHz = 4_000f,
        dialogueGainDb = 3f,
        rumbleBelowHz = 120f,
        rumbleCutDb = -4f,
        limiterDb = -3f,
    )
    NightSound.STRONG -> NightTuning(
        thresholdDb = -32f,
        ratio = 6f,
        attackMs = 5f,
        releaseMs = 300f,
        makeUpGainDb = 14f,
        dialogueLowHz = 1_000f,
        dialogueHighHz = 4_000f,
        dialogueGainDb = 5f,
        rumbleBelowHz = 150f,
        rumbleCutDb = -8f,
        limiterDb = -3f,
    )
}

/** Extra loudness for a quiet monitor, once the volume is already at the top. */
enum class VolumeBoost(val gainDb: Float) {
    OFF(0f),
    LOUDER(6f),
    LOUDEST(12f),
    PUSHED(18f),
    FLAT_OUT(24f),
    ;

    companion object {
        fun parse(name: String?): VolumeBoost = entries.firstOrNull { it.name == name } ?: OFF
    }
}

/**
 * Gentle compression above [thresholdDb] with [makeUpGainDb] after it. Quiet sound comes out lifted by the whole
 * make-up gain while a full-scale peak comes out where it went in, so music gets louder without being flattened
 * against the limiter.
 */
data class Squeeze(val thresholdDb: Float, val ratio: Float, val attackMs: Float, val releaseMs: Float, val makeUpGainDb: Float) {
    fun levelOut(levelInDb: Float): Float =
        makeUpGainDb + if (levelInDb <= thresholdDb) levelInDb else thresholdDb + (levelInDb - thresholdDb) / ratio
}

/**
 * Everything done to the sound on its way out: night mode's shaping, the boost, and the ceiling that stops
 * clipping. The boost alone is a [squeeze]; with night mode, which compresses already, it is [inputGainDb].
 */
data class SoundShape(val night: NightTuning?, val boostDb: Float, val limiterDb: Float) {
    val squeeze: Squeeze?
        get() {
            if (night != null || boostDb <= 0f) return null
            // Two to one already brings ordinary music as far up as it goes, so the steps past it squeeze harder.
            val ratio = maxOf(GENTLE_RATIO, boostDb / DB_PER_RATIO_STEP)
            return Squeeze(
                thresholdDb = -boostDb * ratio / (ratio - 1),
                ratio = ratio,
                attackMs = SQUEEZE_ATTACK_MS,
                releaseMs = SQUEEZE_RELEASE_MS,
                makeUpGainDb = boostDb,
            )
        }

    val inputGainDb: Float get() = if (night != null) boostDb else 0f
}

/** Null when the sound should be left exactly as apps play it. */
fun soundShape(night: NightSound, boost: VolumeBoost): SoundShape? {
    val tuning = nightTuning(night)
    if (tuning == null && boost == VolumeBoost.OFF) return null
    return SoundShape(tuning, boost.gainDb, tuning?.limiterDb ?: BOOST_CEILING_DB)
}

private const val BOOST_CEILING_DB = -1f
private const val GENTLE_RATIO = 2f
private const val DB_PER_RATIO_STEP = 6f
private const val SQUEEZE_ATTACK_MS = 10f
private const val SQUEEZE_RELEASE_MS = 200f

/** What one press of a volume button does. */
sealed interface VolumeMove {
    /** An ordinary step of the phone's own volume. */
    data object Stream : VolumeMove

    data class Boost(val to: VolumeBoost) : VolumeMove
}

/**
 * Volume up carries on past the top into the boost, the way a player's volume goes past 100%, and volume
 * down takes the boost off again before it lowers anything.
 */
fun volumeMove(up: Boolean, level: Int, max: Int, muted: Boolean, boost: VolumeBoost): VolumeMove {
    val steps = VolumeBoost.entries
    return when {
        up && !muted && level >= max && boost != steps.last() -> VolumeMove.Boost(steps[boost.ordinal + 1])
        !up && boost != VolumeBoost.OFF -> VolumeMove.Boost(steps[boost.ordinal - 1])
        else -> VolumeMove.Stream
    }
}
