package io.github.imrkhn03.cathode.vision

import kotlin.math.hypot

/**
 * A point in the camera picture measured in picture heights, so distances read the same across and down:
 * [y] runs from 0 at the top to 1 at the bottom, and [x] from 0 to the picture's width over its height.
 */
data class Point(val x: Float, val y: Float) {
    fun distanceTo(other: Point): Float = hypot(x - other.x, y - other.y)

    operator fun plus(other: Point) = Point(x + other.x, y + other.y)

    operator fun minus(other: Point) = Point(x - other.x, y - other.y)

    operator fun times(factor: Float) = Point(x * factor, y * factor)
}

fun midpoint(a: Point, b: Point): Point = Point((a.x + b.x) / 2, (a.y + b.y) / 2)

enum class BodyPart {
    NOSE,
    LEFT_EYE,
    RIGHT_EYE,
    LEFT_EAR,
    RIGHT_EAR,
    LEFT_SHOULDER,
    RIGHT_SHOULDER,
    LEFT_ELBOW,
    RIGHT_ELBOW,
    LEFT_WRIST,
    RIGHT_WRIST,
}

/** One person as the pose model saw them. A part the model was unsure of is left out. */
class Person(val parts: Map<BodyPart, Point>) {
    operator fun get(part: BodyPart): Point? = parts[part]

    /** Shoulder to shoulder, the person's own measure of size; a stand-in when a shoulder is hidden. */
    val shoulderWidth: Float
        get() {
            val left = parts[BodyPart.LEFT_SHOULDER]
            val right = parts[BodyPart.RIGHT_SHOULDER]
            return if (left != null && right != null) left.distanceTo(right) else TYPICAL_SHOULDER_WIDTH
        }

    private companion object {
        const val TYPICAL_SHOULDER_WIDTH = 0.18f
    }
}

/** A square of the picture, in the same units as [Point]. */
data class Region(val left: Float, val top: Float, val size: Float) {
    val right: Float get() = left + size
    val bottom: Float get() = top + size

    /** Where a point given from 0 to 1 within this region lies in the whole picture. */
    fun toPicture(inside: Point): Point = Point(left + inside.x * size, top + inside.y * size)
}
