package io.github.imrkhn03.cathode.stick.core

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvRulesTest {
    @Test
    fun `a tap on the bar moves ten seconds`() {
        assertEquals(10_000L, SEEK_TAP_MS)
    }

    @Test
    fun `a held seek key adds nothing in its first half second`() {
        assertEquals(0L, holdSeekMs(heldFromMs = 0, heldToMs = 499))
    }

    @Test
    fun `a held seek key speeds up the longer it is held`() {
        assertEquals(20, holdSeekSpeed(500))
        assertEquals(20, holdSeekSpeed(1_999))
        assertEquals(60, holdSeekSpeed(2_000))
        assertEquals(60, holdSeekSpeed(4_999))
        assertEquals(120, holdSeekSpeed(5_000))
    }

    @Test
    fun `a tenth of a second of holding covers that tenth at the current speed`() {
        assertEquals(2_000L, holdSeekMs(heldFromMs = 900, heldToMs = 1_000))
        assertEquals(6_000L, holdSeekMs(heldFromMs = 2_900, heldToMs = 3_000))
        assertEquals(12_000L, holdSeekMs(heldFromMs = 5_900, heldToMs = 6_000))
    }

    @Test
    fun `key events that arrive out of order never seek backwards`() {
        assertEquals(0L, holdSeekMs(heldFromMs = 3_000, heldToMs = 2_900))
    }

    @Test
    fun `seeking stops at the start and at the end`() {
        assertEquals(0L, seekTarget(positionMs = 4_000, deltaMs = -10_000, durationMs = 60_000))
        assertEquals(60_000L, seekTarget(positionMs = 55_000, deltaMs = 10_000, durationMs = 60_000))
        assertEquals(30_000L, seekTarget(positionMs = 20_000, deltaMs = 10_000, durationMs = 60_000))
    }

    @Test
    fun `seeking a stream of unknown length only stops at the start`() {
        assertEquals(70_000L, seekTarget(positionMs = 60_000, deltaMs = 10_000, durationMs = null))
        assertEquals(0L, seekTarget(positionMs = 3_000, deltaMs = -10_000, durationMs = null))
    }

    @Test
    fun `a title is resumed only between its first five seconds and its last ten`() {
        assertNull(resumePoint(positionMs = 4_999, durationMs = 600_000))
        assertEquals(5_000L, resumePoint(positionMs = 5_000, durationMs = 600_000))
        assertEquals(590_000L, resumePoint(positionMs = 590_000, durationMs = 600_000))
        assertNull(resumePoint(positionMs = 590_001, durationMs = 600_000))
    }

    @Test
    fun `a stream of unknown length is resumed wherever it was left`() {
        assertEquals(90_000L, resumePoint(positionMs = 90_000, durationMs = null))
    }

    @Test
    fun `play time shows hours only when there are any`() {
        assertEquals("0:00", formatPlayTime(0))
        assertEquals("2:03", formatPlayTime(123_000))
        assertEquals("59:59", formatPlayTime(3_599_999))
        assertEquals("1:02:03", formatPlayTime(3_723_000))
        assertEquals("0:00", formatPlayTime(-500))
    }

    @Test
    fun `speeds are written the way a person says them`() {
        assertEquals(listOf("0.5×", "0.75×", "1×", "1.25×", "1.5×", "2×"), PLAYBACK_SPEEDS.map(::playbackSpeedWords))
    }

    @Test
    fun `the idle screen walks the four corners of its square and comes back`() {
        assertEquals(PixelShift(-4, -4), pixelShift(0))
        assertEquals(PixelShift(4, -4), pixelShift(8))
        assertEquals(PixelShift(4, 4), pixelShift(16))
        assertEquals(PixelShift(-4, 4), pixelShift(24))
        assertEquals(PixelShift(-4, -4), pixelShift(32))
    }

    @Test
    fun `the idle screen moves one unit at a time and never leaves its square`() {
        for (step in 0L..64L) {
            val here = pixelShift(step)
            val next = pixelShift(step + 1)
            assertEquals(1, abs(next.x - here.x) + abs(next.y - here.y))
            assertTrue(abs(here.x) <= 4 && abs(here.y) <= 4)
        }
    }

    @Test
    fun `the idle screen stays put when it is given no room to move`() {
        assertEquals(PixelShift(0, 0), pixelShift(7, reach = 0))
    }

    @Test
    fun `the app just left goes to the front of the switcher`() {
        val before = listOf(RecentShot("a", 30), RecentShot("b", 20))
        val after = recentsAfterLeaving(before, "c", atMs = 40)
        assertEquals(listOf(RecentShot("c", 40), RecentShot("a", 30), RecentShot("b", 20)), after.kept)
        assertEquals(emptyList<String>(), after.evicted)
    }

    @Test
    fun `leaving an app again moves its one card to the front`() {
        val before = listOf(RecentShot("a", 30), RecentShot("b", 20))
        val after = recentsAfterLeaving(before, "b", atMs = 40)
        assertEquals(listOf(RecentShot("b", 40), RecentShot("a", 30)), after.kept)
    }

    @Test
    fun `the switcher keeps eight apps and drops the one left longest ago`() {
        val before = (1..8).map { RecentShot("app$it", it * 10L) }
        val after = recentsAfterLeaving(before, "new", atMs = 500)
        assertEquals(8, after.kept.size)
        assertEquals("new", after.kept.first().packageName)
        assertEquals(listOf("app1"), after.evicted)
    }

    @Test
    fun `the sleep timer reads as minutes then hours`() {
        assertEquals("Off", sleepTimerWords(0))
        assertEquals("1 min", sleepTimerWords(1))
        assertEquals("15 min", sleepTimerWords(15 * 60_000L))
        assertEquals("15 min", sleepTimerWords(14 * 60_000L + 1))
        assertEquals("1 h", sleepTimerWords(60 * 60_000L))
        assertEquals("1 h 30 min", sleepTimerWords(90 * 60_000L))
    }

    @Test
    fun `time left on the sleep timer never goes below nothing`() {
        assertEquals(0L, sleepRemainingMs(endsAtMs = null, nowMs = 1_000))
        assertEquals(500L, sleepRemainingMs(endsAtMs = 1_500, nowMs = 1_000))
        assertEquals(0L, sleepRemainingMs(endsAtMs = 900, nowMs = 1_000))
    }

    @Test
    fun `right from Off starts the shortest sleep timer and left from there switches it off`() {
        assertEquals(15, sleepPresetAfter(remainingMs = 0, by = 1))
        assertNull(sleepPresetAfter(remainingMs = 15 * 60_000L, by = -1))
        assertNull(sleepPresetAfter(remainingMs = 0, by = -1))
    }

    @Test
    fun `a running sleep timer steps from the preset it is counting down from`() {
        val partWayThroughThirty = 22 * 60_000L
        assertEquals(45, sleepPresetAfter(partWayThroughThirty, by = 1))
        assertEquals(15, sleepPresetAfter(partWayThroughThirty, by = -1))
    }

    @Test
    fun `the sleep timer stops at two hours`() {
        assertEquals(120, sleepPresetAfter(remainingMs = 120 * 60_000L, by = 1))
    }

    @Test
    fun `a web app may open secure pages`() {
        assertTrue(webNavigationAllowed("https://www.youtube.com/tv"))
        assertTrue(webNavigationAllowed("HTTPS://accounts.google.com/signin?x=1"))
        assertTrue(webNavigationAllowed("about:blank"))
    }

    @Test
    fun `a web app may not open plain http, files, scripts or other apps`() {
        assertFalse(webNavigationAllowed("http://www.youtube.com/tv"))
        assertFalse(webNavigationAllowed("file:///sdcard/secret.html"))
        assertFalse(webNavigationAllowed("content://media/external/file/1"))
        assertFalse(webNavigationAllowed("javascript:alert(1)"))
        assertFalse(webNavigationAllowed("intent://scan/#Intent;scheme=zxing;end"))
        assertFalse(webNavigationAllowed("market://details?id=com.example"))
        assertFalse(webNavigationAllowed("vnd.youtube://watch?v=1"))
        assertFalse(webNavigationAllowed("https:///nohost"))
        assertFalse(webNavigationAllowed("not a url"))
    }

    @Test
    fun `a TV site is told it runs on a television with this phone's own engine`() {
        val phone = "Mozilla/5.0 (Linux; Android 16; Pixel 9 Build/BP2A.250605.031; wv) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Version/4.0 Chrome/134.0.6998.135 Mobile Safari/537.36"
        assertEquals(
            "Mozilla/5.0 (Linux; Android 16; Cathode TV) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/134.0.6998.135 Safari/537.36 SmartTV",
            tvUserAgent(phone),
        )
    }

    @Test
    fun `the TV browser never says it is a phone or an embedded view`() {
        val agent = tvUserAgent("something unexpected")
        assertFalse(agent.contains("Mobile"))
        assertFalse(agent.contains("wv"))
        assertTrue(agent.contains("Chrome/"))
    }
}
