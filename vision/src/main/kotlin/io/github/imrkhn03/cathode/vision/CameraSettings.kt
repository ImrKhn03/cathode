package io.github.imrkhn03.cathode.vision

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Which way the camera Cathode uses faces: the screen's side or the back of the phone. */
@Serializable
enum class CameraFacing { FRONT, BACK }

/** Each camera feature is its own opt-in; with all of them off the camera stays shut. */
@Serializable
data class CameraSettings(
    val gestures: Boolean = false,
    val pointing: Boolean = false,
    val presence: Boolean = false,
    val doze: Boolean = false,
    val facing: CameraFacing = CameraFacing.FRONT,
    val rules: PresenceSettings = PresenceSettings(),
    val cursorSpeed: Int = DEFAULT_CURSOR_SPEED,
) {
    val anyOn: Boolean get() = hands || presence || doze

    /** Whether what plays is paused when everyone has left the room. */
    val awayPause: Boolean get() = presence && rules.pauseWhenAway

    /** Switches [awayPause]; the room stays watched while anything else still needs it. */
    fun withAwayPause(on: Boolean): CameraSettings =
        copy(presence = on || (presence && rules.wakeOnEntry), rules = rules.copy(pauseWhenAway = on, resumeOnReturn = on))

    /** Whether anything needs the camera to look for a raised hand. */
    val hands: Boolean get() = gestures || pointing

    /** How much faster or slower than the usual the pinch cursor moves, from half to double. */
    val cursorSpeedFactor: Float get() = CURSOR_SPEED_FACTORS[cursorSpeed.coerceIn(CURSOR_SPEEDS) - 1]

    fun encode(): ByteArray = JSON.encodeToString(serializer(), this).encodeToByteArray()

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        /** Settings saved by an older version, or damaged ones, read as the defaults. */
        fun decode(bytes: ByteArray?): CameraSettings = try {
            bytes?.let { JSON.decodeFromString(serializer(), it.decodeToString()) } ?: CameraSettings()
        } catch (_: SerializationException) {
            CameraSettings()
        } catch (_: IllegalArgumentException) {
            CameraSettings()
        }

        /** Applies the fields given in [patch], leaving the rest. Throws [IllegalArgumentException] on a bad value. */
        fun CameraSettings.patched(patch: JsonObject): CameraSettings {
            val merged = merge(JSON.encodeToJsonElement(serializer(), this).jsonObject, patch)
            val next = try {
                JSON.decodeFromJsonElement(serializer(), merged)
            } catch (e: SerializationException) {
                throw IllegalArgumentException("Those camera settings are not valid", e)
            }
            require(next.rules.standbyAfterEmptyMinutes in 0..MAX_STANDBY_MINUTES) {
                "Standby after an empty room must be between 0 and $MAX_STANDBY_MINUTES minutes"
            }
            require(next.rules.pauseAfterEmptyMinutes in 0..MAX_PAUSE_MINUTES) {
                "Pause after an empty room must be between 0 and $MAX_PAUSE_MINUTES minutes"
            }
            require(next.cursorSpeed in CURSOR_SPEEDS) { "Cursor speed is from ${CURSOR_SPEEDS.first} to ${CURSOR_SPEEDS.last}" }
            return next
        }

        private fun merge(base: JsonObject, patch: JsonObject): JsonObject = JsonObject(
            base + patch.mapValues { (key, value) ->
                val inner = base[key]
                if (inner is JsonObject && value is JsonObject) merge(inner, value) else value
            },
        )

        private const val MAX_STANDBY_MINUTES = 240
        const val MAX_PAUSE_MINUTES = 30
        const val DEFAULT_CURSOR_SPEED = 3
        val CURSOR_SPEEDS = 1..5
        private val CURSOR_SPEED_FACTORS = floatArrayOf(0.5f, 0.7f, 1f, 1.4f, 2f)
    }
}

private operator fun JsonObject.plus(other: Map<String, JsonElement>): Map<String, JsonElement> = toMutableMap().apply { putAll(other) }
