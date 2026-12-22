package io.github.imrkhn03.cathode.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RegionsTest {
    private val width = 16f / 9f

    private fun person(vararg parts: Pair<BodyPart, Point>) = Person(parts.toMap())

    private val shoulders = arrayOf(BodyPart.LEFT_SHOULDER to Point(0.8f, 0.5f), BodyPart.RIGHT_SHOULDER to Point(1.0f, 0.5f))

    @Test
    fun `a hand resting below its elbow is not looked at`() {
        val resting = person(*shoulders, BodyPart.RIGHT_ELBOW to Point(1.05f, 0.65f), BodyPart.RIGHT_WRIST to Point(1.0f, 0.75f))
        assertTrue(raisedHandRegions(resting, width).isEmpty())
    }

    @Test
    fun `a raised hand gets a crop holding the wrist and the hand above it`() {
        val wrist = Point(1.1f, 0.35f)
        val raised = person(*shoulders, BodyPart.RIGHT_ELBOW to Point(1.1f, 0.5f), BodyPart.RIGHT_WRIST to wrist)
        val region = raisedHandRegions(raised, width).single()
        assertTrue(wrist.x in region.left..region.right && wrist.y in region.top..region.bottom)
        assertTrue("the hand extends past the wrist, so the crop centres above it", region.top + region.size / 2 < wrist.y)
    }

    @Test
    fun `a crop at the edge is slid inside the picture without shrinking`() {
        val nearEdge = person(*shoulders, BodyPart.LEFT_ELBOW to Point(0.03f, 0.3f), BodyPart.LEFT_WRIST to Point(0.02f, 0.1f))
        val inside = raisedHandRegions(nearEdge, width).single()
        val middle = raisedHandRegions(person(*shoulders, BodyPart.LEFT_ELBOW to Point(0.8f, 0.5f), BodyPart.LEFT_WRIST to Point(0.8f, 0.3f)), width).single()
        assertEquals(0f, inside.left, 1e-6f)
        assertEquals(0f, inside.top, 1e-6f)
        assertEquals(middle.size, inside.size, 1e-6f)
    }

    @Test
    fun `the head crop sits between the eyes and grows with the head`() {
        val near = person(BodyPart.LEFT_EYE to Point(0.85f, 0.3f), BodyPart.RIGHT_EYE to Point(0.95f, 0.3f), BodyPart.LEFT_EAR to Point(0.8f, 0.31f), BodyPart.RIGHT_EAR to Point(1.0f, 0.31f))
        val far = person(BodyPart.LEFT_EYE to Point(0.88f, 0.3f), BodyPart.RIGHT_EYE to Point(0.92f, 0.3f), BodyPart.LEFT_EAR to Point(0.86f, 0.3f), BodyPart.RIGHT_EAR to Point(0.94f, 0.3f))
        val big = checkNotNull(headRegion(near, width))
        val small = checkNotNull(headRegion(far, width))
        assertEquals(0.9f, big.left + big.size / 2, 1e-4f)
        assertEquals(0.3f, big.top + big.size / 2, 1e-4f)
        assertTrue(big.size > small.size)
    }

    @Test
    fun `no face parts means no head crop`() {
        assertNull(headRegion(person(*shoulders), width))
    }
}
