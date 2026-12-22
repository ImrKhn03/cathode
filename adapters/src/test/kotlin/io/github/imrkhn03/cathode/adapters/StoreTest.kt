package io.github.imrkhn03.cathode.adapters

import io.github.imrkhn03.cathode.protocol.AppCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreTest {
    private val apkRoute = InstallRoute.DirectApk("https://example.com/releases/tube.apk", "https://example.com/releases")

    private val films = AppAdapter(
        packageName = "com.example.films",
        name = "Films",
        alternativePackages = listOf("com.example.films.tv"),
        category = AppCategory.STREAMING,
        brandColor = "#E50914",
        voiceAliases = listOf("movie night"),
        links = AppLinks(search = IntentSpec("https://example.com/search?q={query}")),
        store = listing(InstallRoute.PlayStore("com.example.films"), "Films and series for the whole family.", versionCode = 50),
    )
    private val tube = AppAdapter(
        packageName = "com.example.tube",
        name = "OpenTube",
        category = AppCategory.STREAMING,
        store = listing(apkRoute, "An open-source video client.", versionCode = 12, versionName = "1.2", changes = "Faster seeking."),
    )
    private val arcade = AppAdapter(
        packageName = "com.example.arcade",
        name = "Arcade",
        category = AppCategory.GAMES,
        store = listing(InstallRoute.PlayStore("com.example.arcade"), "Classic games.", CompatibilityBadge.NEEDS_CONTROLLER),
    )
    private val filmClub = AppAdapter(
        packageName = "com.example.club",
        name = "Club for Films",
        category = AppCategory.OTHER,
        store = listing(InstallRoute.PlayStore("com.example.club"), "Reviews and lists.", CompatibilityBadge.WORKS_WITH_CURSOR),
    )
    private val unlisted = AppAdapter(packageName = "com.example.hidden", name = "Films Internal")

    private val catalogue = Catalogue(
        adapters = listOf(filmClub, films, tube, arcade, unlisted),
        collections = listOf(
            StoreCollection("best", "Best on this TV", listOf("com.example.films", "com.example.arcade")),
            StoreCollection("games", "Games for a controller", listOf("com.example.arcade")),
        ),
    )

    @Test
    fun `collections come back in order with their apps`() {
        val collections = catalogue.storeCollections(emptyList())
        assertEquals(listOf("Best on this TV", "Games for a controller"), collections.map { it.title })
        assertEquals(listOf("Films", "Arcade"), collections.first().apps.map { it.name })
    }

    @Test
    fun `an app summary carries what a tile needs`() {
        val summary = catalogue.storeCollections(emptyList()).first().apps.first()
        assertEquals(
            AppSummary("com.example.films", "Films", AppCategory.STREAMING, CompatibilityBadge.DPAD_READY, "#E50914", level = 2, installed = false),
            summary,
        )
    }

    @Test
    fun `an app counts as installed when any of its builds is on the phone`() {
        val phoneBuild = catalogue.storeCollections(listOf(installed("com.example.films", "Films")))
        val tvBuild = catalogue.storeCollections(listOf(installed("com.example.films.tv", "Films TV")))
        assertTrue(phoneBuild.first().apps.first().installed)
        assertTrue(tvBuild.first().apps.first().installed)
        assertFalse(tvBuild.first().apps.last().installed)
    }

    @Test
    fun `an app page carries the description, badge and install route`() {
        val page = checkNotNull(catalogue.appPage("com.example.arcade", emptyList()))
        assertEquals("Classic games.", page.description)
        assertEquals(CompatibilityBadge.NEEDS_CONTROLLER, page.summary.badge)
        assertEquals(InstallRoute.PlayStore("com.example.arcade"), page.install)
        assertNull(page.installedVersionCode)
        assertNull(page.update)
    }

    @Test
    fun `an open-source app's page installs from its release page`() {
        assertEquals(apkRoute, catalogue.appPage("com.example.tube", emptyList())?.install)
    }

    @Test
    fun `an app page shows the installed version and a waiting update`() {
        val page = checkNotNull(catalogue.appPage("com.example.tube", listOf(installed("com.example.tube", "OpenTube", versionCode = 10))))
        assertEquals(10L, page.installedVersionCode)
        assertEquals(12L, page.update?.availableVersionCode)
    }

    @Test
    fun `there is no page for an app outside the store`() {
        assertNull(catalogue.appPage("com.example.unknown", emptyList()))
        assertNull(catalogue.appPage("com.example.hidden", emptyList()))
    }

    @Test
    fun `search finds an app by name whatever the case`() {
        assertEquals(listOf("Arcade"), catalogue.searchStore("ARCADE", emptyList()).results.map { it.name })
    }

    @Test
    fun `search finds an app by voice alias, description or category`() {
        assertEquals(listOf("Films"), catalogue.searchStore("movie night", emptyList()).results.map { it.name })
        assertEquals(listOf("OpenTube"), catalogue.searchStore("open-source", emptyList()).results.map { it.name })
        assertEquals(listOf("Arcade"), catalogue.searchStore("games", emptyList()).results.map { it.name })
    }

    @Test
    fun `every word of the search must be found`() {
        assertEquals(listOf("Films"), catalogue.searchStore("films family", emptyList()).results.map { it.name })
        assertEquals(emptyList<String>(), catalogue.searchStore("films cricket", emptyList()).results.map { it.name })
    }

    @Test
    fun `a name that starts with the words comes before one that only contains them`() {
        assertEquals(listOf("Films", "Club for Films"), catalogue.searchStore("films", emptyList()).results.map { it.name })
    }

    @Test
    fun `apps without a store listing are not found`() {
        assertTrue(catalogue.searchStore("internal", emptyList()).results.isEmpty())
    }

    @Test
    fun `a search with results does not offer the play store`() {
        assertNull(catalogue.searchStore("arcade", emptyList()).playStoreUri)
    }

    @Test
    fun `a search the catalogue cannot answer falls through to a play store search for the same words`() {
        val search = catalogue.searchStore("  Disney  Plus & more ", emptyList())
        assertTrue(search.results.isEmpty())
        assertEquals("market://search?q=Disney%20Plus%20%26%20more", search.playStoreUri)
    }

    @Test
    fun `an empty search finds nothing and goes nowhere`() {
        assertEquals(StoreSearch(emptyList(), null), catalogue.searchStore("   ", emptyList()))
    }

    @Test
    fun `an update is offered when the catalogue has a newer version of a non-play app`() {
        val updates = catalogue.storeUpdates(listOf(installed("com.example.tube", "OpenTube", versionCode = 10)))
        assertEquals(
            listOf(AppUpdate("com.example.tube", "OpenTube", 10, 12, "1.2", "Faster seeking.", apkRoute)),
            updates,
        )
    }

    @Test
    fun `an app that is current or ahead has no update`() {
        assertTrue(catalogue.storeUpdates(listOf(installed("com.example.tube", "OpenTube", versionCode = 12))).isEmpty())
        assertTrue(catalogue.storeUpdates(listOf(installed("com.example.tube", "OpenTube", versionCode = 13))).isEmpty())
    }

    @Test
    fun `play store apps are left to the play store`() {
        assertTrue(catalogue.storeUpdates(listOf(installed("com.example.films", "Films", versionCode = 1))).isEmpty())
    }

    @Test
    fun `apps that are not installed or not in the catalogue have no update`() {
        assertTrue(catalogue.storeUpdates(emptyList()).isEmpty())
        assertTrue(catalogue.storeUpdates(listOf(installed("com.example.unknown", "Unknown", versionCode = 1))).isEmpty())
    }

    @Test
    fun `a non-play app whose catalogue entry names no version is not compared`() {
        val unversioned = Catalogue(listOf(tube.copy(store = listing(apkRoute))))
        assertTrue(unversioned.storeUpdates(listOf(installed("com.example.tube", "OpenTube", versionCode = 1))).isEmpty())
    }
}
