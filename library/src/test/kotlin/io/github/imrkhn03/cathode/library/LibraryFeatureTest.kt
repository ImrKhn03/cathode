package io.github.imrkhn03.cathode.library

import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.pairing.allows
import io.github.imrkhn03.cathode.protocol.AppCategory
import io.github.imrkhn03.cathode.protocol.AppEntry
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryFeatureTest {
    private val tv = TestLibrary(
        searchSources = listOf(AppSearchSource { listOf(AppEntry("com.netflix.mediaclient", "Netflix", AppCategory.STREAMING)) }),
    )
    private val feature = tv.libraryFeature

    private suspend fun call(action: String, vararg args: Pair<String, Any?>): JsonObject =
        feature.call(HOUSEHOLD, action, args(*args)).jsonObject

    private fun args(vararg args: Pair<String, Any?>): JsonObject = buildJsonObject {
        args.forEach { (name, value) ->
            when (value) {
                is JsonElement -> put(name, value)
                is Number -> put(name, value)
                is Boolean -> put(name, value)
                else -> put(name, value?.toString())
            }
        }
    }

    private fun JsonObject.titles(): List<String> =
        getValue("items").jsonArray.map { it.jsonObject.getValue("title").jsonObject.getValue("title").jsonPrimitive.content }

    private fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.content

    @Test
    fun `reads are open to guests, watchlist edits to the household and backups to managers`() {
        val reads = listOf("search", "title", "season", "trending", "watchlist", "continueWatching", "homeRows", "stats")
        val edits = listOf("watchlistAdd", "watchlistRemove", "watchlistMove", "setHomeRows")
        val admin = listOf("exportBackup", "importBackup")

        reads.forEach { assertEquals(it, Permission.READ, feature.permission(it)) }
        edits.forEach { assertEquals(it, Permission.LAUNCH, feature.permission(it)) }
        admin.forEach { assertEquals(it, Permission.MANAGE, feature.permission(it)) }
        assertNull(feature.permission("format"))
        assertTrue(DeviceRole.GUEST.allows(feature.permission("search")!!))
        assertFalse(DeviceRole.GUEST.allows(feature.permission("watchlistAdd")!!))
        assertFalse(DeviceRole.GUEST.allows(feature.permission("exportBackup")!!))
    }

    @Test
    fun `search returns typed results from every source`() = runTest {
        val outcome = call("search", "query" to "net")

        val results = outcome.getValue("results").jsonArray.map { it.jsonObject }
        assertEquals("net", outcome.text("query"))
        assertEquals(listOf("app", "link"), results.map { it.text("type") })
        assertEquals("Netflix", results[0].getValue("app").jsonObject.text("label"))
        assertEquals("https://www.youtube.com/results?search_query=net", results[1].text("uri"))
    }

    @Test
    fun `search finds titles and people by id the remote can open`() = runTest {
        val results = call("search", "query" to "dune").getValue("results").jsonArray.map { it.jsonObject }

        assertEquals("title", results[0].text("type"))
        assertEquals("film:438631", results[0].getValue("title").jsonObject.text("id"))
    }

    @Test
    fun `search still answers when the catalogue is down and says what is missing`() = runTest {
        tv.titles.failure = TitleFailure.UNAVAILABLE

        val outcome = call("search", "query" to "netflix")

        assertEquals(listOf(JsonPrimitive("titles")), outcome.getValue("failedSources").jsonArray.toList())
        assertEquals("app", outcome.getValue("results").jsonArray.first().jsonObject.text("type"))
    }

    @Test
    fun `a search needs a query of sensible length`() = runTest {
        refusedWith(ErrorCode.BAD_REQUEST) { call("search") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("search", "query" to "   ") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("search", "query" to 7) }
        refusedWith(ErrorCode.BAD_REQUEST) { call("search", "query" to "x".repeat(201)) }
    }

    @Test
    fun `a title page has the details, where to watch with its credit, and what each play button searches for`() = runTest {
        val page = call("title", "id" to "film:603")

        assertEquals("The Matrix", page.getValue("details").jsonObject.getValue("summary").jsonObject.text("title"))
        val watch = page.getValue("whereToWatch").jsonObject
        assertEquals("IN", watch.text("region"))
        assertEquals(JUSTWATCH_ATTRIBUTION, watch.text("attribution"))
        assertEquals(
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("providerId", 8)
                        put("provider", "Netflix")
                        put("query", "The Matrix")
                    },
                )
            },
            page.getValue("playOn"),
        )
        assertFalse(page.getValue("inWatchlist").jsonPrimitive.boolean)
    }

    @Test
    fun `a title page asks for the region it is given`() = runTest {
        assertEquals("US", call("title", "id" to "film:603", "region" to "us").getValue("whereToWatch").jsonObject.text("region"))
        refusedWith(ErrorCode.BAD_REQUEST) { call("title", "id" to "film:603", "region" to "India") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("title", "id" to "film:603", "region" to "1N") }
    }

    @Test
    fun `a title page survives a failed where to watch lookup`() = runTest {
        tv.titles.providersFail = true

        val page = call("title", "id" to "film:603")

        assertEquals("The Matrix", page.getValue("details").jsonObject.getValue("summary").jsonObject.text("title"))
        assertNull(page["whereToWatch"])
        assertTrue(page.getValue("playOn").jsonArray.isEmpty())
    }

    @Test
    fun `title errors reach the remote as not found, unavailable or bad request`() = runTest {
        refusedWith(ErrorCode.NOT_FOUND) { call("title", "id" to "film:999") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("title", "id" to "603") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("title") }
        refusedWith(ErrorCode.NOT_FOUND) { call("rewind") }

        tv.titles.failure = TitleFailure.NO_KEY
        refusedWith(ErrorCode.UNAVAILABLE) { call("title", "id" to "film:603") }
        refusedWith(ErrorCode.UNAVAILABLE) { call("trending") }
    }

    @Test
    fun `a season lists episodes, and only shows have seasons`() = runTest {
        val season = call("season", "id" to "show:66732", "season" to 2)

        assertEquals("Season 2", season.text("name"))
        assertEquals("Pilot", season.getValue("episodes").jsonArray.single().jsonObject.text("name"))
        refusedWith(ErrorCode.BAD_REQUEST) { call("season", "id" to "film:603", "season" to 1) }
        refusedWith(ErrorCode.BAD_REQUEST) { call("season", "id" to "show:66732") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("season", "id" to "show:66732", "season" to -1) }
        refusedWith(ErrorCode.BAD_REQUEST) { call("season", "id" to "show:66732", "season" to "two") }
    }

    @Test
    fun `trending lists titles`() = runTest {
        val titles = call("trending").getValue("titles").jsonArray.map { it.jsonObject.text("title") }

        assertEquals(listOf("Dune", "Stranger Things"), titles)
    }

    @Test
    fun `the watchlist is edited from the remote with the catalogue's own title data`() = runTest {
        assertTrue(call("watchlistAdd", "id" to "film:603").getValue("added").jsonPrimitive.boolean)
        val added = call("watchlistAdd", "id" to "show:66732")
        assertEquals(listOf("Stranger Things", "The Matrix"), added.titles())

        assertFalse(call("watchlistAdd", "id" to "film:603").getValue("added").jsonPrimitive.boolean)
        assertEquals(listOf("The Matrix", "Stranger Things"), call("watchlistMove", "id" to "film:603", "to" to 0).titles())
        assertEquals(listOf("The Matrix"), call("watchlistRemove", "id" to "show:66732").titles())
        assertEquals(listOf("The Matrix"), call("watchlist").titles())
        assertEquals(listOf(MATRIX), tv.library.watchlists.list("main").map { it.title })
        assertTrue(call("title", "id" to "film:603").getValue("inWatchlist").jsonPrimitive.boolean)
    }

    @Test
    fun `watchlist edits are refused for unknown titles and bad arguments`() = runTest {
        call("watchlistAdd", "id" to "film:603")

        refusedWith(ErrorCode.NOT_FOUND) { call("watchlistAdd", "id" to "film:999") }
        refusedWith(ErrorCode.NOT_FOUND) { call("watchlistRemove", "id" to "film:438631") }
        refusedWith(ErrorCode.NOT_FOUND) { call("watchlistMove", "id" to "film:438631", "to" to 0) }
        refusedWith(ErrorCode.BAD_REQUEST) { call("watchlistMove", "id" to "film:603", "to" to -1) }
        refusedWith(ErrorCode.BAD_REQUEST) { call("watchlistMove", "id" to "film:603") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("watchlistAdd", "id" to "tt0133093") }
        tv.titles.failure = TitleFailure.UNAVAILABLE
        refusedWith(ErrorCode.UNAVAILABLE) { call("watchlistAdd", "id" to "film:438631") }
        assertEquals(listOf("The Matrix"), call("watchlist").titles())
    }

    @Test
    fun `the watchlist follows the profile in use`() = runTest {
        call("watchlistAdd", "id" to "film:603")
        val second = (tv.profiles.create(ProfileDraft("Sana")) as ProfileEdit.Saved).profile

        tv.profiles.switchTo(second.id)

        assertTrue(call("watchlist").titles().isEmpty())
        call("watchlistAdd", "id" to "film:438631")
        tv.profiles.switchTo("main")
        assertEquals(listOf("The Matrix"), call("watchlist").titles())
    }

    @Test
    fun `what a guest adds is gone when they leave`() = runTest {
        tv.profiles.switchTo(GUEST_PROFILE_ID)
        call("watchlistAdd", "id" to "film:603")
        call("setHomeRows", "rows" to buildJsonArray { add(buildJsonObject { put("kind", "GAMES") }) })
        tv.library.observe(playing("Dune", positionMs = 10 * MINUTE))
        assertEquals(listOf("The Matrix"), call("watchlist").titles())
        assertEquals(1, call("continueWatching").getValue("items").jsonArray.size)

        tv.profiles.switchTo("main")
        tv.profiles.switchTo(GUEST_PROFILE_ID)

        assertTrue(call("watchlist").titles().isEmpty())
        assertTrue(call("continueWatching").getValue("items").jsonArray.isEmpty())
        assertEquals("CONTINUE_WATCHING", call("homeRows").getValue("rows").jsonArray.first().jsonObject.text("kind"))
        assertNull(tv.watchlistStore.read())
        assertNull(tv.historyStore.read())
        assertNull(tv.layoutStore.read())
    }

    @Test
    fun `continue watching and stats come from what the box saw playing`() = runTest {
        tv.library.observe(playing("Dune", positionMs = 10 * MINUTE))
        tv.clock.advance(30 * MINUTE)
        tv.library.observe(playing("Dune", positionMs = 40 * MINUTE))
        tv.library.observe(null)

        val item = call("continueWatching").getValue("items").jsonArray.single().jsonObject
        assertEquals("Dune", item.text("title"))
        assertEquals("com.netflix.mediaclient", item.text("app"))
        assertEquals((40 * MINUTE).toString(), item.text("positionMs"))

        val week = call("stats").getValue("weeks").jsonArray.single().jsonObject
        val profile = week.getValue("profiles").jsonArray.single().jsonObject
        assertEquals("2026-12-14", week.text("weekStart"))
        assertEquals("main", profile.text("profileId"))
        assertEquals(0.5, profile.getValue("totalHours").jsonPrimitive.double, 0.0)
        assertEquals("com.netflix.mediaclient", profile.getValue("apps").jsonArray.single().jsonObject.text("app"))
        refusedWith(ErrorCode.BAD_REQUEST) { call("stats", "weeks" to 0) }
    }

    @Test
    fun `home rows are read with their titles and set from the remote`() = runTest {
        val rows = call("homeRows").getValue("rows").jsonArray.map { it.jsonObject }
        assertEquals(9, rows.size)
        assertEquals(
            buildJsonObject {
                put("kind", "CONTINUE_WATCHING")
                put("title", "Continue watching")
                put("hidden", false)
                put("pinned", false)
            },
            rows.first(),
        )

        val changed = call(
            "setHomeRows",
            "rows" to buildJsonArray {
                add(buildJsonObject { put("kind", "GAMES"); put("pinned", true) })
                add(buildJsonObject { put("kind", "SMART_HOME"); put("hidden", true) })
            },
        ).getValue("rows").jsonArray.map { it.jsonObject }

        assertEquals(9, changed.size)
        assertEquals(listOf("GAMES", "SMART_HOME", "CONTINUE_WATCHING"), changed.take(3).map { it.text("kind") })
        assertTrue(changed[0].getValue("pinned").jsonPrimitive.boolean)
        assertTrue(changed[1].getValue("hidden").jsonPrimitive.boolean)
        assertEquals(HomeRowKind.GAMES, tv.library.layouts.layout("main").visible().first())
        assertFalse(HomeRowKind.SMART_HOME in tv.library.layouts.layout("main").visible())
    }

    @Test
    fun `a bad set of home rows changes nothing`() = runTest {
        val row = { kind: Any?, hidden: Any? -> buildJsonArray { add(args("kind" to kind, "hidden" to hidden)) } }

        refusedWith(ErrorCode.BAD_REQUEST) { call("setHomeRows") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("setHomeRows", "rows" to "GAMES") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("setHomeRows", "rows" to row("KARAOKE", false)) }
        refusedWith(ErrorCode.BAD_REQUEST) { call("setHomeRows", "rows" to row("GAMES", "yes")) }
        refusedWith(ErrorCode.BAD_REQUEST) { call("setHomeRows", "rows" to buildJsonArray { add(JsonPrimitive("GAMES")) }) }
        refusedWith(ErrorCode.BAD_REQUEST) {
            call("setHomeRows", "rows" to buildJsonArray { repeat(2) { add(args("kind" to "GAMES")) } })
        }
        assertEquals(HomeLayout.DEFAULT, tv.library.layouts.layout("main"))
    }

    @Test
    fun `a backup can be exported and imported over the link`() = runTest {
        call("watchlistAdd", "id" to "film:603")
        val backup = call("exportBackup").getValue("backup")
        call("watchlistRemove", "id" to "film:603")

        val result = call("importBackup", "backup" to backup)

        assertEquals(1, result.getValue("profiles").jsonPrimitive.content.toInt())
        assertEquals(listOf("The Matrix"), call("watchlist").titles())
        refusedWith(ErrorCode.BAD_REQUEST) { call("importBackup") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("importBackup", "backup" to buildJsonObject { put("format", "cathode-backup") }) }
        assertEquals(listOf("The Matrix"), call("watchlist").titles())
    }

    @Test
    fun `from a kids profile a backup takes the pin`() = runTest {
        val kid = tv.addKid(pin = "4821")
        val backup = call("exportBackup").getValue("backup")
        tv.profiles.switchTo(kid.id)

        refusedWith(ErrorCode.FORBIDDEN) { call("exportBackup") }
        refusedWith(ErrorCode.FORBIDDEN) { call("importBackup", "backup" to backup) }
        refusedWith(ErrorCode.FORBIDDEN) { call("importBackup", "backup" to backup, "pin" to "0000") }
        assertEquals(kid, tv.profiles.current)
        assertTrue("backup" in call("exportBackup", "pin" to "4821"))
    }

    @Test
    fun `once a pin is set a restore takes it from any profile, since it replaces the profiles`() = runTest {
        val backup = call("exportBackup").getValue("backup")
        val kid = tv.addKid(pin = "4821")

        refusedWith(ErrorCode.FORBIDDEN) { call("importBackup", "backup" to backup) }
        refusedWith(ErrorCode.FORBIDDEN) { call("importBackup", "backup" to backup, "pin" to "0000") }
        assertEquals(kid, tv.profiles.find(kid.id))

        call("importBackup", "backup" to backup, "pin" to "4821")
        assertNull(tv.profiles.find(kid.id))
        assertTrue("backup" in call("exportBackup"))
    }

    @Test
    fun `remotes are told when the watchlist or the home rows change`() = runTest(UnconfinedTestDispatcher()) {
        val seen = mutableListOf<String>()
        val collecting = launch { feature.events.collect { seen += it.data.jsonObject.text("changed") } }

        call("watchlistAdd", "id" to "film:603")
        call("setHomeRows", "rows" to buildJsonArray { add(args("kind" to "GAMES")) })
        call("watchlist")

        assertEquals(listOf("watchlist", "homeRows"), seen)
        collecting.cancel()
    }
}
