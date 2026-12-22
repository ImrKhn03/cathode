package io.github.imrkhn03.cathode.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossTest {
    private val shoulders = arrayOf(BodyPart.LEFT_SHOULDER to Point(0.8f, 0.5f), BodyPart.RIGHT_SHOULDER to Point(1.0f, 0.5f))

    private fun arms(leftElbow: Point, leftWrist: Point, rightElbow: Point, rightWrist: Point) = Person(
        mapOf(
            *shoulders,
            BodyPart.LEFT_ELBOW to leftElbow,
            BodyPart.LEFT_WRIST to leftWrist,
            BodyPart.RIGHT_ELBOW to rightElbow,
            BodyPart.RIGHT_WRIST to rightWrist,
        ),
    )

    @Test
    fun `forearms held up and crossed over each other make an X`() {
        assertTrue(armsCrossed(arms(Point(0.78f, 0.62f), Point(0.98f, 0.38f), Point(1.02f, 0.62f), Point(0.82f, 0.38f))))
    }

    @Test
    fun `two hands held up apart, as in a cheer, are not an X`() {
        assertFalse(armsCrossed(arms(Point(0.75f, 0.5f), Point(0.72f, 0.3f), Point(1.05f, 0.5f), Point(1.08f, 0.3f))))
    }

    @Test
    fun `arms folded on the chest, wrists no higher than the elbows, are not an X`() {
        assertFalse(armsCrossed(arms(Point(0.78f, 0.62f), Point(0.98f, 0.63f), Point(1.02f, 0.62f), Point(0.82f, 0.61f))))
    }

    @Test
    fun `an arm the camera cannot see is not guessed at`() {
        val oneArm = Person(mapOf(*shoulders, BodyPart.LEFT_ELBOW to Point(0.78f, 0.62f), BodyPart.LEFT_WRIST to Point(0.98f, 0.38f)))
        assertFalse(armsCrossed(oneArm))
    }

    private fun CrossWatch.feed(fromMs: Long, toMs: Long, crossed: (Long) -> Boolean): Int =
        (fromMs..toMs step 150).count { see(it, crossed(it)) }

    @Test
    fun `an X held for most of a second counts once, however long it is held`() {
        val watch = CrossWatch()
        assertEquals(0, watch.feed(0, 600) { true })
        assertEquals(1, watch.feed(750, 6_000) { true })
    }

    @Test
    fun `arms passing across each other for a moment do nothing`() {
        assertEquals(0, CrossWatch().feed(0, 3_000) { it in 900..1_300 })
    }

    @Test
    fun `one frame where the model loses the arms does not start the hold again`() {
        assertEquals(1, CrossWatch().feed(0, 1_200) { it != 450L })
    }

    @Test
    fun `making the X again after lowering the arms counts again`() {
        val watch = CrossWatch()
        assertEquals(1, watch.feed(0, 1_200) { true })
        assertEquals(0, watch.feed(1_350, 4_500) { false })
        assertEquals(1, watch.feed(4_650, 6_000) { true })
    }
}
