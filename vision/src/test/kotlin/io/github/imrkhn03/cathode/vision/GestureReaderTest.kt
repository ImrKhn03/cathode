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

    /** The hand held up and still for a moment before [atMs], the way a person raises it before a gesture. */
    private fun GestureReader.raised(x: Float, y: Float = 0.4f, shape: HandShape = HandShape.OTHER, atMs: Long = 0): GestureReader =
        apply { feed(atMs - 300, atMs - 50) { hand(x, y, shape) } }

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
        val later = reader.feed(1_750, 2_350) { hand(1f, 0.4f, HandShape.FIST) } + reader.feed(2_400, 3_300) { hand(1f, 0.4f) }
        assertEquals(listOf(GestureEvent.PlayPause), first)
        assertTrue(tooSoon.isEmpty())
        assertEquals(listOf(GestureEvent.PlayPause), later)
    }

    @Test
    fun `a palm the camera misreads for a moment while it is held up does not toggle twice`() {
        val reader = GestureReader()
        val first = reader.feed(0, 800) { hand(1f, 0.4f) }
        val after = reader.feed(850, 850) { hand(1f, 0.4f, HandShape.OTHER) } + reader.feed(900, 4_000) { hand(1f, 0.4f) }
        assertEquals(listOf(GestureEvent.PlayPause), first)
        assertTrue("it toggled again: $after", after.isEmpty())
    }

    @Test
    fun `a palm left up after a sweep does not pause`() {
        val reader = GestureReader().raised(0.4f, shape = HandShape.OPEN_PALM)
        val sweep = reader.feed(0, 400, stepMs = 100) { t -> hand(0.4f + 2 * palm * t / 400f, 0.4f) }
        val leftUp = reader.feed(500, 4_000, stepMs = 100) { hand(0.4f + 2 * palm, 0.4f) }
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.LEFT)), sweep)
        assertTrue("it also did $leftUp", leftUp.isEmpty())
    }

    @Test
    fun `another hand takes its own time to pause`() {
        val reader = GestureReader()
        val first = (0L..500L step 50).flatMap { reader.read(it, hand(1f, 0.4f), handId = 1) }
        val second = (550L..1_000L step 50).flatMap { reader.read(it, hand(1.3f, 0.4f), handId = 2) }
        val held = (1_050L..1_400L step 50).flatMap { reader.read(it, hand(1.3f, 0.4f), handId = 2) }
        assertTrue(first.isEmpty())
        assertTrue("the second hand paused after ${second.size} looks", second.isEmpty())
        assertEquals(listOf(GestureEvent.PlayPause), held)
    }

    @Test
    fun `a short loss of the hand does not restart the hold`() {
        val reader = GestureReader()
        val events = reader.feed(0, 400) { hand(1f, 0.4f) } + reader.read(450, null) + reader.feed(500, 900) { hand(1f, 0.4f) }
        assertEquals(listOf(GestureEvent.PlayPause), events)
    }

    @Test
    fun `a quick sweep to the viewer's right skips forward`() {
        val reader = GestureReader().raised(1.2f)
        val events = reader.feed(0, 400) { hand(1.2f - it / 1_000f, 0.4f, HandShape.OTHER) }
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.RIGHT)), events)
    }

    @Test
    fun `a mirrored picture flips which way a sweep goes`() {
        val reader = GestureReader(mirrored = true).raised(1.2f)
        val events = reader.feed(0, 400) { hand(1.2f - it / 1_000f, 0.4f, HandShape.OTHER) }
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.LEFT)), events)
    }

    @Test
    fun `a hand that comes into view already moving is not a sweep`() {
        val passing = GestureReader().feed(0, 600) { hand(1.2f - it / 1_000f, 0.4f, HandShape.OTHER) }
        assertTrue("it was read as $passing", passing.isEmpty())
    }

    @Test
    fun `the camera switching to the other hand is not a sweep`() {
        val reader = GestureReader()
        val one = (0L..400L step 100).flatMap { reader.read(it, hand(0.4f, 0.4f, HandShape.OTHER), handId = 1) }
        val other = (500L..1_200L step 100).flatMap { reader.read(it, hand(0.4f + 4 * palm, 0.4f, HandShape.OTHER), handId = 2) }
        assertTrue("it was read as ${one + other}", (one + other).isEmpty())
    }

    @Test
    fun `a fast sweep the camera only catches at its start and its end still skips`() {
        val reader = GestureReader().raised(0.8f)
        val blurred = setOf(100L, 200L)
        val events = reader.feed(0, 300, stepMs = 100) { t -> if (t in blurred) null else hand(0.8f - 2 * palm * t / 300f, 0.4f, HandShape.OTHER) }
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.RIGHT)), events)
    }

    @Test
    fun `a sweep needs about two palms of travel, and a small movement is not one`() {
        val twoPalms = GestureReader().raised(0.8f).feed(0, 400, stepMs = 100) { t -> hand(0.8f - 2 * palm * t / 400f, 0.4f, HandShape.OTHER) }
        val onePalm = GestureReader().raised(0.8f).feed(0, 400, stepMs = 100) { t -> hand(0.8f - palm * t / 400f, 0.4f, HandShape.OTHER) }
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.RIGHT)), twoPalms)
        assertTrue(onePalm.isEmpty())
    }

    @Test
    fun `a sweep across the body is still caught when the hand goes unseen for half a second on the way`() {
        val unseen = setOf(200L, 300L, 400L, 500L)
        val events = GestureReader().raised(0.4f).feed(0, 600, stepMs = 100) { t -> if (t in unseen) null else hand(0.4f + 2 * palm * t / 600f, 0.4f, HandShape.OTHER) }
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.LEFT)), events)
    }

    private fun sweepOut(reader: GestureReader): List<GestureEvent> =
        reader.raised(0.4f).feed(0, 400, stepMs = 100) { t -> hand(0.4f + 2 * palm * t / 400f, 0.4f, HandShape.OTHER) }

    private fun GestureReader.comeBack(fromMs: Long, overMs: Long = 400): Pair<List<GestureEvent>, List<SwipeDirection>> {
        val ignored = mutableListOf<SwipeDirection>()
        val events = (fromMs..fromMs + overMs step 100).flatMap { t ->
            read(t, hand(0.4f + 2 * palm * (fromMs + overMs - t) / overMs.toFloat(), 0.4f, HandShape.OTHER)).also { ignoredReturn?.let(ignored::add) }
        }
        return events to ignored
    }

    @Test
    fun `the hand coming back after a sweep is not read as a sweep the other way`() {
        val reader = GestureReader()
        val out = sweepOut(reader)
        reader.feed(500, 1_200, stepMs = 100) { hand(0.4f + 2 * palm, 0.4f, HandShape.OTHER) }
        val (back, ignored) = reader.comeBack(1_300)
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.LEFT)), out)
        assertTrue("the return was read as $back", back.isEmpty())
        assertEquals("and it says what it ignored", listOf(SwipeDirection.RIGHT), ignored)
    }

    @Test
    fun `the hand coming back counts for nothing even after a long wait at the far side`() {
        val reader = GestureReader()
        sweepOut(reader)
        reader.feed(500, 4_000, stepMs = 100) { hand(0.4f + 2 * palm, 0.4f, HandShape.OTHER) }
        val (back, _) = reader.comeBack(4_100)
        assertTrue("the return was read as $back", back.isEmpty())
    }

    @Test
    fun `a sweep the other way counts once the hand is back where it began and still`() {
        val reader = GestureReader()
        sweepOut(reader)
        reader.comeBack(500, overMs = 1_000)
        reader.feed(1_600, 2_000, stepMs = 100) { hand(0.4f, 0.4f, HandShape.OTHER) }
        val other = reader.feed(2_100, 2_500, stepMs = 100) { t -> hand(0.4f - 2 * palm * (t - 2_100) / 400f, 0.4f, HandShape.OTHER) }
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.RIGHT)), other)
    }

    @Test
    fun `a sweep the other way counts after the hand was lowered and raised again`() {
        val reader = GestureReader()
        sweepOut(reader)
        reader.feed(500, 1_500, stepMs = 100) { null }
        val other = reader.raised(0.4f + 2 * palm, atMs = 2_000).let { it.comeBack(2_000).first }
        assertEquals(listOf(GestureEvent.Swipe(SwipeDirection.RIGHT)), other)
    }

    @Test
    fun `a second sweep the same way counts as soon as the hand is back`() {
        val reader = GestureReader()
        val first = sweepOut(reader)
        reader.comeBack(500, overMs = 500)
        reader.feed(1_100, 1_900, stepMs = 100) { hand(0.4f, 0.4f, HandShape.OTHER) }
        val second = reader.feed(2_000, 2_400, stepMs = 100) { t -> hand(0.4f + 2 * palm * (t - 2_000) / 400f, 0.4f, HandShape.OTHER) }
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
        assertTrue(GestureReader().also { it.palmGestures = false }.raised(1.2f).feed(0, 400) { hand(1.2f - it / 1_000f, 0.4f, HandShape.OTHER) }.isEmpty())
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
        val quick = GestureReader().raised(1f).let { it.feed(0, 200) { hand(1f, 0.4f, pinched = true) } + it.feed(250, 250) { hand(1f, 0.4f) } }
        val long = GestureReader().raised(1f).let { it.feed(0, 700) { hand(1f, 0.4f, pinched = true) } + it.feed(750, 750) { hand(1f, 0.4f) } }
        val dragged = GestureReader().raised(1f).let { it.feed(0, 300) { t -> hand(1f - t / 1_000f, 0.4f, pinched = true) } + it.feed(350, 350) { hand(0.65f, 0.4f) } }
        assertEquals(listOf(GestureEvent.Click), quick.filter { it == GestureEvent.Click })
        assertTrue(long.none { it == GestureEvent.Click })
        assertTrue(dragged.none { it == GestureEvent.Click })
    }

    @Test
    fun `a hand that comes into view with its fingers together does not click`() {
        val reader = GestureReader()
        val events = reader.feed(0, 200) { hand(1f, 0.4f, pinched = true) } + reader.feed(250, 250) { hand(1f, 0.4f) }
        assertTrue("it clicked: $events", events.none { it == GestureEvent.Click })
    }

    @Test
    fun `a pinch the camera sees open for one look is one click, not two`() {
        val reader = GestureReader().raised(1f)
        val events = reader.feed(0, 150) { hand(1f, 0.4f, pinched = true) } + reader.feed(200, 200) { hand(1f, 0.4f) } +
            reader.feed(250, 350) { hand(1f, 0.4f, pinched = true) } + reader.feed(400, 400) { hand(1f, 0.4f) }
        assertEquals(listOf(GestureEvent.Click), events.filter { it == GestureEvent.Click })
    }

    @Test
    fun `fingers that close as the hand drops do not click`() {
        val reader = GestureReader().raised(1f, shape = HandShape.OPEN_PALM)
        val dropping = reader.feed(0, 150) { t -> hand(1f, 0.4f + 0.7f * palm * (t + 50) / 50f, pinched = true) } +
            reader.feed(200, 200) { hand(1f, 0.4f + 4 * palm, HandShape.OTHER) }
        assertTrue("it clicked: $dropping", dropping.none { it == GestureEvent.Click })
    }

    @Test
    fun `fingers only count as apart again once they are clearly apart`() {
        fun gap(share: Float): HandSample {
            val points = MutableList(HandSample.HAND_LANDMARKS) { Point(1f, 0.4f - palm * 0.5f) }
            points[0] = Point(1f, 0.4f)
            points[9] = Point(1f, 0.4f - palm)
            points[4] = Point(1f, 0.4f - palm * 1.3f)
            points[8] = Point(1f + share * palm, 0.4f - palm * 1.3f)
            return HandSample(HandShape.OTHER, points)
        }
        val reader = GestureReader()
        reader.read(0, gap(0.2f))
        reader.read(100, gap(0.38f))
        assertTrue("a pinch that loosens a little is still a pinch", reader.state.pinching)
        reader.read(200, gap(0.6f))
        assertTrue(!reader.state.pinching)
        reader.read(300, gap(0.38f))
        assertTrue("and fingers that near each other a little are not one yet", !reader.state.pinching)
    }

    private companion object {
        /** The requirement: a hand's travel of one palm length moves the cursor this share of the screen's width. */
        const val SCREENS_PER_PALM = 0.18
    }
}
