package io.github.imrkhn03.cathode.vision

/**
 * Forearms held up and crossed into an X: each wrist above its elbow, and the two forearms lying across each
 * other. Arms folded on the chest keep the wrists down at elbow height, so they do not count.
 */
fun armsCrossed(person: Person): Boolean {
    val leftElbow = person[BodyPart.LEFT_ELBOW] ?: return false
    val leftWrist = person[BodyPart.LEFT_WRIST] ?: return false
    val rightElbow = person[BodyPart.RIGHT_ELBOW] ?: return false
    val rightWrist = person[BodyPart.RIGHT_WRIST] ?: return false
    val raise = RAISE_SHOULDERS * person.shoulderWidth
    if (leftWrist.y > leftElbow.y - raise || rightWrist.y > rightElbow.y - raise) return false
    return apart(leftElbow, leftWrist, rightElbow, rightWrist) && apart(rightElbow, rightWrist, leftElbow, leftWrist)
}

/** Whether [a] and [b] lie on opposite sides of the line through [from] and [to]. */
private fun apart(from: Point, to: Point, a: Point, b: Point): Boolean = side(from, to, a) * side(from, to, b) < 0

private fun side(from: Point, to: Point, point: Point): Float =
    (to.x - from.x) * (point.y - from.y) - (to.y - from.y) * (point.x - from.x)

private const val RAISE_SHOULDERS = 0.15f

/**
 * Turns a held X into one event: true once when the arms have stayed crossed for [holdMs]. The pose model
 * drops the arms for a frame now and then, so a gap shorter than [graceMs] does not start the hold again.
 */
class CrossWatch(private val holdMs: Long = 800, private val cooldownMs: Long = 3_000, private val graceMs: Long = 350) {
    private var since: Long? = null
    private var lastCrossed = Long.MIN_VALUE
    private var counted = false
    private var quietUntil = 0L

    fun see(timeMs: Long, crossed: Boolean): Boolean {
        if (!crossed) {
            if (timeMs - lastCrossed > graceMs) {
                since = null
                counted = false
            }
            return false
        }
        lastCrossed = timeMs
        val start = since ?: timeMs.also { since = it }
        if (counted || timeMs < quietUntil || timeMs - start < holdMs) return false
        counted = true
        quietUntil = timeMs + cooldownMs
        return true
    }
}
