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
        assertTrue(raisedHands(listOf(resting), width).isEmpty())
    }

    @Test
    fun `a raised hand gets a crop holding the wrist and the hand above it`() {
        val wrist = Point(1.1f, 0.35f)
        val raised = person(*shoulders, BodyPart.RIGHT_ELBOW to Point(1.1f, 0.5f), BodyPart.RIGHT_WRIST to wrist)
        val region = raisedHands(listOf(raised), width).single().region
        assertTrue(wrist.x in region.left..region.right && wrist.y in region.top..region.bottom)
        assertTrue("the hand extends past the wrist, so the crop centres above it", region.top + region.size / 2 < wrist.y)
    }

    @Test
    fun `a crop at the edge is slid inside the picture without shrinking`() {
        val nearEdge = person(*shoulders, BodyPart.LEFT_ELBOW to Point(0.03f, 0.3f), BodyPart.LEFT_WRIST to Point(0.02f, 0.1f))
        val inside = raisedHands(listOf(nearEdge), width).single().region
        val middle = raisedHands(listOf(person(*shoulders, BodyPart.LEFT_ELBOW to Point(0.8f, 0.5f), BodyPart.LEFT_WRIST to Point(0.8f, 0.3f))), width).single().region
        assertEquals(0f, inside.left, 1e-6f)
        assertEquals(0f, inside.top, 1e-6f)
        assertEquals(middle.size, inside.size, 1e-6f)
    }

    private val bothRaised = person(
        *shoulders,
        BodyPart.LEFT_ELBOW to Point(0.75f, 0.5f),
        BodyPart.LEFT_WRIST to Point(0.75f, 0.3f),
        BodyPart.RIGHT_ELBOW to Point(1.05f, 0.5f),
        BodyPart.RIGHT_WRIST to Point(1.05f, 0.3f),
    )

    @Test
    fun `two raised hands keep their own numbers from one look to the next`() {
        val first = raisedHands(listOf(bothRaised), width)
        val again = raisedHands(listOf(bothRaised), width)
        assertEquals(2, first.map { it.id }.toSet().size)
        assertEquals(first.map { it.id to it.region }, again.map { it.id to it.region })
    }

    @Test
    fun `the hand being followed is read first, so two raised hands do not take turns`() {
        val other = raisedHands(listOf(bothRaised), width).last()
        val following = raisedHands(listOf(bothRaised), width, followed = other.id)
        assertEquals(other.id, following.first().id)
        assertEquals(other.region, following.first().region)
        assertEquals(2, following.size)
    }

    @Test
    fun `a second person's hands are numbered apart from the first's`() {
        val hands = raisedHands(listOf(bothRaised, bothRaised), width)
        assertEquals(4, hands.map { it.id }.toSet().size)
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
