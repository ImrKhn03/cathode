package io.github.imrkhn03.cathode.library

import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.pairing.allows
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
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

@OptIn(ExperimentalCoroutinesApi::class)
class ProfilesFeatureTest {
    private val tv = TestLibrary()
    private val feature = tv.profilesFeature

    private suspend fun call(caller: Caller, action: String, vararg args: Pair<String, Any?>): JsonObject =
        feature.call(
            caller,
            action,
            buildJsonObject {
                args.forEach { (name, value) ->
                    when (value) {
                        is JsonElement -> put(name, value)
                        is Number -> put(name, value)
                        else -> put(name, value?.toString())
                    }
                }
            },
        ).jsonObject

    private suspend fun call(action: String, vararg args: Pair<String, Any?>): JsonObject = call(HOUSEHOLD, action, *args)

    private fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.content

    private fun apps(vararg packages: String) = buildJsonArray { packages.forEach { add(JsonPrimitive(it)) } }

    @Test
    fun `anyone may look, navigating remotes may switch, and only managers may edit`() {
        listOf("list", "current").forEach { assertEquals(Permission.READ, feature.permission(it)) }
        assertEquals(Permission.NAVIGATE, feature.permission("switch"))
        listOf("create", "update", "delete", "setPin").forEach { assertEquals(Permission.MANAGE, feature.permission(it)) }
        assertNull(feature.permission("promote"))
        assertTrue(DeviceRole.GUEST.allows(feature.permission("switch")!!))
        assertFalse(DeviceRole.GUEST.allows(feature.permission("setPin")!!))
    }

    @Test
    fun `the list names every profile, who is watching and whether a pin is set`() = runTest {
        val list = call("list")

        assertEquals(listOf("main", "guest"), list.getValue("profiles").jsonArray.map { it.jsonObject.text("id") })
        assertEquals(listOf("STANDARD", "GUEST"), list.getValue("profiles").jsonArray.map { it.jsonObject.text("kind") })
        assertEquals("main", list.text("current"))
        assertFalse(list.getValue("pinSet").jsonPrimitive.boolean)
        assertEquals("main", call("current").getValue("profile").jsonObject.text("id"))
    }

    @Test
    fun `a profile is created, changed and deleted from the remote`() = runTest {
        val created = call("create", "name" to "Sana").getValue("profile").jsonObject
        val id = created.text("id")
        assertEquals("STANDARD", created.text("kind"))

        val renamed = call("update", "id" to id, "name" to "Sana K").getValue("profile").jsonObject
        assertEquals("Sana K", renamed.text("name"))
        assertEquals("Sana K", tv.profiles.find(id)!!.name)

        call("delete", "id" to id)
        assertNull(tv.profiles.find(id))
    }

    @Test
    fun `a kids profile is made with its allow list and limit once a pin exists`() = runTest {
        refusedWith(ErrorCode.BAD_REQUEST) { call("create", "name" to "Zoya", "kind" to "KIDS") }
        call("setPin", "pin" to "4821")

        val kid = call(
            "create",
            "name" to "Zoya",
            "kind" to "KIDS",
            "allowedApps" to apps("com.pbs.kids", "com.netflix.mediaclient"),
            "dailyLimitMinutes" to 90,
        ).getValue("profile").jsonObject

        val saved = tv.profiles.find(kid.text("id"))!!
        assertEquals(ProfileKind.KIDS, saved.kind)
        assertEquals(setOf("com.pbs.kids", "com.netflix.mediaclient"), saved.allowedApps)
        assertEquals(90, saved.dailyLimitMinutes)
    }

    @Test
    fun `an update changes only what it names, and null clears the limit`() = runTest {
        val kid = tv.addKid()

        call("update", "id" to kid.id, "allowedApps" to apps("com.pbs.kids"))
        assertEquals(kid.copy(allowedApps = setOf("com.pbs.kids")), tv.profiles.find(kid.id))

        call("update", "id" to kid.id, "dailyLimitMinutes" to JsonNull)
        assertNull(tv.profiles.find(kid.id)!!.dailyLimitMinutes)
        assertEquals("Zoya", tv.profiles.find(kid.id)!!.name)
    }

    @Test
    fun `bad profile arguments are refused`() = runTest {
        tv.profiles.setPin("4821")

        refusedWith(ErrorCode.BAD_REQUEST) { call("create") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("create", "name" to "x".repeat(41)) }
        refusedWith(ErrorCode.BAD_REQUEST) { call("create", "name" to "Zoya", "kind" to "ADMIN") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("create", "name" to "Visitor", "kind" to "GUEST") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("create", "name" to "Zoya", "kind" to "KIDS", "dailyLimitMinutes" to 0) }
        refusedWith(ErrorCode.BAD_REQUEST) { call("create", "name" to "Zoya", "kind" to "KIDS", "dailyLimitMinutes" to "lots") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("create", "name" to "Zoya", "kind" to "KIDS", "allowedApps" to "com.pbs.kids") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("create", "name" to "Zoya", "kind" to "KIDS", "allowedApps" to buildJsonArray { add(JsonPrimitive(7)) }) }
        refusedWith(ErrorCode.NOT_FOUND) { call("update", "id" to "nobody", "name" to "Sana") }
        refusedWith(ErrorCode.NOT_FOUND) { call("delete", "id" to "nobody") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("delete", "id" to "main") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("delete", "id" to "guest") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("update", "id" to "guest", "name" to "Visitor") }
        refusedWith(ErrorCode.NOT_FOUND) { call("promote") }
        assertEquals(listOf("main", "guest"), tv.profiles.profiles.map { it.id })
    }

    @Test
    fun `switching is free between ordinary profiles`() = runTest {
        val switched = call("switch", "id" to "guest")

        assertTrue(switched.getValue("switched").jsonPrimitive.boolean)
        assertEquals("guest", switched.getValue("profile").jsonObject.text("id"))
        assertEquals("guest", call("current").getValue("profile").jsonObject.text("id"))
        refusedWith(ErrorCode.NOT_FOUND) { call("switch", "id" to "nobody") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("switch") }
    }

    @Test
    fun `leaving a kids profile from the remote takes the pin and says how many tries are left`() = runTest {
        val kid = tv.addKid(pin = "4821")
        call("switch", "id" to kid.id)

        assertEquals(buildJsonObject { put("switched", false); put("reason", "pinRequired") }, call("switch", "id" to "main"))
        assertEquals(
            buildJsonObject { put("switched", false); put("reason", "wrongPin"); put("attemptsLeft", 4) },
            call("switch", "id" to "main", "pin" to "0000"),
        )
        assertEquals(kid.id, call("current").getValue("profile").jsonObject.text("id"))

        assertTrue(call("switch", "id" to "main", "pin" to "4821").getValue("switched").jsonPrimitive.boolean)
        assertEquals("main", tv.profiles.current.id)
    }

    @Test
    fun `five wrong pins lock switching for a minute and the reply says until when`() = runTest {
        val kid = tv.addKid(pin = "4821")
        call("switch", "id" to kid.id)
        repeat(4) { call("switch", "id" to "main", "pin" to "0000") }

        val locked = call("switch", "id" to "main", "pin" to "0000")
        val stillLocked = call("switch", "id" to "main", "pin" to "4821")

        assertEquals("locked", locked.text("reason"))
        assertEquals(tv.clock.now + MINUTE, locked.getValue("lockedUntilMs").jsonPrimitive.long)
        assertEquals(locked, stillLocked)
        tv.clock.advance(MINUTE)
        assertTrue(call("switch", "id" to "main", "pin" to "4821").getValue("switched").jsonPrimitive.boolean)
    }

    @Test
    fun `a child with a household remote cannot edit their way out of a kids profile`() = runTest {
        val kid = tv.addKid(pin = "4821")
        call("switch", "id" to kid.id)

        refusedWith(ErrorCode.FORBIDDEN) { call("update", "id" to kid.id, "kind" to "STANDARD") }
        refusedWith(ErrorCode.FORBIDDEN) { call("update", "id" to kid.id, "allowedApps" to apps("com.android.chrome")) }
        refusedWith(ErrorCode.FORBIDDEN) { call("create", "name" to "Free") }
        refusedWith(ErrorCode.FORBIDDEN) { call("delete", "id" to "main") }
        refusedWith(ErrorCode.FORBIDDEN) { call("setPin", "pin" to "1111") }
        refusedWith(ErrorCode.FORBIDDEN) { call("setPin", "pin" to "1111", "currentPin" to "0000") }

        assertEquals(kid, tv.profiles.current)
        assertEquals(kid, tv.profiles.find(kid.id))
        assertEquals(PinCheck.Passed, tv.profiles.checkPin("4821"))
    }

    @Test
    fun `a parent with the pin can manage profiles while the kids profile is in use`() = runTest {
        val kid = tv.addKid(pin = "4821")
        call("switch", "id" to kid.id)

        call("update", "id" to kid.id, "dailyLimitMinutes" to 120, "pin" to "4821")

        assertEquals(120, tv.profiles.find(kid.id)!!.dailyLimitMinutes)
    }

    @Test
    fun `the first pin needs nothing, changing it needs the current one`() = runTest {
        assertTrue(call("setPin", "pin" to "4821").getValue("pinSet").jsonPrimitive.boolean)
        assertTrue(call("list").getValue("pinSet").jsonPrimitive.boolean)

        refusedWith(ErrorCode.FORBIDDEN) { call("setPin", "pin" to "1111") }
        refusedWith(ErrorCode.FORBIDDEN) { call("setPin", "pin" to "1111", "currentPin" to "9999") }
        call("setPin", "pin" to "1111", "currentPin" to "4821")

        assertEquals(PinCheck.Passed, tv.profiles.checkPin("1111"))
        refusedWith(ErrorCode.BAD_REQUEST) { call("setPin") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("setPin", "pin" to "12", "currentPin" to "1111") }
        refusedWith(ErrorCode.BAD_REQUEST) { call("setPin", "pin" to "abcd", "currentPin" to "1111") }
    }

    @Test
    fun `the owner can replace a forgotten pin`() = runTest {
        call("setPin", "pin" to "4821")

        call(OWNER, "setPin", "pin" to "7777")

        assertEquals(PinCheck.Passed, tv.profiles.checkPin("7777"))
    }

    @Test
    fun `a deleted profile takes its watchlist with it`() = runTest {
        val id = call("create", "name" to "Sana").getValue("profile").jsonObject.text("id")
        tv.library.watchlists.add(id, MATRIX, nowMs = 1)

        call("delete", "id" to id)

        assertTrue(tv.library.watchlists.list(id).isEmpty())
        assertFalse(tv.watchlistStore.text()!!.contains("Matrix"))
    }

    @Test
    fun `remotes are told when the profile in use changes`() = runTest(UnconfinedTestDispatcher()) {
        val seen = mutableListOf<String>()
        val collecting = launch { feature.events.collect { seen += it.data.jsonObject.text("current") } }

        call("switch", "id" to "guest")
        call("list")
        call("switch", "id" to "main")

        assertEquals(listOf("guest", "main"), seen)
        collecting.cancel()
    }
}
