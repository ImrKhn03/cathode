package io.github.imrkhn03.cathode.stick.core

import io.github.imrkhn03.cathode.protocol.AppCategory

enum class AppRole { TV, REMOTE, STANDBY }

enum class RolePreference { AUTO, TV, REMOTE }

/**
 * A phone with a screen plugged in is the TV. A provisioned stick with nothing plugged in waits in
 * standby, because nobody is holding it. Any other phone is a remote.
 */
fun decideRole(externalDisplay: Boolean, deviceOwner: Boolean, preference: RolePreference): AppRole =
    when (preference) {
        RolePreference.TV -> AppRole.TV
        RolePreference.REMOTE -> AppRole.REMOTE
        RolePreference.AUTO -> when {
            externalDisplay -> AppRole.TV
            deviceOwner -> AppRole.STANDBY
            else -> AppRole.REMOTE
        }
    }

enum class DisplayStrategy { EXTENDED, DEX, MIRROR }

enum class StrategyPreference { AUTO, EXTENDED, DEX, MIRROR }

data class DisplayFacts(
    val dexActive: Boolean,
    val canLaunchOnExternal: Boolean,
)

/**
 * Extended is first because the monitor then runs at its own resolution with the phone panel dark.
 * DeX wins when Samsung has already taken the display over. Mirroring is the fallback that always works.
 */
fun chooseStrategy(facts: DisplayFacts, preference: StrategyPreference): DisplayStrategy =
    when (preference) {
        StrategyPreference.EXTENDED -> DisplayStrategy.EXTENDED
        StrategyPreference.DEX -> DisplayStrategy.DEX
        StrategyPreference.MIRROR -> DisplayStrategy.MIRROR
        StrategyPreference.AUTO -> when {
            facts.dexActive -> DisplayStrategy.DEX
            facts.canLaunchOnExternal -> DisplayStrategy.EXTENDED
            else -> DisplayStrategy.MIRROR
        }
    }

data class MirrorOverride(val width: Int, val height: Int, val density: Int)

/**
 * The size and density to force on the phone display so a mirrored picture fills the monitor at a
 * 540dp-tall TV layout. Width is the short side because the panel is portrait-native.
 */
fun mirrorOverrideFor(monitorWidth: Int, monitorHeight: Int): MirrorOverride {
    val short = minOf(monitorWidth, monitorHeight)
    val long = maxOf(monitorWidth, monitorHeight)
    return MirrorOverride(width = short, height = long, density = short * BASE_DENSITY / TV_HEIGHT_DP)
}

private const val BASE_DENSITY = 160
private const val TV_HEIGHT_DP = 540

data class DisplayModeOption(val id: Int, val width: Int, val height: Int, val refreshRate: Float)

/** The sharpest mode first, then the smoothest. Above 60 Hz is used whenever the monitor offers it. */
fun bestMode(modes: List<DisplayModeOption>): DisplayModeOption? =
    modes.maxWithOrNull(compareBy<DisplayModeOption> { it.width.toLong() * it.height }.thenBy { it.refreshRate })

private val STREAMING_APPS = setOf(
    "com.netflix.mediaclient",
    "com.netflix.ninja",
    "com.amazon.avod.thirdpartyclient",
    "com.amazon.amazonvideo.livingroom",
    "com.disney.disneyplus",
    "in.startv.hotstar",
    "com.jio.media.ondemand",
    "com.jio.jioplay.tv",
    "com.sonyliv",
    "com.graymatrix.did",
    "com.google.android.youtube",
    "com.google.android.youtube.tv",
    "com.google.android.videos",
    "com.apple.atve.androidtv.appletv",
    "tv.twitch.android.app",
    "com.wbd.stream",
    "com.hbo.hbonow",
    "com.plexapp.android",
    "org.videolan.vlc",
    "org.jellyfin.mobile",
    "org.jellyfin.androidtv",
    "com.mxtech.videoplayer.ad",
    "com.tubitv",
    "com.crunchyroll.crunchyroid",
    "com.mubi",
    "bbc.iplayer.android",
    "tv.pluto.android",
    "com.hulu.plus",
    "com.peacocktv.peacockandroid",
    "com.cbs.app",
)

private val MUSIC_APPS = setOf(
    "com.spotify.music",
    "com.spotify.tv.android",
    "com.google.android.apps.youtube.music",
    "com.apple.android.music",
    "com.jio.media.jiobeats",
    "com.gaana",
    "com.amazon.mp3",
    "com.bsbportal.music",
    "deezer.android.app",
    "com.soundcloud.android",
    "com.aspiro.tidal",
)

private val CALL_APPS = setOf(
    "com.google.android.apps.tachyon",
    "com.google.android.apps.meetings",
    "com.whatsapp",
    "com.whatsapp.w4b",
    "us.zoom.videomeetings",
    "com.microsoft.teams",
    "com.skype.raider",
    "org.telegram.messenger",
    "org.thoughtcrime.securesms",
    "com.facebook.orca",
    "jp.naver.line.android",
    "com.viber.voip",
)

enum class SystemAppCategory { GAME, AUDIO, VIDEO, OTHER }

fun categorize(packageName: String, system: SystemAppCategory): AppCategory = when {
    packageName in STREAMING_APPS -> AppCategory.STREAMING
    packageName in MUSIC_APPS -> AppCategory.MUSIC
    packageName in CALL_APPS -> AppCategory.CALLS
    system == SystemAppCategory.VIDEO -> AppCategory.STREAMING
    system == SystemAppCategory.AUDIO -> AppCategory.MUSIC
    system == SystemAppCategory.GAME -> AppCategory.GAMES
    else -> AppCategory.OTHER
}

enum class SignalQuality { EXCELLENT, GOOD, FAIR, WEAK }

/** Wi-Fi strength in words. 1440p streams want GOOD or better. */
fun signalQuality(rssiDbm: Int): SignalQuality = when {
    rssiDbm >= -55 -> SignalQuality.EXCELLENT
    rssiDbm >= -67 -> SignalQuality.GOOD
    rssiDbm >= -75 -> SignalQuality.FAIR
    else -> SignalQuality.WEAK
}

private val LOCAL_ONLY_SCHEMES = setOf("file", "content", "intent", "javascript", "data", "android-app", "android.resource")

/**
 * Links a remote may ask the TV to open. Schemes that reach into the phone's own files or carry a whole
 * intent are refused, because the sender chooses the target and the TV would open it with its own rights.
 */
fun isOpenableUri(uri: String): Boolean {
    if (uri.length > MAX_URI_LENGTH || uri.any { it.isISOControl() || it.isWhitespace() }) return false
    val scheme = uri.substringBefore(':', missingDelimiterValue = "").lowercase()
    if (scheme.isEmpty() || !scheme.first().isLetter()) return false
    if (!scheme.all { it.isLetterOrDigit() || it in "+-." }) return false
    return scheme !in LOCAL_ONLY_SCHEMES
}

private const val MAX_URI_LENGTH = 4096
