package io.github.imrkhn03.cathode.stick.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemRulesTest {
    @Test
    fun `a network's lock is read from what it advertises`() {
        assertEquals(WifiSecurity.OPEN, wifiSecurity("[ESS]"))
        assertEquals(WifiSecurity.PASSWORD, wifiSecurity("[WPA2-PSK-CCMP][ESS]"))
        assertEquals(WifiSecurity.PASSWORD, wifiSecurity("[WPA2-PSK-CCMP][RSN-SAE-CCMP][ESS]"))
        assertEquals(WifiSecurity.WPA3, wifiSecurity("[RSN-SAE-CCMP][ESS]"))
        assertEquals(WifiSecurity.ENTERPRISE, wifiSecurity("[WPA2-EAP-CCMP][ESS]"))
        assertEquals(WifiSecurity.WEP, wifiSecurity("[WEP][ESS]"))
        assertEquals(WifiSecurity.ENHANCED_OPEN, wifiSecurity("[RSN-OWE-CCMP][ESS]"))
        assertEquals(WifiSecurity.OPEN, wifiSecurity("[OWE_TRANSITION-CCMP][ESS]"))
    }

    @Test
    fun `only password networks ask for a password`() {
        assertTrue(needsWifiPassword(WifiSecurity.PASSWORD))
        assertTrue(needsWifiPassword(WifiSecurity.WPA3))
        assertFalse(needsWifiPassword(WifiSecurity.OPEN))
        assertFalse(needsWifiPassword(WifiSecurity.ENHANCED_OPEN))
    }

    @Test
    fun `a wpa2 password is 8 to 63 characters or a 64 digit hex key`() {
        assertNotNull(wifiPasswordProblem(WifiSecurity.PASSWORD, "1234567"))
        assertNull(wifiPasswordProblem(WifiSecurity.PASSWORD, "12345678"))
        assertNull(wifiPasswordProblem(WifiSecurity.PASSWORD, "a".repeat(63)))
        assertNotNull(wifiPasswordProblem(WifiSecurity.PASSWORD, "g".repeat(64)))
        assertNull(wifiPasswordProblem(WifiSecurity.PASSWORD, "0aF9".repeat(16)))
    }

    @Test
    fun `a wpa3 password only has to exist`() {
        assertNotNull(wifiPasswordProblem(WifiSecurity.WPA3, ""))
        assertNull(wifiPasswordProblem(WifiSecurity.WPA3, "abc"))
    }

    @Test
    fun `open networks need nothing and old or work networks are refused`() {
        assertNull(wifiPasswordProblem(WifiSecurity.OPEN, ""))
        assertNotNull(wifiPasswordProblem(WifiSecurity.WEP, "abcde"))
        assertNotNull(wifiPasswordProblem(WifiSecurity.ENTERPRISE, "password"))
    }

    @Test
    fun `network names lose the quotes android adds`() {
        assertEquals("Home", unquoteSsid("\"Home\""))
        assertEquals("\"Home\"", quoteSsid("Home"))
        assertNull(unquoteSsid("<unknown ssid>"))
        assertNull(unquoteSsid(null))
    }

    @Test
    fun `each network shows once at its strongest with the connected and saved ones first`() {
        val seen = listOf(
            WifiSighting("Cafe", -50, WifiSecurity.OPEN),
            WifiSighting("Home", -80, WifiSecurity.PASSWORD),
            WifiSighting("Home", -60, WifiSecurity.PASSWORD),
            WifiSighting("Office", -70, WifiSecurity.ENTERPRISE),
            WifiSighting("", -30, WifiSecurity.OPEN),
            WifiSighting("Neighbour", -65, WifiSecurity.PASSWORD),
        )
        val choices = wifiChoices(seen, connectedSsid = "Office", saved = setOf("Home", "Office"))
        assertEquals(listOf("Office", "Home", "Cafe", "Neighbour"), choices.map { it.ssid })
        assertEquals(-60, choices[1].rssi)
        assertTrue(choices[0].connected)
        assertTrue(choices[1].saved)
        assertFalse(choices[2].saved)
    }

    @Test
    fun `signal strength is said in words`() {
        assertEquals("Excellent", signalWords(-50))
        assertEquals("Good", signalWords(-60))
        assertEquals("Fair", signalWords(-70))
        assertEquals("Weak", signalWords(-85))
    }

    @Test
    fun `speed is megabits per second`() {
        assertEquals(8.0, megabitsPerSecond(bytes = 1_000_000, millis = 1_000), 0.0001)
        assertEquals(40.0, megabitsPerSecond(bytes = 25_000_000, millis = 5_000), 0.0001)
        assertEquals(0.0, megabitsPerSecond(bytes = 1_000_000, millis = 0), 0.0)
    }

    @Test
    fun `speed is written with one decimal under ten`() {
        assertEquals("4.2 Mbps", formatSpeed(4.23))
        assertEquals("42 Mbps", formatSpeed(41.6))
    }

    @Test
    fun `speed is judged by what it can stream`() {
        assertEquals("Enough for 4K", speedWords(15.0))
        assertEquals("Enough for full HD", speedWords(5.0))
        assertEquals("Enough for HD", speedWords(3.0))
        assertEquals("Too slow for streaming", speedWords(2.9))
    }

    @Test
    fun `a speed test address must be https with a server name`() {
        assertNull(speedTestUrlProblem(DEFAULT_SPEED_TEST_URL))
        assertNull(speedTestUrlProblem("https://files.example.com:8443/big.bin"))
        assertNotNull(speedTestUrlProblem("http://files.example.com/big.bin"))
        assertNotNull(speedTestUrlProblem("https://"))
        assertNotNull(speedTestUrlProblem("https://files.example.com/big file.bin"))
    }

    @Test
    fun `a hostname has at least two plain labels`() {
        assertTrue(isValidHostname("dns.google"))
        assertTrue(isValidHostname("one.one.one.one"))
        assertFalse(isValidHostname("localhost"))
        assertFalse(isValidHostname("-bad.example.com"))
        assertFalse(isValidHostname("under_score.example.com"))
        assertFalse(isValidHostname("1.1.1.1"))
        assertFalse(isValidHostname("a..b"))
        assertFalse(isValidHostname(""))
    }

    @Test
    fun `private dns is automatic unless android says otherwise`() {
        assertEquals(PrivateDns.OFF, privateDnsMode("off"))
        assertEquals(PrivateDns.HOSTNAME, privateDnsMode("hostname"))
        assertEquals(PrivateDns.AUTOMATIC, privateDnsMode("opportunistic"))
        assertEquals(PrivateDns.AUTOMATIC, privateDnsMode(null))
    }

    @Test
    fun `bluetooth devices are named by what they are`() {
        assertEquals(AccessoryKind.HEADPHONES, accessoryKind(0x0418))
        assertEquals(AccessoryKind.HEADPHONES, accessoryKind(0x0404))
        assertEquals(AccessoryKind.SPEAKER, accessoryKind(0x0414))
        assertEquals(AccessoryKind.GAMEPAD, accessoryKind(0x0508))
        assertEquals(AccessoryKind.GAMEPAD, accessoryKind(0x0504))
        assertEquals(AccessoryKind.KEYBOARD, accessoryKind(0x0540))
        assertEquals(AccessoryKind.KEYBOARD, accessoryKind(0x05C0))
        assertEquals(AccessoryKind.MOUSE, accessoryKind(0x0580))
        assertEquals(AccessoryKind.REMOTE, accessoryKind(0x050C))
        assertEquals(AccessoryKind.PHONE, accessoryKind(0x020C))
        assertEquals(AccessoryKind.COMPUTER, accessoryKind(0x010C))
        assertEquals(AccessoryKind.OTHER, accessoryKind(0x1F00))
    }

    @Test
    fun `the couch picture is 540 units tall and the desk picture 720`() {
        assertEquals(320, densityForScale(1080, PictureScale.COUCH))
        assertEquals(240, densityForScale(1080, PictureScale.DESK))
        assertEquals(640, densityForScale(2160, PictureScale.COUCH))
        assertEquals(320, densityForScale(1440, PictureScale.DESK))
    }

    @Test
    fun `night light and dimming never hide the picture`() {
        assertEquals(0, nightLightAlpha(0))
        assertEquals(0, dimAlpha(0))
        assertTrue(nightLightAlpha(100) < 128)
        assertTrue(dimAlpha(100) < 255)
        assertEquals(dimAlpha(100), dimAlpha(250))
        assertEquals(0, dimAlpha(-5))
        assertTrue(dimAlpha(50) < dimAlpha(100))
    }

    @Test
    fun `the tint is clear when off, black for dimming and candle coloured for night light`() {
        assertEquals(0, pictureTintArgb(nightLightPercent = 0, dimPercent = 0))
        assertEquals(0xCC000000.toInt(), pictureTintArgb(nightLightPercent = 0, dimPercent = 100))
        assertEquals(0x60FF9329, pictureTintArgb(nightLightPercent = 100, dimPercent = 0))
        val both = pictureTintArgb(nightLightPercent = 100, dimPercent = 100)
        assertTrue((both ushr 24) > 0xCC)
        assertTrue((both ushr 24) < 0xFF)
        assertTrue(((both shr 16) and 0xFF) < 0xFF)
    }

    @Test
    fun `a volume limit caps the steps but never silences the tv`() {
        assertEquals(15, volumeCeiling(maxStep = 15, limitPercent = 100))
        assertEquals(10, volumeCeiling(maxStep = 15, limitPercent = 70))
        assertEquals(6, volumeCeiling(maxStep = 15, limitPercent = 40))
        assertEquals(1, volumeCeiling(maxStep = 15, limitPercent = 0))
    }

    @Test
    fun `a share is a whole percentage`() {
        assertEquals(67, percentOf(10, 15))
        assertEquals(0, percentOf(3, 0))
        assertEquals(100, percentOf(15, 15))
    }

    @Test
    fun `sizes use units of a thousand with one decimal under ten`() {
        assertEquals("999 B", formatBytes(999))
        assertEquals("1.0 kB", formatBytes(1_000))
        assertEquals("1.5 MB", formatBytes(1_500_000))
        assertEquals("25 MB", formatBytes(25_000_000))
        assertEquals("10 MB", formatBytes(9_960_000))
        assertEquals("1.0 MB", formatBytes(999_999))
        assertEquals("128 GB", formatBytes(128_000_000_000))
        assertEquals("0 B", formatBytes(0))
    }

    @Test
    fun `known account types get their everyday name`() {
        assertEquals("Google", accountTypeWords("com.google"))
        assertEquals("org.example.sync", accountTypeWords("org.example.sync"))
    }

    @Test
    fun `utc offsets are written the short way`() {
        assertEquals("UTC", formatUtcOffset(0))
        assertEquals("UTC+5:30", formatUtcOffset(330))
        assertEquals("UTC-8", formatUtcOffset(-480))
        assertEquals("UTC-3:30", formatUtcOffset(-210))
    }

    @Test
    fun `a time zone is shown as its city and offset`() {
        assertEquals("Buenos Aires", timeZoneCity("America/Argentina/Buenos_Aires"))
        assertEquals("Kolkata (UTC+5:30)", zoneWords(ZoneOption("Asia/Kolkata", 330)))
    }

    @Test
    fun `time zones are searched by place and listed west to east`() {
        val zones = listOf(
            ZoneOption("Asia/Kolkata", 330),
            ZoneOption("Europe/London", 0),
            ZoneOption("America/New_York", -300),
            ZoneOption("Etc/GMT+5", -300),
            ZoneOption("UTC", 0),
            ZoneOption("America/Los_Angeles", -480),
        )
        assertEquals(
            listOf("America/Los_Angeles", "America/New_York", "Europe/London", "Asia/Kolkata"),
            searchTimeZones(zones, "", limit = 10).map { it.id },
        )
        assertEquals(listOf("America/New_York"), searchTimeZones(zones, "new york", limit = 10).map { it.id })
        assertEquals(listOf("America/Los_Angeles", "America/New_York"), searchTimeZones(zones, "AMERICA", limit = 10).map { it.id })
        assertEquals(1, searchTimeZones(zones, "", limit = 1).size)
    }

    @Test
    fun `text sizes grow in steps around normal`() {
        assertEquals(1f, TextSize.NORMAL.scale, 0f)
        assertEquals(TextSize.entries.sortedBy { it.scale }, TextSize.entries)
    }

    @Test
    fun `battery health is said in words`() {
        assertEquals("Good", batteryHealthWords(2))
        assertEquals("Overheated", batteryHealthWords(3))
        assertEquals("Unknown", batteryHealthWords(1))
    }

    @Test
    fun `battery heat is judged by the same limits as the heat test`() {
        assertEquals(Verdict.PASS, batteryHeatVerdict(39.9f))
        assertEquals(Verdict.WARN, batteryHeatVerdict(40f))
        assertEquals(Verdict.FAIL, batteryHeatVerdict(45f))
    }

    @Test
    fun `durations are written in their two largest units`() {
        assertEquals("12 min", formatDuration(12 * 60_000L))
        assertEquals("5 h 12 min", formatDuration((5 * 60 + 12) * 60_000L))
        assertEquals("3 d 4 h", formatDuration((3 * 24 + 4) * 3_600_000L + 59 * 60_000L))
    }

    @Test
    fun `stored files are explained in plain words`() {
        assertTrue("remotes" in describeStoredFile("paired.bin"))
        assertTrue("temperatures" in describeStoredFile("heat.csv"))
        assertEquals("Settings", describeStoredFile("datastore/other.preferences_pb"))
        assertEquals("Working data", describeStoredFile("cache.tmp"))
    }

    @Test
    fun `a log tail keeps the newest lines and cuts long ones`() {
        val log = "one\n\ntwo\nthree is a long line\n"
        assertEquals(listOf("two", "three is"), tailLines(log, count = 2, width = 8))
        assertEquals(emptyList<String>(), tailLines("", count = 5, width = 80))
    }
}
