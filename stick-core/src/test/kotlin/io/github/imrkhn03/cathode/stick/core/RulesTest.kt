package io.github.imrkhn03.cathode.stick.core

import io.github.imrkhn03.cathode.protocol.AppCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    @Test
    fun `a phone with a screen plugged in is the TV`() {
        assertEquals(AppRole.TV, decideRole(externalDisplay = true, deviceOwner = false, RolePreference.AUTO))
        assertEquals(AppRole.TV, decideRole(externalDisplay = true, deviceOwner = true, RolePreference.AUTO))
    }

    @Test
    fun `a provisioned stick with nothing plugged in waits in standby`() {
        assertEquals(AppRole.STANDBY, decideRole(externalDisplay = false, deviceOwner = true, RolePreference.AUTO))
    }

    @Test
    fun `an ordinary phone is a remote`() {
        assertEquals(AppRole.REMOTE, decideRole(externalDisplay = false, deviceOwner = false, RolePreference.AUTO))
    }

    @Test
    fun `a manual choice wins over detection`() {
        assertEquals(AppRole.REMOTE, decideRole(externalDisplay = true, deviceOwner = true, RolePreference.REMOTE))
        assertEquals(AppRole.TV, decideRole(externalDisplay = false, deviceOwner = false, RolePreference.TV))
    }

    @Test
    fun `extended display is used when apps can launch on the monitor`() {
        val facts = DisplayFacts(dexActive = false, canLaunchOnExternal = true)
        assertEquals(DisplayStrategy.EXTENDED, chooseStrategy(facts, StrategyPreference.AUTO))
    }

    @Test
    fun `dex is used when samsung has taken the display over`() {
        val facts = DisplayFacts(dexActive = true, canLaunchOnExternal = true)
        assertEquals(DisplayStrategy.DEX, chooseStrategy(facts, StrategyPreference.AUTO))
    }

    @Test
    fun `mirroring is the fallback`() {
        val facts = DisplayFacts(dexActive = false, canLaunchOnExternal = false)
        assertEquals(DisplayStrategy.MIRROR, chooseStrategy(facts, StrategyPreference.AUTO))
    }

    @Test
    fun `a forced strategy is respected`() {
        val facts = DisplayFacts(dexActive = false, canLaunchOnExternal = true)
        assertEquals(DisplayStrategy.MIRROR, chooseStrategy(facts, StrategyPreference.MIRROR))
    }

    @Test
    fun `a 1440p monitor mirrors at a 960 by 540 dp layout`() {
        assertEquals(MirrorOverride(width = 1440, height = 2560, density = 426), mirrorOverrideFor(2560, 1440))
    }

    @Test
    fun `a 1080p monitor mirrors at density 320`() {
        assertEquals(MirrorOverride(width = 1080, height = 1920, density = 320), mirrorOverrideFor(1920, 1080))
    }

    @Test
    fun `the sharpest mode wins, then the fastest`() {
        val modes = listOf(
            DisplayModeOption(1, 2560, 1440, 60f),
            DisplayModeOption(2, 1920, 1080, 240f),
            DisplayModeOption(3, 2560, 1440, 75f),
        )
        assertEquals(3, bestMode(modes)?.id)
        assertNull(bestMode(emptyList()))
    }

    @Test
    fun `known streaming and music apps are sorted into their tabs`() {
        assertEquals(AppCategory.STREAMING, categorize("com.netflix.mediaclient", SystemAppCategory.OTHER))
        assertEquals(AppCategory.MUSIC, categorize("com.spotify.music", SystemAppCategory.OTHER))
    }

    @Test
    fun `video call apps get their own row whatever they declare`() {
        assertEquals(AppCategory.CALLS, categorize("com.whatsapp", SystemAppCategory.OTHER))
        assertEquals(AppCategory.CALLS, categorize("us.zoom.videomeetings", SystemAppCategory.VIDEO))
        assertEquals(AppCategory.CALLS, categorize("com.google.android.apps.tachyon", SystemAppCategory.OTHER))
    }

    @Test
    fun `wifi strength is put into words at the usual thresholds`() {
        assertEquals(SignalQuality.EXCELLENT, signalQuality(-50))
        assertEquals(SignalQuality.GOOD, signalQuality(-67))
        assertEquals(SignalQuality.FAIR, signalQuality(-70))
        assertEquals(SignalQuality.WEAK, signalQuality(-80))
    }

    @Test
    fun `unknown apps follow what they declare`() {
        assertEquals(AppCategory.STREAMING, categorize("com.example.video", SystemAppCategory.VIDEO))
        assertEquals(AppCategory.GAMES, categorize("com.example.game", SystemAppCategory.GAME))
        assertEquals(AppCategory.OTHER, categorize("com.example.notes", SystemAppCategory.OTHER))
    }

    @Test
    fun `web links and app deep links may be opened`() {
        assertTrue(isOpenableUri("https://www.netflix.com/title/80057281"))
        assertTrue(isOpenableUri("spotify:album:4aawyAB9vmqN3uQ7FjRGTy"))
        assertTrue(isOpenableUri("vnd.youtube://watch?v=abc"))
    }

    @Test
    fun `links that reach into the phone or smuggle an intent may not`() {
        for (uri in listOf("file:///data/x", "content://media/1", "intent://x#Intent;end", "JAVASCRIPT:alert(1)", "data:text/html,x")) {
            assertFalse(uri, isOpenableUri(uri))
        }
    }

    @Test
    fun `text that is not a link may not be opened`() {
        for (uri in listOf("", "netflix", "://x", "ht tp://x", "https://x\ny", "1http://x", "x".repeat(5000))) {
            assertFalse(uri.take(20), isOpenableUri(uri))
        }
    }
}
