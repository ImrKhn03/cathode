package io.github.imrkhn03.cathode.adapters

import io.github.imrkhn03.cathode.protocol.AppCategory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltInCatalogueTest {
    private val catalogue = AdapterLoader.builtIn()

    private val shortlist = mapOf(
        "YouTube" to "com.google.android.youtube",
        "SmartTube" to "com.teamsmart.videomanager.tv",
        "Netflix" to "com.netflix.mediaclient",
        "Prime Video" to "com.amazon.avod.thirdpartyclient",
        "JioHotstar" to "in.startv.hotstar",
        "Crunchyroll" to "com.crunchyroll.crunchyroid",
        "Spotify" to "com.spotify.music",
        "Jellyfin" to "org.jellyfin.mobile",
        "Plex" to "com.plexapp.android",
        "Kodi" to "org.xbmc.kodi",
        "VLC" to "org.videolan.vlc",
        "TV Bro" to "com.phlox.tvwebbrowser",
        "Steam Link" to "com.valvesoftware.steamlink",
        "Moonlight" to "com.limelight",
        "Xbox" to "com.gamepass",
        "RetroArch" to "com.retroarch",
        "Google Meet" to "com.google.android.apps.tachyon",
        "WhatsApp" to "com.whatsapp",
        "AirScreen" to "com.ionitech.airscreen",
        "Home Assistant" to "io.homeassistant.companion.android",
    )

    private fun rawAdapters(): List<JsonObject> {
        val text = checkNotNull(javaClass.getResourceAsStream("/io/github/imrkhn03/cathode/adapters/builtin.json")).use { it.readBytes().decodeToString() }
        return Json.parseToJsonElement(text).jsonObject.getValue("adapters").jsonArray.map { it.jsonObject }
    }

    @Test
    fun `the built-in bundle parses and holds every shortlist app under its real package`() {
        assertEquals(shortlist, catalogue.adapters.associate { it.name to it.packageName })
    }

    @Test
    fun `every shortlist app has a store page`() {
        assertEquals(shortlist.values.toSet(), catalogue.listed.map { it.packageName }.toSet())
    }

    @Test
    fun `youtube carries the tv web route`() {
        assertEquals("https://www.youtube.com/tv", catalogue.find("com.google.android.youtube")?.display?.webRoute)
    }

    @Test
    fun `a tv build resolves to the same adapter as the phone build`() {
        assertEquals("Netflix", catalogue.find("com.netflix.ninja")?.name)
        assertEquals("Prime Video", catalogue.find("com.amazon.amazonvideo.livingroom")?.name)
        assertEquals("Spotify", catalogue.find("com.spotify.tv.android")?.name)
        assertEquals("Jellyfin", catalogue.find("org.jellyfin.androidtv")?.name)
        assertEquals("YouTube", catalogue.find("com.google.android.youtube.tv")?.name)
    }

    @Test
    fun `every built-in link states whether it is verified`() {
        val links = rawAdapters().flatMap { adapter ->
            val declared = adapter["links"]?.jsonObject ?: return@flatMap emptyList()
            declared.map { (kind, link) -> "${adapter["packageName"]} $kind" to link.jsonObject }
        }
        assertTrue(links.isNotEmpty())
        for ((name, link) in links) assertTrue(name, "verified" in link)
    }

    @Test
    fun `netflix is level 3 and presses skip intro, skip recap, next episode and the still watching prompt`() {
        val netflix = checkNotNull(catalogue.find("com.netflix.mediaclient"))
        assertEquals(AdapterLevel.FEELS_NATIVE, netflix.level)
        assertEquals(
            setOf(AutoPress.SKIP_INTRO, AutoPress.SKIP_RECAP, AutoPress.NEXT_EPISODE, AutoPress.STILL_WATCHING),
            netflix.selectors.rules.map { it.kind }.toSet(),
        )
        assertNotNull(netflix.selectors.profile)
    }

    @Test
    fun `the built-in netflix adapter skips an intro on a real-looking player screen`() {
        val netflix = checkNotNull(catalogue.find("com.netflix.mediaclient"))
        val player = UiSnapshot("com.netflix.mediaclient", screen(node(text = "Skip Intro", clickable = true)))
        val step = automate(player, netflix, AutomationSettings(), AutomationState(), nowMs = 0)
        assertEquals(listOf(AutoPress.SKIP_INTRO), step.actions.map { (it as AutoAction.Click).kind })
    }

    @Test
    fun `prime video and jiohotstar are at least level 2`() {
        for (packageName in listOf("com.amazon.avod.thirdpartyclient", "in.startv.hotstar")) {
            assertTrue(packageName, checkNotNull(catalogue.find(packageName)).level.number >= 2)
        }
    }

    @Test
    fun `controller-first games are filed under games and badged as needing a controller`() {
        for (packageName in listOf("com.valvesoftware.steamlink", "com.limelight", "com.gamepass", "com.retroarch")) {
            val adapter = checkNotNull(catalogue.find(packageName))
            assertEquals(packageName, AppCategory.GAMES, adapter.category)
            assertEquals(packageName, CompatibilityBadge.NEEDS_CONTROLLER, adapter.store?.badge)
        }
    }

    @Test
    fun `meet and whatsapp are video call apps and stay out of the streaming tab`() {
        for (packageName in listOf("com.google.android.apps.tachyon", "com.whatsapp")) {
            val adapter = checkNotNull(catalogue.find(packageName))
            assertEquals(packageName, AppCategory.CALLS, adapter.category)
        }
    }

    @Test
    fun `spotify is music and searches through its own uri scheme`() {
        val spotify = checkNotNull(catalogue.find("com.spotify.music"))
        assertEquals(AppCategory.MUSIC, spotify.category)
        assertEquals("spotify:search:daft%20punk", spotify.searchIntent("daft punk")?.uri)
    }

    @Test
    fun `smarttube installs from its release page because it is not on the play store`() {
        val route = catalogue.find("com.teamsmart.videomanager.tv")?.store?.install
        assertTrue(route is InstallRoute.DirectApk)
        assertTrue((route as InstallRoute.DirectApk).apkUrl.startsWith("https://github.com/yuliskov/SmartTube/releases/"))
    }

    @Test
    fun `the store has the plan's collections in order`() {
        assertEquals(
            listOf("Best on this TV", "Streaming", "Music", "Games for a controller", "Tools", "New in the catalogue"),
            catalogue.collections.map { it.title },
        )
        assertTrue(catalogue.collections.all { it.apps.isNotEmpty() })
    }
}
