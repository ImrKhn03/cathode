package io.github.imrkhn03.cathode.library

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    private fun filled(): TestLibrary = TestLibrary().apply {
        val kid = addKid(pin = "4821")
        library.watchlists.add("main", MATRIX, nowMs = 1)
        library.watchlists.add("main", DUNE, nowMs = 2)
        library.watchlists.add(kid.id, STRANGER_THINGS, nowMs = 3)
        library.layouts.set("main", HomeLayout.DEFAULT.moving(HomeRowKind.GAMES, 0).hiding(HomeRowKind.SMART_HOME, true))
        adapters.write(byteArrayOf(0, 1, 2, -1, -128))
    }

    private fun emptyTv(): TestLibrary = TestLibrary().apply { profiles.setPin("1357") }

    private fun TestLibrary.fingerprint() =
        listOf(profileStore.text(), watchlistStore.text(), layoutStore.text(), historyStore.text(), adapters.read()?.toList())

    private fun TestLibrary.writes() =
        listOf(profileStore, watchlistStore, layoutStore, historyStore, adapters).sumOf { it.writes }

    private fun JsonObject.with(name: String, value: Any?): JsonObject = JsonObject(
        when (value) {
            null -> this - name
            is JsonObject -> this + (name to value)
            is Number -> this + (name to JsonPrimitive(value))
            else -> this + (name to JsonPrimitive(value.toString()))
        },
    )

    private fun assertRefusedUntouched(document: String) {
        val target = filled()
        val before = target.fingerprint()
        val writes = target.writes()

        val result = target.library.backup.importText(document)

        assertTrue("$result", result is ImportResult.Refused)
        assertEquals(before, target.fingerprint())
        assertEquals(writes, target.writes())
        assertEquals(listOf("Dune", "The Matrix"), target.library.watchlists.list("main").map { it.title.title })
    }

    @Test
    fun `a backup is one versioned json document`() {
        val document = filled().library.backup.export()

        assertEquals(JsonPrimitive("cathode-backup"), document["format"])
        assertEquals(JsonPrimitive(1), document["version"])
        assertEquals(JsonPrimitive(MONDAY), document["createdAtMs"])
        assertEquals(setOf("format", "version", "createdAtMs", "profiles", "watchlists", "layouts", "settings"), document.keys)
    }

    @Test
    fun `a backup restores profiles, watchlists, layouts and settings on another tv`() {
        val source = filled()
        val target = emptyTv()

        val result = target.library.backup.importText(source.library.backup.exportText())

        assertEquals(ImportResult.Imported(profiles = 2, settings = setOf("adapters"), ignoredSettings = emptySet()), result)
        assertEquals(source.profiles.profiles, target.profiles.profiles)
        assertEquals(source.profiles.current, target.profiles.current)
        assertEquals(source.library.watchlists.all.value, target.library.watchlists.all.value)
        assertEquals(source.library.layouts.layout("main"), target.library.layouts.layout("main"))
        assertEquals(HomeRowKind.GAMES, target.library.layouts.layout("main").rows.first().kind)
        assertArrayEquals(byteArrayOf(0, 1, 2, -1, -128), target.adapters.read())
    }

    @Test
    fun `the pin is never in the backup, not even as a hash`() {
        val source = filled()
        val stored = StoreJson.parseToJsonElement(source.profileStore.text()!!).jsonObject.getValue("pin").jsonObject
        val export = source.library.backup.exportText()

        assertFalse(export.contains(stored.getValue("hash").toString()))
        assertFalse(export.contains(stored.getValue("salt").toString()))
        assertFalse("pin" in source.library.backup.export().getValue("profiles").jsonObject)
    }

    @Test
    fun `a restore keeps this tv's own pin and its kids profile still needs it`() {
        val source = filled()
        val kid = source.profiles.profiles.first { it.kind == ProfileKind.KIDS }
        val target = emptyTv()
        target.library.backup.importText(source.library.backup.exportText())

        target.profiles.switchTo(kid.id)

        assertEquals(SwitchResult.Refused(PinCheck.Wrong(attemptsLeft = 4)), target.profiles.switchTo("main", "4821"))
        assertTrue(target.profiles.switchTo("main", "1357") is SwitchResult.Switched)
    }

    @Test
    fun `a backup with a kids profile is refused on a tv with no pin to hold it`() {
        val target = TestLibrary()
        val writes = target.writes()

        val result = target.library.backup.import(filled().library.backup.export())

        assertTrue("$result", result is ImportResult.Refused)
        assertEquals(writes, target.writes())
        assertEquals(listOf("main", GUEST_PROFILE_ID), target.profiles.profiles.map { it.id })
    }

    @Test
    fun `a restore does not lift a pin lockout`() {
        val target = emptyTv()
        repeat(5) { target.profiles.checkPin("0000") }

        target.library.backup.import(filled().library.backup.export())

        assertEquals(PinCheck.Locked(target.clock.now + MINUTE), target.profiles.checkPin("1357"))
    }

    @Test
    fun `a restore is still there after a restart`() {
        val source = filled()
        val target = emptyTv()
        target.library.backup.importText(source.library.backup.exportText())

        assertEquals(source.library.watchlists.list("main"), Watchlists(target.watchlistStore).list("main"))
        assertEquals(source.profiles.profiles, ProfileRegistry(target.profileStore, { 0 }, FAST_HASHER).profiles)
        assertEquals(source.library.layouts.layout("main"), HomeLayouts(target.layoutStore).layout("main"))
    }

    @Test
    fun `restoring replaces what was there and drops history of profiles that are gone`() {
        val source = filled()
        val target = emptyTv()
        val old = (target.profiles.create(ProfileDraft("Old")) as ProfileEdit.Saved).profile
        target.library.watchlists.add(old.id, DUNE, nowMs = 1)
        target.library.history.observe(old.id, playing("Heat", positionMs = 10 * MINUTE), MONDAY)
        target.library.history.observe("main", playing("Dune", positionMs = 10 * MINUTE), MONDAY + 1)

        target.library.backup.import(source.library.backup.export())

        assertTrue(target.library.watchlists.list(old.id).isEmpty())
        assertTrue(target.library.history.continueWatching(old.id).isEmpty())
        assertEquals(listOf("Dune"), target.library.history.continueWatching("main").map { it.title })
        assertFalse(target.profiles.profiles.any { it.id == old.id })
    }

    @Test
    fun `a guest's watchlist is not in the backup`() {
        val source = filled()
        source.library.watchlists.add(GUEST_PROFILE_ID, STRANGER_THINGS.copy(title = "Guest pick"), nowMs = 9)

        assertFalse(source.library.backup.exportText().contains("Guest pick"))
    }

    @Test
    fun `settings this tv does not have are skipped and named`() {
        val document = filled().library.backup.export()
        val extra = JsonObject(document.getValue("settings").jsonObject + ("voice" to JsonPrimitive("AAEC")))

        val result = emptyTv().library.backup.import(document.with("settings", extra))

        assertEquals(ImportResult.Imported(profiles = 2, settings = setOf("adapters"), ignoredSettings = setOf("voice")), result)
    }

    @Test
    fun `a file that is not json or not a cathode backup is refused untouched`() {
        val document = filled().library.backup.export()

        assertRefusedUntouched("")
        assertRefusedUntouched("{not json")
        assertRefusedUntouched("[1,2,3]")
        assertRefusedUntouched("""{"version":1}""")
        assertRefusedUntouched(document.with("format", "someone-elses-backup").toString())
    }

    @Test
    fun `a backup from a newer version or with no usable version is refused untouched`() {
        val document = filled().library.backup.export()

        assertRefusedUntouched(document.with("version", 2).toString())
        assertRefusedUntouched(document.with("version", 0).toString())
        assertRefusedUntouched(document.with("version", null).toString())
        assertRefusedUntouched(document.with("version", "1").toString())
        assertRefusedUntouched(document.with("version", 1.5).toString())
    }

    @Test
    fun `a newer version is named as the reason`() {
        val document = filled().library.backup.export().with("version", 2)

        val refused = TestLibrary().library.backup.import(document) as ImportResult.Refused

        assertTrue(refused.reason, refused.reason.contains("newer"))
    }

    @Test
    fun `a backup with missing or damaged parts is refused untouched`() {
        val document = filled().library.backup.export()
        val profiles = document.getValue("profiles").jsonObject

        assertRefusedUntouched(document.with("profiles", null).toString())
        assertRefusedUntouched(document.with("createdAtMs", "yesterday").toString())
        assertRefusedUntouched(document.with("watchlists", "none").toString())
        assertRefusedUntouched(document.with("profiles", profiles.with("currentId", "nobody")).toString())
        assertRefusedUntouched(document.with("profiles", profiles.with("profiles", "[]")).toString())
        assertRefusedUntouched(document.toString().replace("\"film:603\"", "\"film:zero\""))
        assertRefusedUntouched(document.toString().replace("\"GAMES\"", "\"KARAOKE\""))
        assertRefusedUntouched(document.toString().replace("\"main\":[", "\"nobody\":["))
        assertRefusedUntouched(document.with("settings", JsonObject(mapOf("adapters" to JsonPrimitive("not base64!")))).toString())
    }

    @Test
    fun `a backup that repeats a title restores it once`() {
        val document = filled().library.backup.exportText().replace("film:438631", "film:603")

        val target = emptyTv()
        target.library.backup.importText(document)

        assertEquals(1, target.library.watchlists.list("main").size)
    }
}
