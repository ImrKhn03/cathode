package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MouseTest {
    private val wide = 16f / 9f

    @Test
    fun `sweeping the whole panel either way covers the whole picture`() {
        val scale = mouseScale(panelWidth = 2312, panelHeight = 1080, aspect = wide)
        assertTrue(2312 * scale >= 1f)
        assertTrue(1080 * scale * wide >= 1f)
    }

    @Test
    fun `the tighter direction of the panel is covered exactly, so the mouse is no faster than it has to be`() {
        val scale = mouseScale(panelWidth = 2312, panelHeight = 1080, aspect = wide)
        assertEquals(1f, 1080 * scale * wide, 1e-5f)
        val tall = mouseScale(panelWidth = 1080, panelHeight = 2312, aspect = wide)
        assertEquals(1f, 1080 * tall, 1e-5f)
    }

    @Test
    fun `the mouse moves the cursor the same distance on screen across and down`() {
        val scale = mouseScale(panelWidth = 2312, panelHeight = 1080, aspect = wide)
        val moved = Cursor().movedBy(dx = 100 * scale, dy = 100 * scale, aspect = wide)
        val acrossPixels = (moved.x - 0.5f) * 2560
        val downPixels = (moved.y - 0.5f) * 1440
        assertEquals(acrossPixels, downPixels, 0.01f)
    }

    @Test
    fun `a quick press that stays put is a click`() {
        assertEquals(MousePress.CLICK, mousePress(heldMs = 120, from = Cursor(0.4f, 0.4f), to = Cursor(0.401f, 0.4f), aspect = wide))
    }

    @Test
    fun `a press held in place is a long press`() {
        assertEquals(MousePress.LONG_PRESS, mousePress(heldMs = 700, from = Cursor(0.4f, 0.4f), to = Cursor(0.4f, 0.4f), aspect = wide))
    }

    @Test
    fun `a press that travels is a drag, however long it was held`() {
        assertEquals(MousePress.DRAG, mousePress(heldMs = 90, from = Cursor(0.4f, 0.4f), to = Cursor(0.4f, 0.6f), aspect = wide))
        assertEquals(MousePress.DRAG, mousePress(heldMs = 900, from = Cursor(0.4f, 0.4f), to = Cursor(0.6f, 0.4f), aspect = wide))
    }

    @Test
    fun `the same small wobble counts the same across and down`() {
        val across = mousePress(heldMs = 100, from = Cursor(0.5f, 0.5f), to = Cursor(0.5f + 0.008f, 0.5f), aspect = wide)
        val down = mousePress(heldMs = 100, from = Cursor(0.5f, 0.5f), to = Cursor(0.5f, 0.5f + 0.008f * wide), aspect = wide)
        assertEquals(MousePress.CLICK, across)
        assertEquals(across, down)
    }
}

class MouseEventsTest {
    private val down = 0
    private val up = 1
    private val move = 2
    private val hoverMove = 7
    private val scroll = 8
    private val buttonPress = 11
    private val buttonRelease = 12
    private val primary = 1

    private fun at(act: MouseAct, x: Float = 10f) = ShellRequest.Mouse(displayId = 13, act = act, x = x, y = 20f)

    @Test
    fun `moving with no button down is a hover, as a real mouse reports it`() {
        assertEquals(listOf(MouseMotion(hoverMove, buttons = 0)), mouseMotions(MouseAct.HOVER))
    }

    @Test
    fun `a press is a down and then the button press that web pages listen for`() {
        assertEquals(
            listOf(MouseMotion(down, buttons = primary), MouseMotion(buttonPress, buttons = primary, actionButton = primary)),
            mouseMotions(MouseAct.PRESS),
        )
    }

    @Test
    fun `a release names the button first and then lifts with no button held`() {
        assertEquals(
            listOf(MouseMotion(buttonRelease, buttons = 0, actionButton = primary), MouseMotion(up, buttons = 0)),
            mouseMotions(MouseAct.RELEASE),
        )
    }

    @Test
    fun `dragging keeps the button held and the wheel holds none`() {
        assertEquals(listOf(MouseMotion(move, buttons = primary)), mouseMotions(MouseAct.DRAG))
        assertEquals(listOf(MouseMotion(scroll, buttons = 0)), mouseMotions(MouseAct.SCROLL))
    }

    @Test
    fun `of moves that queued up together only the latest is sent`() {
        val queued = listOf(at(MouseAct.HOVER, 1f), at(MouseAct.HOVER, 2f), at(MouseAct.HOVER, 3f))
        assertEquals(listOf(at(MouseAct.HOVER, 3f)), latestMoves(queued))
    }

    @Test
    fun `a press between moves keeps the move before it, so the click lands where the mouse was`() {
        val queued = listOf(at(MouseAct.HOVER, 1f), at(MouseAct.HOVER, 2f), at(MouseAct.PRESS, 2f), at(MouseAct.DRAG, 3f), at(MouseAct.DRAG, 4f), at(MouseAct.RELEASE, 4f))
        assertEquals(
            listOf(at(MouseAct.HOVER, 2f), at(MouseAct.PRESS, 2f), at(MouseAct.DRAG, 4f), at(MouseAct.RELEASE, 4f)),
            latestMoves(queued),
        )
    }

    @Test
    fun `every wheel notch is kept`() {
        val notch = ShellRequest.Mouse(displayId = 13, act = MouseAct.SCROLL, x = 5f, y = 5f, up = 1f)
        assertEquals(listOf(notch, notch, notch), latestMoves(listOf(notch, notch, notch)))
    }

    @Test
    fun `a mouse request survives the trip to the shell`() {
        val sent = ShellRequest.Mouse(displayId = 13, act = MouseAct.SCROLL, x = 640.5f, y = 360f, across = -1f, up = 1f)
        assertEquals(sent, ShellWire.request(ShellWire.encode(sent)))
    }
}
