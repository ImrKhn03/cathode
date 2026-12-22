package io.github.imrkhn03.cathode.adapters

import io.github.imrkhn03.cathode.protocol.AppCategory
import io.github.imrkhn03.cathode.protocol.RemoteKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdapterFormatTest {
    private val plain = AppAdapter(packageName = "com.example.app", name = "Example")
    private val searchLink = IntentSpec(uri = "https://example.com/search?q={query}")
    private val titleLink = IntentSpec(uri = "https://example.com/title/{id}")

    private fun bundleWith(adapterJson: String): String = """{"version": 1, "adapters": [$adapterJson]}"""

    private fun refusal(adapterJson: String): String =
        failsWith<AdapterFormatException> { AdapterLoader.parse(bundleWith(adapterJson)) }.message.orEmpty()

    @Test
    fun `an adapter with nothing app-specific is level 1`() {
        assertEquals(AdapterLevel.LAUNCH_AND_POINT, plain.level)
        assertEquals(1, plain.level.number)
    }

    @Test
    fun `identity, display and a store listing alone stay at level 1`() {
        val dressed = plain.copy(
            category = AppCategory.STREAMING,
            brandColor = "#112233",
            voiceAliases = listOf("sample"),
            display = DisplayPrefs(scale = PreferredScale.COUCH, inputMode = InputMode.CURSOR, verticalFeed = true),
            store = listing(),
        )
        assertEquals(1, dressed.level.number)
    }

    @Test
    fun `a search link, a title link or media notes each make level 2`() {
        assertEquals(2, plain.copy(links = AppLinks(search = searchLink)).level.number)
        assertEquals(2, plain.copy(links = AppLinks(openTitle = titleLink)).level.number)
        assertEquals(2, plain.copy(media = MediaNotes("com.example.app")).level.number)
    }

    @Test
    fun `selectors, a profile pick or key remaps each make level 3`() {
        val rules = Selectors(rules = listOf(pressRule("skip-intro", "Skip Intro")))
        val profile = Selectors(profile = ProfilePick(screen = listOf(NodeMatch(text = "Who's watching?"))))
        val remap = KeyRemap(RemoteKey.DPAD_DOWN, Gesture.Swipe(SwipeDirection.UP))
        assertEquals(3, plain.copy(selectors = rules).level.number)
        assertEquals(3, plain.copy(selectors = profile).level.number)
        assertEquals(3, plain.copy(keyRemaps = listOf(remap)).level.number)
    }

    @Test
    fun `level 3 content outranks level 2 content`() {
        val both = plain.copy(
            links = AppLinks(search = searchLink),
            media = MediaNotes("com.example.app"),
            keyRemaps = listOf(KeyRemap(RemoteKey.MENU, Gesture.LongPress)),
        )
        assertEquals(AdapterLevel.FEELS_NATIVE, both.level)
    }

    @Test
    fun `a full adapter is read from json`() {
        val bundle = AdapterLoader.parse(
            bundleWith(
                """
                {
                  "packageName": "com.example.app",
                  "name": "Example",
                  "alternativePackages": ["com.example.app.tv"],
                  "category": "MUSIC",
                  "brandColor": "#1DB954",
                  "voiceAliases": ["sample"],
                  "display": {"scale": "COUCH", "orientation": "PORTRAIT", "inputMode": "CURSOR", "verticalFeed": true},
                  "links": {
                    "search": {"uri": "example:search:{query}", "verified": true},
                    "openTitle": {"action": "com.example.OPEN", "uri": "https://example.com/t/{id}", "targetPackage": "com.example.app"}
                  },
                  "media": {"sessionPackage": "com.example.app", "seekStepMs": 15000},
                  "selectors": {
                    "rules": [{"id": "skip-intro", "kind": "SKIP_INTRO", "press": [{"text": "Skip Intro"}]}],
                    "profile": {"screen": [{"text": "Who's watching?"}], "name": "Imran"}
                  },
                  "keyRemaps": [
                    {"key": "DPAD_DOWN", "gesture": {"type": "swipe", "direction": "UP"}},
                    {"key": "MENU", "gesture": {"type": "longPress"}}
                  ]
                }
                """,
            ),
        )
        val adapter = bundle.adapters.single()
        assertEquals(listOf("com.example.app", "com.example.app.tv"), adapter.packages)
        assertEquals(AppCategory.MUSIC, adapter.category)
        assertEquals("#1DB954", adapter.brandColor)
        assertEquals(DisplayPrefs(PreferredScale.COUCH, Orientation.PORTRAIT, InputMode.CURSOR, verticalFeed = true), adapter.display)
        assertEquals(IntentSpec("example:search:{query}", verified = true), adapter.links.search)
        assertEquals(IntentSpec("https://example.com/t/{id}", "com.example.OPEN", "com.example.app", verified = false), adapter.links.openTitle)
        assertEquals(MediaNotes("com.example.app", 15_000), adapter.media)
        assertEquals(AutoPress.SKIP_INTRO, adapter.selectors.rules.single().kind)
        assertEquals("Imran", adapter.selectors.profile?.name)
        assertEquals(
            listOf(KeyRemap(RemoteKey.DPAD_DOWN, Gesture.Swipe(SwipeDirection.UP)), KeyRemap(RemoteKey.MENU, Gesture.LongPress)),
            adapter.keyRemaps,
        )
    }

    @Test
    fun `an adapter with only a package and a name gets tv defaults`() {
        val adapter = AdapterLoader.parse(bundleWith("""{"packageName": "com.example.app", "name": "Example"}""")).adapters.single()
        assertNull(adapter.display.scale)
        assertEquals(Orientation.LANDSCAPE, adapter.display.orientation)
        assertEquals(InputMode.DPAD, adapter.display.inputMode)
        assertEquals(AppCategory.OTHER, adapter.category)
    }

    @Test
    fun `keys this version does not know are ignored`() {
        val bundle = AdapterLoader.parse(
            """{"version": 1, "futureThing": [1, 2], "adapters": [{"packageName": "com.example.app", "name": "Example", "glow": {"radius": 4}}]}""",
        )
        assertEquals("Example", bundle.adapters.single().name)
    }

    @Test
    fun `a bundle survives being written and read back`() {
        val adapter = plain.copy(
            links = AppLinks(search = searchLink),
            selectors = Selectors(rules = listOf(pressRule("skip-intro", "Skip Intro"))),
            keyRemaps = listOf(KeyRemap(RemoteKey.MENU, Gesture.LongPress)),
            store = listing(InstallRoute.DirectApk("https://example.com/app.apk"), versionCode = 7),
        )
        val bundle = AdapterBundle(1, listOf(adapter), listOf(StoreCollection("best", "Best on this TV", listOf("com.example.app"))))
        assertEquals(bundle, AdapterLoader.parse(AdapterLoader.encode(bundle)))
    }

    @Test
    fun `a bundle from a newer format is refused by name`() {
        val error = failsWith<AdapterFormatException> { AdapterLoader.parse("""{"version": 2, "adapters": [{"shape": "unknown"}]}""") }
        assertTrue(error.message, error.message.orEmpty().contains("newer Cathode"))
    }

    @Test
    fun `a bundle with no version or a nonsense version is refused`() {
        failsWith<AdapterFormatException> { AdapterLoader.parse("""{"adapters": []}""") }
        failsWith<AdapterFormatException> { AdapterLoader.parse("""{"version": 0}""") }
        failsWith<AdapterFormatException> { AdapterLoader.parse("""{"version": "one"}""") }
    }

    @Test
    fun `text that is not a json object is refused`() {
        for (text in listOf("", "not json", "[]", "42", """{"version": 1, "adapters": """)) {
            failsWith<AdapterFormatException> { AdapterLoader.parse(text) }
        }
    }

    @Test
    fun `an unknown enum value or a wrong type is refused`() {
        failsWith<AdapterFormatException> { AdapterLoader.parse(bundleWith("""{"packageName": "com.example.app", "name": "Example", "category": "SPORTS"}""")) }
        failsWith<AdapterFormatException> { AdapterLoader.parse(bundleWith("""{"packageName": "com.example.app", "name": 7}""")) }
        failsWith<AdapterFormatException> { AdapterLoader.parse(bundleWith("""{"name": "No package"}""")) }
    }

    @Test
    fun `a package name that is not one is refused`() {
        assertTrue(refusal("""{"packageName": "", "name": "Example"}""").contains("not a package name"))
        assertTrue(refusal("""{"packageName": "Example App", "name": "Example"}""").contains("not a package name"))
        assertTrue(
            refusal("""{"packageName": "com.example.app", "name": "Example", "alternativePackages": ["tv build"]}""").contains("not a package name"),
        )
    }

    @Test
    fun `a blank name is refused`() {
        assertTrue(refusal("""{"packageName": "com.example.app", "name": " "}""").contains("no name"))
    }

    @Test
    fun `two adapters cannot claim the same package`() {
        val text = """
            {"version": 1, "adapters": [
              {"packageName": "com.example.app", "name": "One"},
              {"packageName": "com.example.other", "name": "Two", "alternativePackages": ["com.example.app"]}
            ]}
        """
        val error = failsWith<AdapterFormatException> { AdapterLoader.parse(text) }
        assertTrue(error.message, error.message.orEmpty().contains("com.example.app"))
    }

    @Test
    fun `a brand colour must be six hex digits`() {
        assertTrue(refusal("""{"packageName": "com.example.app", "name": "Example", "brandColor": "red"}""").contains("#RRGGBB"))
    }

    @Test
    fun `a web route must be https`() {
        val message = refusal("""{"packageName": "com.example.app", "name": "Example", "display": {"webRoute": "http://example.com/tv"}}""")
        assertTrue(message, message.contains("https"))
    }

    @Test
    fun `a search link needs the query placeholder and a title link the id placeholder`() {
        val search = refusal("""{"packageName": "com.example.app", "name": "Example", "links": {"search": {"uri": "https://example.com/search"}}}""")
        val title = refusal("""{"packageName": "com.example.app", "name": "Example", "links": {"openTitle": {"uri": "https://example.com/t/{query}"}}}""")
        assertTrue(search, search.contains("{query}"))
        assertTrue(title, title.contains("{id}"))
    }

    @Test
    fun `a link with a placeholder nobody fills is refused`() {
        val message = refusal(
            """{"packageName": "com.example.app", "name": "Example", "links": {"search": {"uri": "https://example.com/{region}/search?q={query}"}}}""",
        )
        assertTrue(message, message.contains("{region}"))
    }

    @Test
    fun `a link template without a scheme is refused`() {
        val message = refusal("""{"packageName": "com.example.app", "name": "Example", "links": {"search": {"uri": "search {query}"}}}""")
        assertTrue(message, message.contains("not a URI"))
    }

    @Test
    fun `media notes need a real package and a positive seek step`() {
        assertTrue(refusal("""{"packageName": "com.example.app", "name": "Example", "media": {"sessionPackage": "x", "seekStepMs": 1000}}""").contains("media session"))
        assertTrue(refusal("""{"packageName": "com.example.app", "name": "Example", "media": {"sessionPackage": "com.example.app", "seekStepMs": 0}}""").contains("seek step"))
    }

    @Test
    fun `a selector that names nothing recognisable is refused`() {
        val message = refusal(
            """{"packageName": "com.example.app", "name": "Example", "selectors": {"rules": [{"id": "a", "kind": "CUSTOM", "press": [{"className": "android.widget.Button"}]}]}}""",
        )
        assertTrue(message, message.contains("no view id, content description or text"))
    }

    @Test
    fun `a rule with nothing to press is refused`() {
        val message = refusal("""{"packageName": "com.example.app", "name": "Example", "selectors": {"rules": [{"id": "a", "kind": "CUSTOM", "press": []}]}}""")
        assertTrue(message, message.contains("nothing to press"))
    }

    @Test
    fun `a rule cannot have a cooldown short enough to loop`() {
        val message = refusal(
            """{"packageName": "com.example.app", "name": "Example", "selectors": {"rules": [{"id": "a", "kind": "CUSTOM", "press": [{"text": "Skip"}], "cooldownMs": 0}]}}""",
        )
        assertTrue(message, message.contains("cooldown"))
    }

    @Test
    fun `rule ids are unique and cannot take the profile id`() {
        val twice = refusal(
            """{"packageName": "com.example.app", "name": "Example", "selectors": {"rules": [
              {"id": "a", "kind": "CUSTOM", "press": [{"text": "One"}]},
              {"id": "a", "kind": "CUSTOM", "press": [{"text": "Two"}]}
            ]}}""",
        )
        val reserved = refusal(
            """{"packageName": "com.example.app", "name": "Example", "selectors": {"rules": [{"id": "profile", "kind": "CUSTOM", "press": [{"text": "One"}]}]}}""",
        )
        assertTrue(twice, twice.contains("used twice"))
        assertTrue(reserved, reserved.contains("reserved"))
    }

    @Test
    fun `a profile pick must say how to recognise the chooser`() {
        val message = refusal("""{"packageName": "com.example.app", "name": "Example", "selectors": {"profile": {"screen": [], "name": "Imran"}}}""")
        assertTrue(message, message.contains("chooser"))
    }

    @Test
    fun `a key cannot be remapped twice`() {
        val message = refusal(
            """{"packageName": "com.example.app", "name": "Example", "keyRemaps": [
              {"key": "MENU", "gesture": {"type": "longPress"}},
              {"key": "MENU", "gesture": {"type": "swipe", "direction": "LEFT"}}
            ]}""",
        )
        assertTrue(message, message.contains("MENU"))
    }

    @Test
    fun `a store listing needs a description and an https apk address`() {
        val blank = refusal(
            """{"packageName": "com.example.app", "name": "Example", "store": {"description": "", "badge": "DPAD_READY", "install": {"type": "play", "packageName": "com.example.app"}}}""",
        )
        val insecure = refusal(
            """{"packageName": "com.example.app", "name": "Example", "store": {"description": "Fine.", "badge": "DPAD_READY", "install": {"type": "apk", "apkUrl": "http://example.com/app.apk"}}}""",
        )
        assertTrue(blank, blank.contains("description"))
        assertTrue(insecure, insecure.contains("https"))
    }

    @Test
    fun `collections need an id and a title and cannot repeat`() {
        failsWith<AdapterFormatException> { AdapterLoader.parse("""{"version": 1, "collections": [{"id": "", "title": "Best", "apps": []}]}""") }
        failsWith<AdapterFormatException> { AdapterLoader.parse("""{"version": 1, "collections": [{"id": "best", "title": "", "apps": []}]}""") }
        failsWith<AdapterFormatException> {
            AdapterLoader.parse("""{"version": 1, "collections": [{"id": "best", "title": "A", "apps": []}, {"id": "best", "title": "B", "apps": []}]}""")
        }
    }
}
