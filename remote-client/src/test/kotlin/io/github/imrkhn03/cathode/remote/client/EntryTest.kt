package io.github.imrkhn03.cathode.remote.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryTest {
    private fun pin(digits: String) = digits.fold(PinEntry()) { entry, digit -> entry.typed(digit) }

    @Test
    fun `a PIN can be sent once it has four digits`() {
        assertFalse(pin("123").ready)
        assertTrue(pin("1234").ready)
        assertTrue(pin("12345678").ready)
    }

    @Test
    fun `a PIN stops at eight digits and ignores anything that is not a digit`() {
        assertEquals("12345678", pin("123456789").digits)
        assertEquals("12", pin("1a2").digits)
    }

    @Test
    fun `erasing removes the last digit`() {
        assertEquals("12", pin("123").erased().digits)
        assertEquals("", PinEntry().erased().digits)
    }

    @Test
    fun `a refused PIN is wiped and says why`() {
        val refused = pin("1234").refused(PinEntry.problemFor("wrongPin", attemptsLeft = 2, lockedUntilMs = null))
        assertEquals("", refused.digits)
        assertEquals(PinProblem.Wrong(attemptsLeft = 2), refused.problem)
    }

    @Test
    fun `typing again clears the last refusal`() {
        val retry = PinEntry(problem = PinProblem.Wrong(1)).typed('7')
        assertNull(retry.problem)
        assertEquals("7", retry.digits)
    }

    @Test
    fun `the TV's reasons map to what the pad shows`() {
        assertEquals(PinProblem.Required, PinEntry.problemFor("pinRequired", null, null))
        assertEquals(PinProblem.Locked(untilMs = 5_000), PinEntry.problemFor("locked", null, 5_000))
        assertEquals(PinProblem.Required, PinEntry.problemFor(null, null, null))
    }

    @Test
    fun `a locked pad opens again when the lock runs out`() {
        val locked = PinEntry().refused(PinProblem.Locked(untilMs = 5_000))
        assertTrue(locked.lockedAt(nowMs = 4_999))
        assertFalse(locked.lockedAt(nowMs = 5_000))
        assertFalse(PinEntry().lockedAt(nowMs = 0))
    }

    @Test
    fun `channel digits build a number up to 9999`() {
        val entry = "1045".fold(ChannelEntry()) { typed, digit -> typed.typed(digit) }
        assertEquals(1045, entry.number)
        assertTrue(entry.full)
        assertEquals(1045, entry.typed('7').number)
    }

    @Test
    fun `a channel number does not start with zero`() {
        assertEquals("", ChannelEntry().typed('0').digits)
        assertEquals(10, ChannelEntry().typed('1').typed('0').number)
    }

    @Test
    fun `no digits is no channel`() {
        assertNull(ChannelEntry().number)
        assertNull(ChannelEntry("7").erased().number)
    }
}
