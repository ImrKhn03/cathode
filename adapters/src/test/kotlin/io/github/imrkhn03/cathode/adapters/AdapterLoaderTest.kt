package io.github.imrkhn03.cathode.adapters

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdapterLoaderTest {
    private val builtIn = AdapterLoader.builtIn()

    private fun override(text: String, name: String = "repo"): OverrideSource = OverrideSource(name, text)

    @Test
    fun `with no override the catalogue is the built-in one`() {
        val loaded = AdapterLoader.load()
        assertEquals(builtIn, loaded.catalogue)
        assertTrue(loaded.errors.isEmpty())
    }

    @Test
    fun `an override entry replaces the built-in for that package and leaves the rest alone`() {
        val text = """{"version": 1, "adapters": [{"packageName": "com.whatsapp", "name": "WhatsApp", "voiceAliases": ["family chat"],
            "store": {"description": "Calls.", "badge": "WORKS_WITH_CURSOR", "install": {"type": "play", "packageName": "com.whatsapp"}}}]}"""
        val loaded = AdapterLoader.load(listOf(override(text)))
        assertTrue(loaded.errors.isEmpty())
        assertEquals(listOf("family chat"), loaded.catalogue.find("com.whatsapp")?.voiceAliases)
        assertEquals("Calls.", loaded.catalogue.find("com.whatsapp")?.store?.description)
        assertEquals(builtIn.find("com.netflix.mediaclient"), loaded.catalogue.find("com.netflix.mediaclient"))
        assertEquals(builtIn.adapters.size, loaded.catalogue.adapters.size)
        assertEquals(builtIn.adapters.map { it.packageName }, loaded.catalogue.adapters.map { it.packageName })
    }

    @Test
    fun `an override can add an app the built-ins do not know`() {
        val text = """{"version": 1, "adapters": [{"packageName": "com.example.sports", "name": "Sports Live", "category": "STREAMING"}]}"""
        val loaded = AdapterLoader.load(listOf(override(text)))
        assertEquals("Sports Live", loaded.catalogue.find("com.example.sports")?.name)
        assertEquals(builtIn.adapters.size + 1, loaded.catalogue.adapters.size)
    }

    @Test
    fun `an override collection replaces the built-in one with the same id`() {
        val text = """{"version": 1, "collections": [{"id": "music", "title": "Music and podcasts", "apps": ["com.spotify.music"]}]}"""
        val loaded = AdapterLoader.load(listOf(override(text)))
        assertEquals("Music and podcasts", loaded.catalogue.collections.single { it.id == "music" }.title)
        assertEquals(builtIn.collections.size, loaded.catalogue.collections.size)
    }

    @Test
    fun `a malformed override leaves the built-ins working and says what was wrong`() {
        for (text in listOf("", "{not json", "[]", """{"version": 1, "adapters": [{"packageName": "nope", "name": "Broken"}]}""")) {
            val loaded = AdapterLoader.load(listOf(override(text)))
            assertEquals(text, builtIn, loaded.catalogue)
            assertEquals(text, "repo", loaded.errors.single().source)
            assertTrue(text, loaded.errors.single().message.isNotBlank())
        }
    }

    @Test
    fun `one bad entry rejects the whole override so it is never half applied`() {
        val text = """{"version": 1, "adapters": [
            {"packageName": "com.whatsapp", "name": "Changed"},
            {"packageName": "com.example.app", "name": ""}
        ]}"""
        val loaded = AdapterLoader.load(listOf(override(text)))
        assertEquals("WhatsApp", loaded.catalogue.find("com.whatsapp")?.name)
        assertEquals(1, loaded.errors.size)
    }

    @Test
    fun `an override written for a newer cathode is reported and ignored`() {
        val loaded = AdapterLoader.load(listOf(override("""{"version": 99, "adapters": []}""")))
        assertEquals(builtIn, loaded.catalogue)
        assertTrue(loaded.errors.single().message.contains("newer Cathode"))
    }

    @Test
    fun `an override that would leave a store collection pointing at nothing is refused`() {
        val text = """{"version": 1, "adapters": [{"packageName": "com.spotify.music", "name": "Spotify"}]}"""
        val loaded = AdapterLoader.load(listOf(override(text)))
        assertEquals(builtIn, loaded.catalogue)
        assertTrue(loaded.errors.single().message, loaded.errors.single().message.contains("com.spotify.music"))
    }

    @Test
    fun `an override cannot claim a package another adapter already holds`() {
        val text = """{"version": 1, "adapters": [{"packageName": "com.netflix.ninja", "name": "Netflix for TV"}]}"""
        val loaded = AdapterLoader.load(listOf(override(text)))
        assertEquals("Netflix", loaded.catalogue.find("com.netflix.ninja")?.name)
        assertTrue(loaded.errors.single().message.contains("com.netflix.ninja"))
    }

    @Test
    fun `a later override wins over an earlier one for the same package`() {
        val repo = """{"version": 1, "adapters": [{"packageName": "com.example.app", "name": "From the repo"}]}"""
        val user = """{"version": 1, "adapters": [{"packageName": "com.example.app", "name": "Taught by me"}]}"""
        val loaded = AdapterLoader.load(listOf(override(repo, "repo"), override(user, "user")))
        assertEquals("Taught by me", loaded.catalogue.find("com.example.app")?.name)
    }

    @Test
    fun `a bad layer is reported by name and the good layers still apply`() {
        val good = """{"version": 1, "adapters": [{"packageName": "com.example.app", "name": "Example"}]}"""
        val loaded = AdapterLoader.load(listOf(override("garbage", "repo"), override(good, "user")))
        assertEquals("Example", loaded.catalogue.find("com.example.app")?.name)
        assertEquals(listOf("repo"), loaded.errors.map { it.source })
    }

    @Test
    fun `a package nobody describes has no adapter`() {
        assertNull(builtIn.find("com.example.unknown"))
    }
}
