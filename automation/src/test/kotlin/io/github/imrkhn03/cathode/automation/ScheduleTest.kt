package io.github.imrkhn03.cathode.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZoneOffset

class ScheduleTest {
    private val utc: ZoneId = ZoneOffset.UTC
    private val london = "Europe/London"

    @Test
    fun `a time later today fires today`() {
        assertEquals(at("2026-12-21T22:00:00Z"), Trigger.At(22).nextAfter(START, utc))
    }

    @Test
    fun `a time already past today waits for tomorrow`() {
        assertEquals(at("2026-12-22T09:30:00Z"), Trigger.At(9, 30).nextAfter(START, utc))
    }

    @Test
    fun `a time is due the millisecond it arrives and then not again until the next day`() {
        val ten = Trigger.At(10)
        assertEquals(START, ten.nextAfter(START - 1, utc))
        assertEquals(at("2026-12-22T10:00:00Z"), ten.nextAfter(START, utc))
    }

    @Test
    fun `only the chosen days fire`() {
        val weekend = Trigger.At(8, days = setOf(Day.SATURDAY, Day.SUNDAY))
        assertEquals(at("2026-12-26T08:00:00Z"), weekend.nextAfter(START, utc))
        assertEquals(at("2026-12-27T08:00:00Z"), weekend.nextAfter(at("2026-12-26T08:00:00Z"), utc))
    }

    @Test
    fun `a weekly time that has passed today waits a whole week`() {
        val mondays = Trigger.At(9, days = setOf(Day.MONDAY))
        assertEquals(at("2026-12-28T09:00:00Z"), mondays.nextAfter(START, utc))
    }

    @Test
    fun `midnight belongs to the day it starts`() {
        val tuesdayMidnight = Trigger.At(0, days = setOf(Day.TUESDAY))
        assertEquals(at("2026-12-22T00:00:00Z"), tuesdayMidnight.nextAfter(at("2026-12-21T23:59:59.999Z"), utc))
        assertEquals(at("2026-12-29T00:00:00Z"), tuesdayMidnight.nextAfter(at("2026-12-22T00:00:00Z"), utc))
    }

    @Test
    fun `the last minute of the day fires before midnight`() {
        assertEquals(at("2026-12-21T23:59:00Z"), Trigger.At(23, 59, days = setOf(Day.MONDAY)).nextAfter(START, utc))
    }

    @Test
    fun `the trigger's own zone decides the day and the hour`() {
        val earlyTuesdayInIndia = Trigger.At(1, days = setOf(Day.TUESDAY), zone = "Asia/Kolkata")
        assertEquals(at("2026-12-21T19:30:00Z"), earlyTuesdayInIndia.nextAfter(START, utc))
    }

    @Test
    fun `a trigger without a zone follows the TV's zone`() {
        assertEquals(at("2026-12-21T16:30:00Z"), Trigger.At(22).nextAfter(START, ZoneId.of("Asia/Kolkata")))
    }

    @Test
    fun `the wall clock time is kept when the clocks go forward`() {
        val seven = Trigger.At(7, zone = london)
        val saturdayAtSeven = at("2026-03-28T07:00:00Z")
        assertEquals("23 hours later, at 07:00 summer time", at("2026-03-29T06:00:00Z"), seven.nextAfter(saturdayAtSeven, utc))
    }

    @Test
    fun `a time the clocks skip fires when the skipped hour is over`() {
        val halfPastOne = Trigger.At(1, 30, zone = london)
        val sunday = halfPastOne.nextAfter(at("2026-03-28T01:30:00Z"), utc)
        assertEquals(at("2026-03-29T01:30:00Z"), sunday)
        assertEquals(at("2026-03-30T00:30:00Z"), halfPastOne.nextAfter(sunday, utc))
    }

    @Test
    fun `a time that happens twice when the clocks go back fires once`() {
        val halfPastOne = Trigger.At(1, 30, zone = london)
        val firstPass = at("2026-10-25T00:30:00Z")
        assertEquals(firstPass, halfPastOne.nextAfter(at("2026-10-24T12:00:00Z"), utc))
        assertEquals(at("2026-10-26T01:30:00Z"), halfPastOne.nextAfter(firstPass, utc))
    }

    @Test
    fun `a window includes its start and stops short of its end`() {
        val evening = Condition.Between(fromHour = 18, toHour = 22)
        assertFalse(evening.contains(at("2026-12-21T17:59:59Z"), utc))
        assertTrue(evening.contains(at("2026-12-21T18:00:00Z"), utc))
        assertTrue(evening.contains(at("2026-12-21T21:59:59Z"), utc))
        assertFalse(evening.contains(at("2026-12-21T22:00:00Z"), utc))
    }

    @Test
    fun `a window can run past midnight`() {
        val night = Condition.Between(fromHour = 22, toHour = 6, toMinute = 30)
        assertTrue(night.contains(at("2026-12-21T22:00:00Z"), utc))
        assertTrue(night.contains(at("2026-12-22T00:00:00Z"), utc))
        assertTrue(night.contains(at("2026-12-22T06:29:00Z"), utc))
        assertFalse(night.contains(at("2026-12-22T06:30:00Z"), utc))
        assertFalse(night.contains(at("2026-12-21T12:00:00Z"), utc))
    }

    @Test
    fun `a window is read in its own zone`() {
        val indianEvening = Condition.Between(fromHour = 18, toHour = 22, zone = "Asia/Kolkata")
        assertTrue(indianEvening.contains(at("2026-12-21T13:00:00Z"), utc))
        assertFalse(indianEvening.contains(at("2026-12-21T18:00:00Z"), utc))
    }
}
