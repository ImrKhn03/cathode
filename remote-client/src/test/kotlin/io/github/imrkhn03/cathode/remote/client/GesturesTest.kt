package io.github.imrkhn03.cathode.remote.client

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.RemoteKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GesturesTest {
    @Test
    fun `a touch that stays put is a tap until it is held long enough`() {
        assertEquals(TouchKind.TAP, touchKind(travelPx = 3f, heldMs = 120, slopPx = 16f, longPressMs = 450))
        assertEquals(TouchKind.LONG_PRESS, touchKind(travelPx = 3f, heldMs = 450, slopPx = 16f, longPressMs = 450))
    }

    @Test
    fun `a touch that travels is a drag however long it took`() {
        assertEquals(TouchKind.DRAG, touchKind(travelPx = 40f, heldMs = 900, slopPx = 16f, longPressMs = 450))
    }

    @Test
    fun `a long swipe sends one arrow per step`() {
        val pad = SwipeStepper(stepPx = 100f)
        assertEquals(listOf(RemoteKey.DPAD_RIGHT, RemoteKey.DPAD_RIGHT), pad.drag(250f, 0f))
        assertEquals(listOf(RemoteKey.DPAD_RIGHT), pad.drag(50f, 0f))
    }

    @Test
    fun `a swipe up the pad is the up arrow`() {
        assertEquals(listOf(RemoteKey.DPAD_UP), SwipeStepper(100f).drag(0f, -120f))
        assertEquals(listOf(RemoteKey.DPAD_DOWN), SwipeStepper(100f).drag(0f, 120f))
        assertEquals(listOf(RemoteKey.DPAD_LEFT), SwipeStepper(100f).drag(-120f, 0f))
    }

    @Test
    fun `small movements add up to a step`() {
        val pad = SwipeStepper(stepPx = 100f)
        assertEquals(emptyList<RemoteKey>(), pad.drag(60f, 0f))
        assertEquals(listOf(RemoteKey.DPAD_RIGHT), pad.drag(60f, 0f))
    }

    @Test
    fun `sideways drift during a swipe does not become its own arrow`() {
        val pad = SwipeStepper(stepPx = 100f)
        assertEquals(listOf(RemoteKey.DPAD_RIGHT), pad.drag(110f, 70f))
        assertEquals(emptyList<RemoteKey>(), pad.drag(0f, 60f))
    }

    @Test
    fun `a new touch starts counting from nothing`() {
        val pad = SwipeStepper(stepPx = 100f)
        pad.drag(90f, 0f)
        pad.reset()
        assertEquals(emptyList<RemoteKey>(), pad.drag(90f, 0f))
    }

    @Test
    fun `a finger resting at an edge repeats that edge's arrow`() {
        assertEquals(RemoteKey.DPAD_RIGHT, edgeKey(x = 390f, y = 200f, width = 400f, height = 400f, edgePx = 24f))
        assertEquals(RemoteKey.DPAD_LEFT, edgeKey(x = 10f, y = 200f, width = 400f, height = 400f, edgePx = 24f))
        assertEquals(RemoteKey.DPAD_UP, edgeKey(x = 200f, y = 5f, width = 400f, height = 400f, edgePx = 24f))
        assertEquals(RemoteKey.DPAD_DOWN, edgeKey(x = 200f, y = 380f, width = 400f, height = 400f, edgePx = 24f))
    }

    @Test
    fun `a finger in the middle of the pad repeats nothing`() {
        assertNull(edgeKey(x = 200f, y = 200f, width = 400f, height = 400f, edgePx = 24f))
    }

    @Test
    fun `a swipe across the whole pad crosses the whole TV`() {
        assertEquals(1f, pointerFraction(deltaPx = 320f, padWidthPx = 320f), 0f)
        assertEquals(-0.25f, pointerFraction(deltaPx = -80f, padWidthPx = 320f), 0f)
    }

    @Test
    fun `a pad that has not been measured moves nothing`() {
        assertEquals(0f, pointerFraction(deltaPx = 50f, padWidthPx = 0f), 0f)
    }

    @Test
    fun `movement inside one sixtieth of a second goes out as one command`() {
        val pointer = PointerCoalescer(minIntervalMs = 16)
        pointer.add(0.25f, 0f)
        assertEquals(Command.Pointer(0.25f, 0f), pointer.take(nowMs = 1_000))
        pointer.add(0.125f, 0.125f)
        assertNull(pointer.take(nowMs = 1_008))
        pointer.add(0.125f, 0.125f)
        assertEquals(Command.Pointer(0.25f, 0.25f), pointer.take(nowMs = 1_016))
    }

    @Test
    fun `a still finger sends nothing`() {
        val pointer = PointerCoalescer()
        assertNull(pointer.take(nowMs = 0))
        assertNull(pointer.flush())
    }

    @Test
    fun `lifting the finger sends what was still waiting`() {
        val pointer = PointerCoalescer(minIntervalMs = 16)
        pointer.add(0.5f, 0f)
        pointer.take(nowMs = 100)
        pointer.add(0.25f, -0.25f)
        assertNull(pointer.take(nowMs = 105))
        assertEquals(Command.Pointer(0.25f, -0.25f), pointer.flush())
        assertNull(pointer.flush())
    }

    @Test
    fun `a wide picture in a tall view is letterboxed in the middle`() {
        assertEquals(PictureFrame(left = 0f, top = 200f, width = 800f, height = 450f), fitPicture(800f, 850f, 1920, 1080))
    }

    @Test
    fun `a picture with no size has no frame`() {
        assertNull(fitPicture(800f, 850f, 0, 0))
    }

    @Test
    fun `a tap on the mirror lands at the same place on the TV`() {
        val frame = PictureFrame(left = 0f, top = 200f, width = 800f, height = 400f)
        assertEquals(Command.TapAt(0.5f, 0.25f), mirrorCommand(frame, 400f, 300f, 400f, 300f, TouchKind.TAP, heldMs = 80))
        assertEquals(
            Command.TapAt(0.5f, 0.25f, long = true),
            mirrorCommand(frame, 400f, 300f, 402f, 301f, TouchKind.LONG_PRESS, heldMs = 600),
        )
    }

    @Test
    fun `a drag on the mirror is a swipe lasting as long as the drag`() {
        val frame = PictureFrame(left = 0f, top = 200f, width = 800f, height = 400f)
        assertEquals(
            Command.SwipeAt(0.25f, 0.5f, 0.75f, 0.5f, durationMs = 240),
            mirrorCommand(frame, 200f, 400f, 600f, 400f, TouchKind.DRAG, heldMs = 240),
        )
    }

    @Test
    fun `a drag that leaves the picture stops at its edge and keeps to the lengths the TV accepts`() {
        val frame = PictureFrame(left = 0f, top = 200f, width = 800f, height = 400f)
        assertEquals(
            Command.SwipeAt(0.5f, 0.5f, 0.5f, 0f, durationMs = 30),
            mirrorCommand(frame, 400f, 400f, 400f, 50f, TouchKind.DRAG, heldMs = 12),
        )
        assertEquals(
            Command.SwipeAt(0.5f, 0.5f, 1f, 1f, durationMs = 3000),
            mirrorCommand(frame, 400f, 400f, 900f, 900f, TouchKind.DRAG, heldMs = 9_000),
        )
    }

    @Test
    fun `a touch on the black bars does nothing`() {
        val frame = PictureFrame(left = 0f, top = 200f, width = 800f, height = 400f)
        assertNull(mirrorCommand(frame, 400f, 100f, 400f, 100f, TouchKind.TAP, heldMs = 80))
    }
}
