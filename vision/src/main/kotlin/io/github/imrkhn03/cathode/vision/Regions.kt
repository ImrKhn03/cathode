package io.github.imrkhn03.cathode.vision

/**
 * Where to look for each hand that is raised. The hand and face models only see well close up, so they are
 * given a crop around the hand instead of a whole room. A hand counts as raised when its wrist is above its
 * elbow, which keeps hands resting in a lap from steering the TV. The hand numbered [followed] comes first, so
 * the camera stays with the hand it was reading while another one is also up.
 */
fun raisedHands(people: List<Person>, pictureWidth: Float, followed: Int = 0): List<RaisedHand> =
    people.flatMapIndexed { person, body ->
        ARMS.mapIndexedNotNull { arm, (wristPart, elbowPart) ->
            raisedHand(body, wristPart, elbowPart, pictureWidth)?.let { RaisedHand(person * ARMS.size + arm + 1, it) }
        }
    }.sortedByDescending { it.id == followed }

/** Where to look for one raised hand. Its [id] stays the same from look to look, so two hands are never taken for one. */
class RaisedHand(val id: Int, val region: Region)

private val ARMS = listOf(BodyPart.LEFT_WRIST to BodyPart.LEFT_ELBOW, BodyPart.RIGHT_WRIST to BodyPart.RIGHT_ELBOW)

private fun raisedHand(person: Person, wristPart: BodyPart, elbowPart: BodyPart, pictureWidth: Float): Region? {
    val wrist = person[wristPart] ?: return null
    val elbow = person[elbowPart] ?: return null
    val shoulders = person.shoulderWidth
    if (wrist.y > elbow.y - RAISE_MARGIN * shoulders) return null
    val centre = wrist + (wrist - elbow) * HAND_BEYOND_WRIST
    return square(centre, (shoulders * HAND_SCALE).coerceIn(MIN_REGION, MAX_REGION), pictureWidth)
}

/** A crop around the head, for reading the eyes. Null when the model did not see the face. */
fun headRegion(person: Person, pictureWidth: Float): Region? {
    val leftEye = person[BodyPart.LEFT_EYE]
    val rightEye = person[BodyPart.RIGHT_EYE]
    val centre = if (leftEye != null && rightEye != null) midpoint(leftEye, rightEye) else person[BodyPart.NOSE] ?: return null
    val leftEar = person[BodyPart.LEFT_EAR]
    val rightEar = person[BodyPart.RIGHT_EAR]
    val span = when {
        leftEar != null && rightEar != null -> leftEar.distanceTo(rightEar)
        leftEye != null && rightEye != null -> leftEye.distanceTo(rightEye) * EARS_PER_EYES
        else -> person.shoulderWidth * HEAD_PER_SHOULDERS
    }
    return square(centre, (span * HEAD_SCALE).coerceIn(MIN_REGION, MAX_REGION), pictureWidth)
}

/** A square of [size] around [centre], slid back inside the picture rather than cut, so the crop keeps its scale. */
private fun square(centre: Point, size: Float, pictureWidth: Float): Region {
    val side = minOf(size, pictureWidth, 1f)
    val left = (centre.x - side / 2).coerceIn(0f, pictureWidth - side)
    val top = (centre.y - side / 2).coerceIn(0f, 1f - side)
    return Region(left, top, side)
}

private const val RAISE_MARGIN = 0.15f
private const val HAND_BEYOND_WRIST = 0.45f
private const val HAND_SCALE = 1.3f
private const val HEAD_SCALE = 2.2f
private const val EARS_PER_EYES = 2.2f
private const val HEAD_PER_SHOULDERS = 0.45f
private const val MIN_REGION = 0.12f
private const val MAX_REGION = 0.6f
