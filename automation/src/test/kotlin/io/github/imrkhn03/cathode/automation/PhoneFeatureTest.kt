package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneFeatureTest {
    private class Rig(scope: TestScope) {
        var playing = false
        val clock = scope.wallClock()
        val sink = RecordingSink(clock)
        val settings = phoneSettings(MemoryStore())
        val toasts = ToastQueue(clock, scope.backgroundScope, playing = { playing })
        val nudges = CalendarNudges(toasts, clock, settings.value)
        val feature = PhoneFeature(settings, PhoneAware(sink, toasts, clock, settings.value, playing = { playing }), nudges)

        suspend fun call(action: String, args: JsonObject = JsonObject(emptyMap())) = feature.call(OWNER, action, args).jsonObject
    }

    @Test
    fun `phones report with TEXT, which guests lack, and only managers choose what is passed on`() = runTest {
        val feature = Rig(this).feature
        assertEquals(
            listOf(Permission.TEXT, Permission.TEXT, Permission.TEXT, Permission.TEXT),
            listOf("call.started", "call.ended", "notification", "calendar").map(feature::permission),
        )
        assertEquals(listOf(Permission.READ, Permission.MANAGE), listOf("settings.get", "settings.set").map(feature::permission))
        assertNull(feature.permission("dial"))
        assertEquals("phone", feature.name)
    }

    @Test
    fun `a call reported once calls are switched on pauses the TV, names the caller and resumes after`() = runTest {
        val rig = Rig(this)
        rig.call("settings.set", buildJsonObject { put("calls", true) })
        rig.playing = true
        rig.call("call.started", buildJsonObject { put("caller", "Ammi") })
        assertEquals("Ammi", rig.toasts.current.value?.title)
        rig.call("call.ended")
        assertEquals(listOf("pause", "resume"), rig.sink.log)
        assertNull(rig.toasts.current.value)
    }

    @Test
    fun `a call is ignored while calls are off, as everything is until asked for`() = runTest {
        val rig = Rig(this)
        rig.playing = true
        rig.call("call.started", buildJsonObject { put("caller", "Ammi") })
        assertNull(rig.toasts.current.value)
        assertEquals(emptyList<String>(), rig.sink.log)
    }

    @Test
    fun `only notifications from chosen apps reach the TV`() = runTest {
        val rig = Rig(this)
        rig.call("settings.set", buildJsonObject { putJsonArray("notificationApps") { add(kotlinx.serialization.json.JsonPrimitive("com.whatsapp")) } })
        val ignored = rig.call("notification", buildJsonObject {
            put("packageName", "com.bank")
            put("key", "1")
            put("title", "Your code is 123456")
        })
        assertEquals("false", ignored["shown"]!!.jsonPrimitive.content)
        val shown = rig.call("notification", buildJsonObject {
            put("packageName", "com.whatsapp")
            put("key", "2")
            put("title", "Sam")
            put("text", "On my way")
        })
        assertEquals("true", shown["shown"]!!.jsonPrimitive.content)
        assertEquals("Sam" to "On my way", rig.toasts.current.value?.let { it.title to it.body })
    }

    @Test
    fun `calendar events from the phone become nudges when their moment comes`() = runTest {
        val rig = Rig(this)
        backgroundScope.launch { rig.nudges.run() }
        rig.call("settings.set", buildJsonObject {
            put("calendarNudges", true)
            put("nudgeMinutes", 5)
        })
        val starts = rig.clock.nowMs() + 10 * 60_000L
        rig.call("calendar", buildJsonObject {
            putJsonArray("events") {
                addJsonObject {
                    put("id", "standup")
                    put("title", "Stand-up")
                    put("startsAtMs", starts)
                }
            }
        })
        runCurrent()
        assertNull(rig.toasts.current.value)
        advanceTimeBy(5 * 60_000L + 1)
        runCurrent()
        assertEquals("Stand-up in five minutes", rig.toasts.current.value?.title)
    }

    @Test
    fun `settings that cannot be kept are refused and the old ones stay`() = runTest {
        val rig = Rig(this)
        val refused = try {
            rig.call("settings.set", buildJsonObject { put("nudgeMinutes", 0) })
            null
        } catch (e: FeatureException) {
            e.code
        }
        assertEquals(ErrorCode.BAD_REQUEST, refused)
        assertEquals("5", rig.call("settings.get")["nudgeMinutes"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a malformed report is a bad request`() = runTest {
        val rig = Rig(this)
        val refused = try {
            rig.call("calendar", buildJsonObject { put("events", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(3)) }) })
            null
        } catch (e: FeatureException) {
            e.code
        }
        assertEquals(ErrorCode.BAD_REQUEST, refused)
    }

    @Test
    fun `events from the phone and from the TV's own calendar are both nudged, each replacing only its own`() = runTest {
        val rig = Rig(this)
        backgroundScope.launch { rig.nudges.run() }
        rig.call("settings.set", buildJsonObject { put("calendarNudges", true) })
        val now = rig.clock.nowMs()
        rig.nudges.setEvents("tv", listOf(CalendarEvent("dentist", "Dentist", now + 6 * 60_000L)))
        rig.call("calendar", buildJsonObject {
            putJsonArray("events") {
                addJsonObject {
                    put("id", "standup")
                    put("title", "Stand-up")
                    put("startsAtMs", now + 7 * 60_000L)
                }
            }
        })
        rig.call("calendar", buildJsonObject {
            putJsonArray("events") {
                addJsonObject {
                    put("id", "standup")
                    put("title", "Stand-up")
                    put("startsAtMs", now + 7 * 60_000L)
                }
            }
        })
        advanceTimeBy(60_000L + 1)
        runCurrent()
        assertEquals("Dentist in five minutes", rig.toasts.current.value?.title)
        rig.toasts.dismiss(rig.toasts.current.value?.id)
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals("Stand-up in five minutes", rig.toasts.current.value?.title)
    }

    @Test
    fun `presence is off until asked for, and switches on like the rest`() = runTest {
        val rig = Rig(this)
        assertEquals("false", rig.call("settings.get")["presence"]!!.jsonPrimitive.content)
        assertEquals("true", rig.call("settings.set", buildJsonObject { put("presence", true) })["presence"]!!.jsonPrimitive.content)
    }
}
