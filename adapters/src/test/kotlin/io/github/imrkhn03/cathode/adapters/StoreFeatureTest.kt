package io.github.imrkhn03.cathode.adapters

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.pairing.allows
import io.github.imrkhn03.cathode.protocol.AppCategory
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreFeatureTest {
    private val apkRoute = InstallRoute.DirectApk("https://example.com/releases/tube.apk", "https://example.com/releases", verified = true)

    private var catalogue = Catalogue(
        adapters = listOf(
            AppAdapter(
                packageName = "com.example.films",
                name = "Films",
                category = AppCategory.STREAMING,
                brandColor = "#E50914",
                media = MediaNotes("com.example.films"),
                store = listing(InstallRoute.PlayStore("com.example.films"), "Films and series."),
            ),
            AppAdapter(
                packageName = "com.example.tube",
                name = "OpenTube",
                alternativePackages = listOf("com.example.tube.beta"),
                category = AppCategory.STREAMING,
                store = listing(apkRoute, "An open-source video client.", versionCode = 12, versionName = "1.2", changes = "Faster seeking."),
            ),
            AppAdapter(packageName = "com.example.internal", name = "Internal"),
        ),
        collections = listOf(StoreCollection("best", "Best on this TV", listOf("com.example.films", "com.example.tube"))),
    )

    private var onPhone = listOf(
        installed("com.example.tube", "OpenTube", versionCode = 10),
        installed("com.example.notes", "Notes"),
    )
    private val installs = mutableListOf<Pair<String, InstallRoute>>()
    private var installerWorks = true
    private val disk = MemoryStore()
    private val layouts = UserLayoutStore(disk)

    private val feature = StoreFeature(
        catalogue = { catalogue },
        installedApps = { onPhone },
        installer = { packageName, route ->
            installs += packageName to route
            installerWorks
        },
        layouts = layouts,
    )

    private val owner = Caller("remote-1", "Pixel", DeviceRole.OWNER)

    private suspend fun call(action: String, args: JsonObject = JsonObject(emptyMap())): JsonObject =
        feature.call(owner, action, args).jsonObject

    private suspend fun refusal(action: String, args: JsonObject = JsonObject(emptyMap())): ErrorCode =
        failsWithSuspending { feature.call(owner, action, args) }.code

    private suspend fun failsWithSuspending(block: suspend () -> Unit): FeatureException {
        try {
            block()
        } catch (e: FeatureException) {
            return e
        }
        throw AssertionError("Expected the Store to refuse")
    }

    private fun args(key: String, value: String): JsonObject = buildJsonObject { put(key, value) }

    private fun JsonElement.names(): List<String> = jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content }

    @Test
    fun `the feature is called store`() {
        assertEquals("store", feature.name)
    }

    @Test
    fun `browsing needs only read access, so a guest remote can look`() {
        for (action in listOf("collections", "app", "search", "updates", "layout.get")) {
            assertEquals(action, Permission.READ, feature.permission(action))
            assertTrue(action, DeviceRole.GUEST.allows(checkNotNull(feature.permission(action))))
        }
    }

    @Test
    fun `changing the layout and installing need manage access, which a guest lacks`() {
        for (action in listOf("layout.set", "install")) {
            assertEquals(action, Permission.MANAGE, feature.permission(action))
            assertFalse(action, DeviceRole.GUEST.allows(checkNotNull(feature.permission(action))))
        }
    }

    @Test
    fun `an action the store does not have has no permission and is refused`() = runTest {
        assertNull(feature.permission("uninstall"))
        assertEquals(ErrorCode.NOT_FOUND, refusal("uninstall"))
    }

    @Test
    fun `collections lists each collection with its app tiles`() = runTest {
        val collection = call("collections").getValue("collections").jsonArray.single().jsonObject
        assertEquals("best", collection.getValue("id").jsonPrimitive.content)
        assertEquals("Best on this TV", collection.getValue("title").jsonPrimitive.content)
        assertEquals(listOf("Films", "OpenTube"), collection.getValue("apps").names())
        val films = collection.getValue("apps").jsonArray.first().jsonObject
        assertEquals(
            buildJsonObject {
                put("packageName", "com.example.films")
                put("name", "Films")
                put("category", "STREAMING")
                put("badge", "DPAD_READY")
                put("brandColor", "#E50914")
                put("level", 2)
                put("installed", false)
            },
            films,
        )
        assertTrue(collection.getValue("apps").jsonArray.last().jsonObject.getValue("installed").jsonPrimitive.boolean)
    }

    @Test
    fun `an app page gives the description, badge, install route and installed state`() = runTest {
        val page = call("app", args("packageName", "com.example.tube"))
        assertEquals("An open-source video client.", page.getValue("description").jsonPrimitive.content)
        assertEquals("DPAD_READY", page.getValue("summary").jsonObject.getValue("badge").jsonPrimitive.content)
        assertEquals(
            buildJsonObject {
                put("type", "apk")
                put("apkUrl", "https://example.com/releases/tube.apk")
                put("releasePage", "https://example.com/releases")
                put("verified", true)
            },
            page.getValue("install"),
        )
        assertEquals(10L, page.getValue("installedVersionCode").jsonPrimitive.long)
        assertEquals(12L, page.getValue("update").jsonObject.getValue("availableVersionCode").jsonPrimitive.long)
    }

    @Test
    fun `a play store app's page names the package to open in the play store`() = runTest {
        val page = call("app", args("packageName", "com.example.films"))
        assertEquals(
            buildJsonObject {
                put("type", "play")
                put("packageName", "com.example.films")
            },
            page.getValue("install"),
        )
        assertEquals(JsonNull, page.getValue("installedVersionCode"))
        assertEquals(JsonNull, page.getValue("update"))
    }

    @Test
    fun `asking for a page the store does not have says not found`() = runTest {
        assertEquals(ErrorCode.NOT_FOUND, refusal("app", args("packageName", "com.example.unknown")))
        assertEquals(ErrorCode.NOT_FOUND, refusal("app", args("packageName", "com.example.internal")))
    }

    @Test
    fun `a missing or non-text argument is a bad request`() = runTest {
        assertEquals(ErrorCode.BAD_REQUEST, refusal("app"))
        assertEquals(ErrorCode.BAD_REQUEST, refusal("app", buildJsonObject { put("packageName", 7) }))
        assertEquals(ErrorCode.BAD_REQUEST, refusal("search"))
        assertEquals(ErrorCode.BAD_REQUEST, refusal("install", buildJsonObject { put("packageName", JsonNull) }))
    }

    @Test
    fun `search returns matching apps`() = runTest {
        val found = call("search", args("query", "films"))
        assertEquals(listOf("Films"), found.getValue("results").names())
        assertEquals(JsonNull, found.getValue("playStoreUri"))
    }

    @Test
    fun `search with no match hands back a play store search for the same words`() = runTest {
        val found = call("search", args("query", "cricket live"))
        assertTrue(found.getValue("results").jsonArray.isEmpty())
        assertEquals("market://search?q=cricket%20live", found.getValue("playStoreUri").jsonPrimitive.content)
    }

    @Test
    fun `updates lists non-play apps the catalogue has moved ahead of`() = runTest {
        val update = call("updates").getValue("updates").jsonArray.single().jsonObject
        assertEquals("com.example.tube", update.getValue("packageName").jsonPrimitive.content)
        assertEquals(10L, update.getValue("installedVersionCode").jsonPrimitive.long)
        assertEquals(12L, update.getValue("availableVersionCode").jsonPrimitive.long)
        assertEquals("1.2", update.getValue("versionName").jsonPrimitive.content)
        assertEquals("Faster seeking.", update.getValue("changes").jsonPrimitive.content)
    }

    @Test
    fun `updates is empty once the app is current`() = runTest {
        onPhone = listOf(installed("com.example.tube", "OpenTube", versionCode = 12))
        assertTrue(call("updates").getValue("updates").jsonArray.isEmpty())
    }

    @Test
    fun `the layout comes back with every tab and the installed apps sorted into them`() = runTest {
        val view = call("layout.get")
        val tabs = view.getValue("tabs").jsonArray.map { it.jsonObject }
        assertEquals(
            listOf("home", "streaming", "live", "music", "games", "all", "store"),
            tabs.map { it.getValue("tab").jsonObject.getValue("id").jsonPrimitive.content },
        )
        val byTab = tabs.associate { tab ->
            tab.getValue("tab").jsonObject.getValue("id").jsonPrimitive.content to
                tab.getValue("apps").jsonArray.map { it.jsonObject.getValue("packageName").jsonPrimitive.content }
        }
        assertEquals(listOf("com.example.tube"), byTab["streaming"])
        assertEquals(listOf("com.example.notes", "com.example.tube"), byTab["all"])
        assertEquals(UserLayout(), UserLayouts.parse(view.getValue("layout")))
    }

    @Test
    fun `setting the layout saves it and returns the new arrangement`() = runTest {
        val layout = UserLayout().addTab("Kids").pin("com.example.notes").hide("com.example.tube")
        val view = call("layout.set", buildJsonObject { put("layout", Json.parseToJsonElement(UserLayouts.encode(layout))) })

        assertEquals(layout, layouts.layout.value)
        assertEquals(layout, UserLayoutStore(disk).layout.value)
        assertEquals(layout, UserLayouts.parse(view.getValue("layout")))
        val tabs = view.getValue("tabs").jsonArray.map { it.jsonObject }
        assertEquals("Kids", tabs[5].getValue("tab").jsonObject.getValue("title").jsonPrimitive.content)
        assertEquals(
            listOf("com.example.notes"),
            tabs.first().getValue("apps").jsonArray.map { it.jsonObject.getValue("packageName").jsonPrimitive.content },
        )
        assertEquals(layout, UserLayouts.parse(call("layout.get").getValue("layout")))
    }

    @Test
    fun `a layout that makes no sense is a bad request and the saved one stays`() = runTest {
        val good = UserLayout().pin("com.example.notes")
        layouts.set(good)
        val bad = listOf(
            JsonObject(emptyMap()),
            buildJsonObject { put("layout", "kids first") },
            buildJsonObject { put("layout", buildJsonObject { put("moved", buildJsonObject { put("com.example.tube", "store") }) }) },
            buildJsonObject { put("layout", buildJsonObject { put("pinned", buildJsonArray { add(JsonPrimitive(1)); add(JsonPrimitive(1)) }) }) },
        )
        for (args in bad) assertEquals(args.toString(), ErrorCode.BAD_REQUEST, refusal("layout.set", args))
        assertEquals(good, layouts.layout.value)
    }

    @Test
    fun `install hands the app's route to the installer`() = runTest {
        val started = call("install", args("packageName", "com.example.films"))
        assertEquals(listOf("com.example.films" to InstallRoute.PlayStore("com.example.films")), installs.toList())
        assertEquals("com.example.films", started.getValue("packageName").jsonPrimitive.content)
        assertEquals("play", started.getValue("install").jsonObject.getValue("type").jsonPrimitive.content)
    }

    @Test
    fun `an open-source app is installed from its release page`() = runTest {
        call("install", args("packageName", "com.example.tube"))
        assertEquals(listOf("com.example.tube" to apkRoute), installs.toList())
    }

    @Test
    fun `asking for another build installs the build the store lists`() = runTest {
        call("install", args("packageName", "com.example.tube.beta"))
        assertEquals("com.example.tube", installs.single().first)
    }

    @Test
    fun `installing something the store does not list says not found and installs nothing`() = runTest {
        assertEquals(ErrorCode.NOT_FOUND, refusal("install", args("packageName", "com.example.unknown")))
        assertEquals(ErrorCode.NOT_FOUND, refusal("install", args("packageName", "com.example.internal")))
        assertTrue(installs.isEmpty())
    }

    @Test
    fun `an installer that cannot start says unavailable`() = runTest {
        installerWorks = false
        assertEquals(ErrorCode.UNAVAILABLE, refusal("install", args("packageName", "com.example.films")))
    }

    @Test
    fun `a catalogue updated while running is what the next call sees`() = runTest {
        catalogue = catalogue.copy(collections = emptyList())
        assertTrue(call("collections").getValue("collections").jsonArray.isEmpty())
    }
}
