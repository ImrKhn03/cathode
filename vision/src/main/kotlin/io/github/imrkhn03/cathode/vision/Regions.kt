package io.github.imrkhn03.cathode.vision

/**
 * Where to look for each hand that is raised. The hand and face models only see well close up, so they are
 * given a crop around the hand instead of a whole room. A hand counts as raised when its wrist is above its
 * elbow, which keeps hands resting in a lap from steering the TV.
 */
fun raisedHandRegions(person: Person, pictureWidth: Float): List<Region> =
    listOf(BodyPart.LEFT_WRIST to BodyPart.LEFT_ELBOW, BodyPart.RIGHT_WRIST to BodyPart.RIGHT_ELBOW).mapNotNull { (wristPart, elbowPart) ->
        val wrist = person[wristPart] ?: return@mapNotNull null
        val elbow = person[elbowPart] ?: return@mapNotNull null
        val shoulders = person.shoulderWidth
        if (wrist.y > elbow.y - RAISE_MARGIN * shoulders) return@mapNotNull null
        val centre = wrist + (wrist - elbow) * HAND_BEYOND_WRIST
        square(centre, (shoulders * HAND_SCALE).coerceIn(MIN_REGION, MAX_REGION), pictureWidth)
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
