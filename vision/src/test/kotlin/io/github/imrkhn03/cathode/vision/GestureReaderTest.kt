package io.github.imrkhn03.cathode.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GestureReaderTest {
    private val palm = 0.08f

    /**
     * A hand with its wrist at [x], [y]; pinched hands touch thumb to index finger. [palm] is its size in the
     * picture, larger when nearer the camera.
     */
    private fun hand(x: Float, y: Float, shape: HandShape = HandShape.OPEN_PALM, pinched: Boolean = false, palm: Float = this.palm): HandSample {
        val points = MutableList(HandSample.HAND_LANDMARKS) { Point(x + 0.01f * (it % 5), y - palm * 0.5f) }
        points[0] = Point(x, y)
        points[9] = Point(x, y - palm)
        if (pinched) {
            points[4] = Point(x + 0.02f, y - palm * 1.3f)
            points[8] = Point(x + 0.025f, y - palm * 1.3f)
        } else {
            points[4] = Point(x - 0.06f, y - palm * 0.8f)
            points[8] = Point(x + 0.02f, y - palm * 1.9f)
        }
        return HandSample(shape, points)
    }

    private fun List<GestureEvent>.across(): Double = filterIsInstance<GestureEvent.Pointer>().sumOf { it.dx.toDouble() }

    private fun List<GestureEvent>.down(): Double = filterIsInstance<GestureEvent.Pointer>().sumOf { it.dy.toDouble() }

    private fun GestureReader.feed(fromMs: Long, toMs: Long, stepMs: Long = 50, sample: (Long) -> HandSample?): List<GestureEvent> =
        (fromMs..toMs step stepMs).flatMap { read(it, sample(it)) }

    @Test
    fun `holding an open palm still plays or pauses once`() {
        val reader = GestureReader()
        val events = reader.feed(0, 2_000) { hand(1f, 0.4f) }
        assertEquals(listOf(GestureEvent.PlayPause), events)
    }

    @Test
    fun `a palm held for less than the hold time does nothing, but shows its progress`() {
        val reader = GestureReader()
        assertTrue(reader.feed(0, 500) { hand(1f, 0.4f) }.isEmpty())
        assertTrue(reader.state.holdProgress in 0.6f..0.8f)
    }

    @Test
    fun `a closed hand held up does nothing`() {
        assertTrue(GestureReader().feed(0, 2_000) { hand(1f, 0.4f, HandShape.FIST) }.isEmpty())
    }

    @Test
    fun `a second hold needs the palm lowered and the cooldown passed`() {
        val reader = GestureReader()
        val first = reader.feed(0, 800) { hand(1f, 0.4f) }
        val tooSoon = reader.feed(850, 900) { hand(1f, 0.4f, HandShape.FIST) } + reader.feed(950, 1_700) { hand(1f, 0.4f) }
        val later = reader.feed(1_750, 1_800) { hand(1f, 0.4f, HandShape.FIST) } + reader.feed(1_850, 2_700) { hand(1f, 0.4f) }
        assertEquals(listOf(GestureEvent.PlayPause), first)
        assertTrue(tooSoon.isEmpty())
        assertEquals(listOf(GestureEvent.PlayPause), later)
    }

    @Test
    fun `a short loss of the hand does not restart the hold`() {
        val reader = GestureReader()
        val events = reader.feed(0, 400) { hand(1f, 0.4f) } + reader.read(450, null) + reader.feed(500, 900) { hand(1f, 0.4f) }
        assertEquals(listOf(GestureEvent.PlayPause), events)
    }

    @Test
    fun `a quick sweep to the viewer's right skips forward`() {
        val reader = GestureReader()
        val events = reader.feed(0, 400) { hand(1.2f - it / 1_000f, 0.4f, HandShape.OTHER) }
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.RIGHT)), events)
    }

    @Test
    fun `a mirrored picture flips which way a sweep goes`() {
        val reader = GestureReader(mirrored = true)
        val events = reader.feed(0, 400) { hand(1.2f - it / 1_000f, 0.4f, HandShape.OTHER) }
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.LEFT)), events)
    }

    @Test
    fun `a fast sweep the camera only catches at its start and its end still skips`() {
        val reader = GestureReader()
        val blurred = setOf(100L, 200L)
        val events = reader.feed(0, 300, stepMs = 100) { t -> if (t in blurred) null else hand(0.8f - 2 * palm * t / 300f, 0.4f, HandShape.OTHER) }
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.RIGHT)), events)
    }

    @Test
    fun `a sweep needs about two palms of travel, and a small movement is not one`() {
        val twoPalms = GestureReader().feed(0, 400, stepMs = 100) { t -> hand(0.8f - 2 * palm * t / 400f, 0.4f, HandShape.OTHER) }
        val onePalm = GestureReader().feed(0, 400, stepMs = 100) { t -> hand(0.8f - palm * t / 400f, 0.4f, HandShape.OTHER) }
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.RIGHT)), twoPalms)
        assertTrue(onePalm.isEmpty())
    }

    @Test
    fun `a sweep across the body is still caught when the hand goes unseen for half a second on the way`() {
        val unseen = setOf(200L, 300L, 400L, 500L)
        val events = GestureReader().feed(0, 600, stepMs = 100) { t -> if (t in unseen) null else hand(0.4f + 2 * palm * t / 600f, 0.4f, HandShape.OTHER) }
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.LEFT)), events)
    }

    @Test
    fun `the hand coming back after a sweep is not read as a sweep the other way`() {
        val reader = GestureReader()
        val out = reader.feed(0, 400, stepMs = 100) { t -> hand(0.4f + 2 * palm * t / 400f, 0.4f, HandShape.OTHER) }
        val ignored = mutableListOf<SwipeDirection>()
        val back = (500..2_400 step 100).flatMap { t ->
            val returned = (t - 1_300).coerceIn(0, 600) / 600f
            reader.read(t.toLong(), hand(0.4f + 2 * palm * (1f - returned), 0.4f, HandShape.OTHER))
                .also { reader.ignoredReturn?.let(ignored::add) }
        }
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.LEFT)), out)
        assertTrue("the return was read as $back", back.isEmpty())
        assertEquals("and it says what it ignored", listOf(SwipeDirection.RIGHT), ignored)
    }

    @Test
    fun `a sweep the other way counts once the hand has clearly stopped coming back`() {
        val reader = GestureReader()
        val out = reader.feed(0, 400, stepMs = 100) { t -> hand(0.4f + 2 * palm * t / 400f, 0.4f, HandShape.OTHER) }
        reader.feed(500, 3_000, stepMs = 100) { hand(0.4f + 2 * palm, 0.4f, HandShape.OTHER) }
        val back = reader.feed(3_100, 3_500, stepMs = 100) { t -> hand(0.4f + 2 * palm * (3_500 - t) / 400f, 0.4f, HandShape.OTHER) }
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.LEFT)), out)
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.RIGHT)), back)
    }

    @Test
    fun `a second sweep the same way counts as soon as the hand is back`() {
        val reader = GestureReader()
        val sweep = { from: Long -> { t: Long -> hand(0.4f + 2 * palm * (t - from) / 400f, 0.4f, HandShape.OTHER) } }
        val first = reader.feed(0, 400, stepMs = 100, sample = sweep(0))
        reader.feed(500, 1_000, stepMs = 100) { t -> hand(0.4f + 2 * palm * (1_000 - t) / 500f, 0.4f, HandShape.OTHER) }
        reader.feed(1_100, 1_900, stepMs = 100) { hand(0.4f, 0.4f, HandShape.OTHER) }
        val second = reader.feed(2_000, 2_400, stepMs = 100, sample = sweep(2_000))
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.LEFT)), first)
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.LEFT)), second)
    }

    @Test
    fun `a slow drift or an up and down movement is not a sweep`() {
        val drift = GestureReader().feed(0, 3_000) { hand(1.2f - it / 10_000f, 0.4f, HandShape.OTHER) }
        val vertical = GestureReader().feed(0, 400) { hand(1f, 0.3f + it / 1_000f, HandShape.OTHER) }
        assertTrue(drift.isEmpty())
        assertTrue(vertical.isEmpty())
    }

    @Test
    fun `a pinch steers the cursor the way the hand moves for the viewer`() {
        val reader = GestureReader()
        val moves = reader.feed(0, 500) { hand(1f - it / 5_000f, 0.4f + it / 10_000f, pinched = true) }.filterIsInstance<GestureEvent.Pointer>()
        assertTrue(moves.isNotEmpty())
        assertTrue("the hand moved to the viewer's right", moves.all { it.dx > 0 })
        assertTrue("the hand moved down", moves.all { it.dy > 0 })
        assertTrue(reader.state.pinching)
    }

    /** Camera readings of a hand wobble by a few thousandths of the picture even when the hand is still. */
    private fun wobble(step: Long): Float = listOf(0.004f, -0.003f, 0.0045f, -0.004f, 0.002f, -0.0045f)[(step % 6).toInt()]

    @Test
    fun `a pinched hand held still keeps the cursor still although its reading wobbles`() {
        val reader = GestureReader()
        val moves = reader.feed(0, 3_000, stepMs = 100) { t -> hand(0.5f + wobble(t / 100), 0.4f + wobble(t / 100 + 3), pinched = true) }
            .filterIsInstance<GestureEvent.Pointer>()
        val drift = moves.sumOf { (abs(it.dx) + abs(it.dy)).toDouble() }
        val unsteadied = 30 * 2 * (0.007 / palm) * SCREENS_PER_PALM
        assertTrue("the cursor travelled $drift of the screen; unsteadied it would travel about $unsteadied", drift < unsteadied / 4)
    }

    @Test
    fun `one palm length of hand travel carries the cursor about a fifth of the way across the screen`() {
        val palms = 3
        val carried = GestureReader().feed(0, 1_000, stepMs = 100) { t -> hand(0.8f - palms * palm * t / 1_000f + wobble(t / 100), 0.4f, pinched = true) }.across()
        val expected = palms * SCREENS_PER_PALM
        assertTrue("carried $carried, expected about $expected", carried > expected * 0.8 && carried < expected * 1.1)
    }

    @Test
    fun `the cursor goes as far for the same hand movement whether the hand is near the camera or far`() {
        fun sweepOfTwoPalms(palm: Float) =
            GestureReader().feed(0, 1_000, stepMs = 100) { t -> hand(0.9f - 2 * palm * t / 1_000f, 0.5f, pinched = true, palm = palm) }.across()
        val near = sweepOfTwoPalms(0.16f)
        val far = sweepOfTwoPalms(0.05f)
        assertEquals(near, far, near * 0.1)
    }

    @Test
    fun `moving the hand a palm sideways or a palm down moves the cursor the same distance on screen`() {
        val sideways = GestureReader().feed(0, 1_000, stepMs = 100) { t -> hand(0.8f - 2 * palm * t / 1_000f, 0.4f, pinched = true) }
        val downwards = GestureReader().feed(0, 1_000, stepMs = 100) { t -> hand(0.5f, 0.3f + 2 * palm * t / 1_000f, pinched = true) }
        assertEquals(sideways.across(), downwards.down(), sideways.across() * 0.1)
        assertEquals("straight down does not drift sideways", 0.0, downwards.across(), 0.01)
    }

    @Test
    fun `a slow careful movement still carries the cursor the whole way`() {
        val carried = GestureReader().feed(0, 5_000, stepMs = 100) { t -> hand(0.6f - 0.5f * palm * t / 5_000f, 0.4f, pinched = true) }.across()
        val expected = 0.5 * SCREENS_PER_PALM
        assertTrue("carried $carried, expected about $expected", carried > expected * 0.8 && carried < expected * 1.1)
    }

    @Test
    fun `with pointing switched off a pinched hand moves no cursor and clicks nothing`() {
        val reader = GestureReader().also { it.pointing = false }
        val moved = reader.feed(0, 1_000, stepMs = 100) { t -> hand(0.6f, 0.3f + palm * t / 1_000f, pinched = true) }
        val quickPinch = reader.feed(3_000, 3_200) { hand(0.5f, 0.4f, pinched = true) } + reader.feed(3_250, 3_250) { hand(0.5f, 0.4f) }
        assertTrue(moved.none { it is GestureEvent.Pointer })
        assertTrue(quickPinch.none { it == GestureEvent.Click })
        assertTrue("the palm hold still works", GestureReader().also { it.pointing = false }.feed(0, 2_000) { hand(1f, 0.4f) } == listOf(GestureEvent.PlayPause))
    }

    @Test
    fun `with only pointing switched on a held palm and a sweep do nothing`() {
        val reader = GestureReader().also { it.palmGestures = false }
        assertTrue(reader.feed(0, 2_000) { hand(1f, 0.4f) }.isEmpty())
        assertTrue(GestureReader().also { it.palmGestures = false }.feed(0, 400) { hand(1.2f - it / 1_000f, 0.4f, HandShape.OTHER) }.isEmpty())
        val pointed = GestureReader().also { it.palmGestures = false }.feed(0, 1_000, stepMs = 100) { t -> hand(0.8f - 2 * palm * t / 1_000f, 0.4f, pinched = true) }
        assertTrue("the cursor still follows a pinch", pointed.across() > 0)
    }

    @Test
    fun `the cursor speed setting scales how far the cursor goes`() {
        fun sweep(speed: Float) = GestureReader().also { it.pointerSpeed = speed }
            .feed(0, 1_000, stepMs = 100) { t -> hand(0.8f - 2 * palm * t / 1_000f, 0.4f, pinched = true) }.across()
        assertEquals(sweep(1f) * 2, sweep(2f), sweep(1f) * 0.1)
        assertEquals(sweep(1f) / 2, sweep(0.5f), sweep(1f) * 0.05)
    }

    @Test
    fun `a quick pinch in place clicks, a long or moving one does not`() {
        val quick = GestureReader().let { it.feed(0, 200) { hand(1f, 0.4f, pinched = true) } + it.feed(250, 250) { hand(1f, 0.4f) } }
        val long = GestureReader().let { it.feed(0, 700) { hand(1f, 0.4f, pinched = true) } + it.feed(750, 750) { hand(1f, 0.4f) } }
        val dragged = GestureReader().let { it.feed(0, 300) { t -> hand(1f - t / 1_000f, 0.4f, pinched = true) } + it.feed(350, 350) { hand(0.65f, 0.4f) } }
        assertEquals(GestureEvent.Click, quick.last())
        assertTrue(long.none { it == GestureEvent.Click })
        assertTrue(dragged.none { it == GestureEvent.Click })
    }

    private companion object {
        /** The requirement: a hand's travel of one palm length moves the cursor this share of the screen's width. */
        const val SCREENS_PER_PALM = 0.18
    }
}
