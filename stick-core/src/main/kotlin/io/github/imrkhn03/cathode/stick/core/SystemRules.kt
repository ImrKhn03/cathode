package io.github.imrkhn03.cathode.stick.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class WifiSecurity { OPEN, ENHANCED_OPEN, WEP, PASSWORD, WPA3, ENTERPRISE }

fun wifiSecurity(capabilities: String): WifiSecurity = when {
    "EAP" in capabilities -> WifiSecurity.ENTERPRISE
    "PSK" in capabilities -> WifiSecurity.PASSWORD
    "SAE" in capabilities -> WifiSecurity.WPA3
    "WEP" in capabilities -> WifiSecurity.WEP
    "OWE_TRANSITION" in capabilities -> WifiSecurity.OPEN
    "OWE" in capabilities -> WifiSecurity.ENHANCED_OPEN
    else -> WifiSecurity.OPEN
}

fun wifiSecurityWords(security: WifiSecurity): String = when (security) {
    WifiSecurity.OPEN, WifiSecurity.ENHANCED_OPEN -> "Open"
    WifiSecurity.WEP -> "WEP"
    WifiSecurity.PASSWORD -> "Password"
    WifiSecurity.WPA3 -> "Password (WPA3)"
    WifiSecurity.ENTERPRISE -> "Work or school sign-in"
}

fun needsWifiPassword(security: WifiSecurity): Boolean =
    security == WifiSecurity.PASSWORD || security == WifiSecurity.WPA3

fun wifiPasswordProblem(security: WifiSecurity, password: String): String? = when (security) {
    WifiSecurity.OPEN, WifiSecurity.ENHANCED_OPEN -> null
    WifiSecurity.WEP -> "WEP networks are too old to join safely."
    WifiSecurity.ENTERPRISE -> "Work and school networks need a sign-in this page cannot do."
    WifiSecurity.PASSWORD -> when {
        password.length == WPA_HEX_KEY_LENGTH && password.all(::isHexDigit) -> null
        password.length < WPA_MIN_LENGTH -> "Wi-Fi passwords have at least $WPA_MIN_LENGTH characters."
        password.length > WPA_MAX_LENGTH -> "Wi-Fi passwords have at most $WPA_MAX_LENGTH characters."
        else -> null
    }
    WifiSecurity.WPA3 -> when {
        password.isEmpty() -> "Type the password first."
        password.length > WPA_MAX_LENGTH -> "Wi-Fi passwords have at most $WPA_MAX_LENGTH characters."
        else -> null
    }
}

private fun isHexDigit(char: Char): Boolean = char in '0'..'9' || char.lowercaseChar() in 'a'..'f'

private const val WPA_MIN_LENGTH = 8
private const val WPA_MAX_LENGTH = 63
private const val WPA_HEX_KEY_LENGTH = 64

fun quoteSsid(ssid: String): String = "\"$ssid\""

/** Android wraps network names in quotes and reports a hidden one as `<unknown ssid>`. */
fun unquoteSsid(reported: String?): String? {
    val name = reported?.removeSurrounding("\"")
    return name?.takeUnless { it.isEmpty() || it == "<unknown ssid>" }
}

data class WifiSighting(val ssid: String, val rssi: Int, val security: WifiSecurity)

data class WifiChoice(
    val ssid: String,
    val rssi: Int,
    val security: WifiSecurity,
    val connected: Boolean,
    val saved: Boolean,
)

fun wifiChoices(sightings: List<WifiSighting>, connectedSsid: String?, saved: Set<String>): List<WifiChoice> =
    sightings
        .filter { it.ssid.isNotBlank() }
        .groupBy { it.ssid }
        .map { (ssid, seen) ->
            val strongest = seen.maxBy { it.rssi }
            WifiChoice(ssid, strongest.rssi, strongest.security, connected = ssid == connectedSsid, saved = ssid in saved)
        }
        .sortedWith(
            compareByDescending<WifiChoice> { it.connected }
                .thenByDescending { it.saved }
                .thenByDescending { it.rssi }
                .thenBy { it.ssid.lowercase() },
        )

fun signalWords(rssiDbm: Int): String = when (signalQuality(rssiDbm)) {
    SignalQuality.EXCELLENT -> "Excellent"
    SignalQuality.GOOD -> "Good"
    SignalQuality.FAIR -> "Fair"
    SignalQuality.WEAK -> "Weak"
}

fun megabitsPerSecond(bytes: Long, millis: Long): Double =
    if (millis <= 0) 0.0 else bytes * 8.0 / 1_000_000 / (millis / 1000.0)

fun formatSpeed(mbps: Double): String =
    if (mbps < 10) "%.1f Mbps".format(Locale.ROOT, mbps) else "${mbps.roundToInt()} Mbps"

/** The picture a connection can carry, by the figures streaming services publish. */
fun speedWords(mbps: Double): String = when {
    mbps >= SPEED_4K -> "Enough for 4K"
    mbps >= SPEED_FULL_HD -> "Enough for full HD"
    mbps >= SPEED_HD -> "Enough for HD"
    else -> "Too slow for streaming"
}

private const val SPEED_4K = 15.0
private const val SPEED_FULL_HD = 5.0
private const val SPEED_HD = 3.0

const val DEFAULT_SPEED_TEST_URL = "https://speed.cloudflare.com/__down?bytes=50000000"

/** Null when the address can be downloaded from. Plain http is refused because Android blocks it. */
fun speedTestUrlProblem(url: String): String? {
    val host = url.removePrefix("https://").substringBefore('/').substringBefore('?').substringBefore(':')
    return when {
        url.any { it.isWhitespace() || it.isISOControl() } -> "The address cannot contain spaces."
        !url.startsWith("https://") -> "The address has to start with https://"
        !isValidHostname(host) -> "The address needs a server name, such as speed.example.com."
        else -> null
    }
}

fun isValidHostname(host: String): Boolean {
    if (host.length > MAX_HOSTNAME_LENGTH) return false
    val labels = host.split('.')
    if (labels.size < 2 || labels.last().all(Char::isDigit)) return false
    return labels.all { label ->
        label.length in 1..MAX_LABEL_LENGTH &&
            label.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' } &&
            !label.startsWith('-') && !label.endsWith('-')
    }
}

private const val MAX_HOSTNAME_LENGTH = 253
private const val MAX_LABEL_LENGTH = 63

enum class PrivateDns { OFF, AUTOMATIC, HOSTNAME }

/** The values Android keeps in its `private_dns_mode` setting. An unset value means automatic. */
fun privateDnsMode(setting: String?): PrivateDns = when (setting) {
    "off" -> PrivateDns.OFF
    "hostname" -> PrivateDns.HOSTNAME
    else -> PrivateDns.AUTOMATIC
}

enum class AccessoryKind(val words: String) {
    HEADPHONES("Headphones"),
    SPEAKER("Speaker"),
    GAMEPAD("Game controller"),
    KEYBOARD("Keyboard"),
    MOUSE("Mouse"),
    REMOTE("Remote"),
    PHONE("Phone"),
    COMPUTER("Computer"),
    OTHER("Device"),
}

fun accessoryKind(deviceClass: Int): AccessoryKind = when (deviceClass and BT_MAJOR_MASK) {
    BT_MAJOR_COMPUTER -> AccessoryKind.COMPUTER
    BT_MAJOR_PHONE -> AccessoryKind.PHONE
    BT_MAJOR_AUDIO_VIDEO -> when (deviceClass and BT_MINOR_MASK) {
        BT_AUDIO_HEADSET, BT_AUDIO_HANDSFREE, BT_AUDIO_HEADPHONES -> AccessoryKind.HEADPHONES
        else -> AccessoryKind.SPEAKER
    }
    BT_MAJOR_PERIPHERAL -> when {
        deviceClass and BT_PERIPHERAL_SUBTYPE_MASK == BT_PERIPHERAL_GAMEPAD -> AccessoryKind.GAMEPAD
        deviceClass and BT_PERIPHERAL_SUBTYPE_MASK == BT_PERIPHERAL_JOYSTICK -> AccessoryKind.GAMEPAD
        deviceClass and BT_PERIPHERAL_SUBTYPE_MASK == BT_PERIPHERAL_REMOTE -> AccessoryKind.REMOTE
        deviceClass and BT_PERIPHERAL_KEYBOARD != 0 -> AccessoryKind.KEYBOARD
        deviceClass and BT_PERIPHERAL_POINTING != 0 -> AccessoryKind.MOUSE
        else -> AccessoryKind.OTHER
    }
    else -> AccessoryKind.OTHER
}

private const val BT_MAJOR_MASK = 0x1F00
private const val BT_MINOR_MASK = 0x00FC
private const val BT_MAJOR_COMPUTER = 0x0100
private const val BT_MAJOR_PHONE = 0x0200
private const val BT_MAJOR_AUDIO_VIDEO = 0x0400
private const val BT_MAJOR_PERIPHERAL = 0x0500
private const val BT_AUDIO_HEADSET = 0x04
private const val BT_AUDIO_HANDSFREE = 0x08
private const val BT_AUDIO_HEADPHONES = 0x18
private const val BT_PERIPHERAL_KEYBOARD = 0x40
private const val BT_PERIPHERAL_POINTING = 0x80
private const val BT_PERIPHERAL_SUBTYPE_MASK = 0x3C
private const val BT_PERIPHERAL_JOYSTICK = 0x04
private const val BT_PERIPHERAL_GAMEPAD = 0x08
private const val BT_PERIPHERAL_REMOTE = 0x0C

enum class PictureScale(val heightDp: Int) { COUCH(540), DESK(720) }

fun densityForScale(shortSidePx: Int, scale: PictureScale): Int = shortSidePx * BASE_DPI / scale.heightDp

private const val BASE_DPI = 160

fun nightLightAlpha(percent: Int): Int = percent.coerceIn(0, 100) * MAX_NIGHT_ALPHA / 100

fun dimAlpha(percent: Int): Int = percent.coerceIn(0, 100) * MAX_DIM_ALPHA / 100

private const val MAX_NIGHT_ALPHA = 96
private const val MAX_DIM_ALPHA = 204

/** The one ARGB colour that looks like the warm layer with the black layer over it, so a single window does both. */
fun pictureTintArgb(nightLightPercent: Int, dimPercent: Int): Int {
    val warm = nightLightAlpha(nightLightPercent) / 255.0
    val dark = dimAlpha(dimPercent) / 255.0
    val alpha = 1 - (1 - warm) * (1 - dark)
    if (alpha == 0.0) return 0
    val share = warm * (1 - dark) / alpha
    val red = (WARM_RED * share).roundToInt()
    val green = (WARM_GREEN * share).roundToInt()
    val blue = (WARM_BLUE * share).roundToInt()
    return ((alpha * 255).roundToInt() shl 24) or (red shl 16) or (green shl 8) or blue
}

private const val WARM_RED = 255
private const val WARM_GREEN = 147
private const val WARM_BLUE = 41

fun volumeCeiling(maxStep: Int, limitPercent: Int): Int =
    (maxStep * limitPercent.coerceIn(0, 100) / 100).coerceIn(minOf(1, maxStep), maxStep)

fun percentOf(part: Int, whole: Int): Int = if (whole <= 0) 0 else (part * 100.0 / whole).roundToInt()

/** Sizes the way Android's own storage screen writes them: units of a thousand, one decimal under ten. */
fun formatBytes(bytes: Long): String {
    if (bytes < BYTE_STEP) return "$bytes B"
    var value = bytes.toDouble()
    var unit = -1
    do {
        value /= BYTE_STEP
        unit++
    } while (value.roundToInt() >= BYTE_STEP && unit < BYTE_UNITS.lastIndex)
    val tenths = (value * 10).roundToInt()
    return if (tenths < 100) "${tenths / 10}.${tenths % 10} ${BYTE_UNITS[unit]}" else "${value.roundToInt()} ${BYTE_UNITS[unit]}"
}

private const val BYTE_STEP = 1000
private val BYTE_UNITS = listOf("kB", "MB", "GB", "TB")

fun accountTypeWords(type: String): String = when (type) {
    "com.google" -> "Google"
    "com.osp.app.signin" -> "Samsung"
    "com.netflix.mediaclient" -> "Netflix"
    "com.amazon.account" -> "Amazon"
    "com.spotify.music" -> "Spotify"
    "com.microsoft.workaccount" -> "Microsoft"
    else -> type
}

fun formatUtcOffset(offsetMinutes: Int): String {
    if (offsetMinutes == 0) return "UTC"
    val sign = if (offsetMinutes < 0) "-" else "+"
    val hours = abs(offsetMinutes) / 60
    val minutes = abs(offsetMinutes) % 60
    return if (minutes == 0) "UTC$sign$hours" else "UTC$sign$hours:%02d".format(Locale.ROOT, minutes)
}

fun timeZoneCity(id: String): String = id.substringAfterLast('/').replace('_', ' ')

data class ZoneOption(val id: String, val offsetMinutes: Int)

fun zoneWords(zone: ZoneOption): String = "${timeZoneCity(zone.id)} (${formatUtcOffset(zone.offsetMinutes)})"

/** Fixed-offset aliases such as Etc/GMT+5 are left out: they mean nothing to someone choosing where they live. */
fun searchTimeZones(zones: List<ZoneOption>, query: String, limit: Int): List<ZoneOption> {
    val wanted = query.trim().lowercase().replace(' ', '_')
    return zones
        .filter { '/' in it.id && ZONE_ALIAS_PREFIXES.none(it.id::startsWith) }
        .filter { wanted.isEmpty() || wanted in it.id.lowercase() }
        .sortedWith(compareBy<ZoneOption> { it.offsetMinutes }.thenBy { timeZoneCity(it.id) })
        .take(limit)
}

private val ZONE_ALIAS_PREFIXES = listOf("Etc/", "SystemV/")

enum class TextSize(val scale: Float, val words: String) {
    SMALL(0.85f, "Small"),
    NORMAL(1f, "Normal"),
    LARGE(1.15f, "Large"),
    LARGEST(1.3f, "Largest"),
}

fun batteryHealthWords(code: Int): String = when (code) {
    2 -> "Good"
    3 -> "Overheated"
    4 -> "Worn out"
    5 -> "Over voltage"
    6 -> "Failed"
    7 -> "Too cold"
    else -> "Unknown"
}

fun batteryHeatVerdict(celsius: Float): Verdict = when {
    celsius >= HEAT_FAIL_CELSIUS -> Verdict.FAIL
    celsius >= HEAT_WARN_CELSIUS -> Verdict.WARN
    else -> Verdict.PASS
}

fun formatDuration(millis: Long): String {
    val minutes = millis / 60_000
    val hours = minutes / 60
    val days = hours / 24
    return when {
        days > 0 -> "$days d ${hours % 24} h"
        hours > 0 -> "$hours h ${minutes % 60} min"
        else -> "$minutes min"
    }
}

fun describeStoredFile(path: String): String = when {
    path.endsWith("paired.bin") -> "Paired remotes, sealed with a key that never leaves this phone"
    path.endsWith("heat.csv") -> "One day of battery temperatures"
    path.endsWith("stick.preferences_pb") -> "This TV's name and picture route"
    path.endsWith("system.preferences_pb") -> "Choices made on these settings pages"
    path.startsWith("datastore/") -> "Settings"
    else -> "Working data"
}

fun tailLines(text: String, count: Int, width: Int): List<String> =
    text.lineSequence().filter { it.isNotBlank() }.toList().takeLast(count).map { it.take(width) }
