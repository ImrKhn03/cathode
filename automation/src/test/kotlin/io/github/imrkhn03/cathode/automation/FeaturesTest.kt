package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.pairing.FeatureEvent
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class FeaturesTest {
    private class Rig(scope: TestScope) {
        val clock = scope.wallClock()
        val sink = RecordingSink(clock, level = 0)
        val attention = AttentionTracker(clock)
        val toasts = ToastQueue(clock, scope.backgroundScope, playing = { false })
        val store = RoutineStore(MemoryStore())
        val engine = RoutineEngine(store, sink, toasts, attention, clock, scope.backgroundScope, zone = { ZoneOffset.UTC })
        val sleep = SleepTimer(sink, clock, scope.backgroundScope)
        val idle = idleSettings(MemoryStore())
        val routines = RoutinesFeature(store, engine, sleep, idle, clock)

        var feed = listOf<Match>()
        val tickerSettings = tickerSettings(MemoryStore())
        val watcher = ScoreWatcher({ feed }, tickerSettings.value, toasts, clock)
        val ticker = TickerFeature(tickerSettings, watcher, toasts)

        val routineEvents = mutableListOf<FeatureEvent>()
        val tickerEvents = mutableListOf<FeatureEvent>()

        init {
            scope.backgroundScope.launch { routines.events.toList(routineEvents) }
            scope.backgroundScope.launch { ticker.events.toList(tickerEvents) }
            scope.runCurrent()
        }

        suspend fun routines(action: String, args: JsonObject = JsonObject(emptyMap())) = routines.call(OWNER, action, args).jsonObject
        suspend fun ticker(action: String, args: JsonObject = JsonObject(emptyMap())) = ticker.call(OWNER, action, args).jsonObject
    }

    private fun args(vararg pairs: Pair<String, Any?>) = buildJsonObject {
        for ((key, value) in pairs) {
            when (value) {
                null -> put(key, JsonNull)
                is Number -> put(key, value)
                is JsonObject -> put(key, value)
                else -> put(key, value.toString())
            }
        }
    }

    private suspend fun refusal(call: suspend () -> Unit): ErrorCode {
        try {
            call()
        } catch (e: FeatureException) {
            return e.code
        }
        fail("The call should have been refused")
        error("unreachable")
    }

    private fun List<FeatureEvent>.types() = map { it.data.jsonObject.getValue("type").jsonPrimitive.content }

    private val lightsJson = AutomationJson.parseToJsonElement(
        """{"name":"Lights","triggers":[{"t":"time","hour":18,"minute":30,"days":["FRIDAY"]}],"actions":[{"t":"scene","name":"Evening"}]}""",
    ).jsonObject

    @Test
    fun `reading needs READ, running and the sleep timer POWER, editing MANAGE`() = runTest {
        val feature = Rig(this).routines
        assertEquals(
            listOf(Permission.READ, Permission.READ, Permission.READ),
            listOf("list", "sleep.status", "idle.get").map(feature::permission),
        )
        assertEquals(
            listOf(Permission.POWER, Permission.POWER, Permission.POWER, Permission.POWER),
            listOf("run", "sleep.start", "sleep.extend", "sleep.cancel").map(feature::permission),
        )
        assertEquals(
            listOf(Permission.MANAGE, Permission.MANAGE, Permission.MANAGE),
            listOf("save", "delete", "idle.set").map(feature::permission),
        )
        assertNull(feature.permission("format"))
        assertEquals("routines", feature.name)
    }

    @Test
    fun `the ticker lets anyone read and dismiss, and managers choose the teams`() = runTest {
        val feature = Rig(this).ticker
        assertEquals(Permission.READ, feature.permission("matches"))
        assertEquals(listOf(Permission.MANAGE, Permission.MANAGE), listOf("follow", "unfollow").map(feature::permission))
        assertEquals(Permission.NAVIGATE, feature.permission("toast.dismiss"))
        assertNull(feature.permission("bet"))
        assertEquals("ticker", feature.name)
    }

    @Test
    fun `the list has every routine and when the timed ones next run`() = runTest {
        val listing = Rig(this).routines("list")
        assertEquals(listOf("Good night", "Movie night", "Weekly reboot"), listing.getValue("routines").jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content })
        assertEquals(mapOf("Weekly reboot" to JsonPrimitive(at("2026-12-27T04:00:00Z"))), listing.getValue("nextRuns").jsonObject.toMap())
    }

    @Test
    fun `a saved routine is stored, returned whole and announced`() = runTest {
        val rig = Rig(this)
        val saved = rig.routines("save", args("routine" to lightsJson))
        runCurrent()
        val expected = Routine("Lights", listOf(Trigger.At(18, 30, setOf(Day.FRIDAY))), actions = listOf(RoutineAction.Scene("Evening")))
        assertEquals(expected, rig.store.find("Lights"))
        assertEquals(expected, AutomationJson.decodeFromJsonElement(Routine.serializer(), saved))
        assertEquals(listOf("routines"), rig.routineEvents.types())
        assertEquals(4, rig.routineEvents.single().data.jsonObject.getValue("routines").jsonArray.size)
    }

    @Test
    fun `a routine that cannot work is refused as a bad request`() = runTest {
        val rig = Rig(this)
        val noActions = JsonObject(lightsJson + ("actions" to AutomationJson.parseToJsonElement("[]")))
        assertEquals(ErrorCode.BAD_REQUEST, refusal { rig.routines("save", args("routine" to noActions)) })
        assertEquals(ErrorCode.BAD_REQUEST, refusal { rig.routines("save", args("routine" to "Lights")) })
        assertEquals(ErrorCode.BAD_REQUEST, refusal { rig.routines("save") })
        assertEquals(3, rig.store.routines.value.size)
    }

    @Test
    fun `deleting removes a routine and a missing one is not found`() = runTest {
        val rig = Rig(this)
        assertEquals("Movie night", rig.routines("delete", args("name" to "Movie night")).getValue("deleted").jsonPrimitive.content)
        assertNull(rig.store.find("Movie night"))
        assertEquals(ErrorCode.NOT_FOUND, refusal { rig.routines("delete", args("name" to "Movie night")) })
        assertEquals(ErrorCode.BAD_REQUEST, refusal { rig.routines("delete", args("name" to 7)) })
    }

    @Test
    fun `a routine runs by name and its report goes out as an event`() = runTest {
        val rig = Rig(this)
        assertEquals("Movie night", rig.routines("run", args("name" to "movie night")).getValue("started").jsonPrimitive.content)
        runCurrent()
        assertEquals(listOf("scene Movie night", "send Launch(packageName=com.netflix.mediaclient)"), rig.sink.log)
        val report = rig.routineEvents.single().data.jsonObject
        assertEquals("run", report.getValue("type").jsonPrimitive.content)
        assertEquals(
            RunReport("Movie night", RunCause.MANUAL, START, START),
            AutomationJson.decodeFromJsonElement(RunReport.serializer(), report.getValue("report")),
        )
    }

    @Test
    fun `a routine runs by its phrase`() = runTest {
        val rig = Rig(this)
        assertEquals("Good night", rig.routines("run", args("phrase" to "good night")).getValue("started").jsonPrimitive.content)
        runCurrent()
        assertEquals(listOf("pause", "send Power(action=STANDBY)", "volume 0"), rig.sink.log)
    }

    @Test
    fun `running something unknown, unnamed or already running is refused`() = runTest {
        val rig = Rig(this)
        assertEquals(ErrorCode.NOT_FOUND, refusal { rig.routines("run", args("name" to "Ghost")) })
        assertEquals(ErrorCode.NOT_FOUND, refusal { rig.routines("run", args("phrase" to "abracadabra")) })
        assertEquals(ErrorCode.BAD_REQUEST, refusal { rig.routines("run") })
        rig.store.save(Routine("Slow", actions = listOf(RoutineAction.Wait(60))))
        rig.routines("run", args("name" to "Slow"))
        assertEquals(ErrorCode.UNAVAILABLE, refusal { rig.routines("run", args("name" to "Slow")) })
        assertEquals(ErrorCode.NOT_FOUND, refusal { rig.routines("explode") })
    }

    @Test
    fun `the sleep timer starts, reports, extends and cancels`() = runTest {
        val rig = Rig(this)
        val idle = rig.routines("sleep.status")
        assertEquals(JsonPrimitive(false), idle.getValue("running"))
        assertEquals(JsonNull, idle.getValue("endsAtMs"))
        assertEquals(JsonNull, idle.getValue("remainingMs"))
        assertEquals(JsonPrimitive(false), idle.getValue("fading"))
        val started = rig.routines("sleep.start", args("minutes" to 30))
        assertEquals(JsonPrimitive(START + 30 * MINUTE), started.getValue("endsAtMs"))
        assertEquals(JsonPrimitive(true), started.getValue("running"))
        advance(10 * MINUTE)
        assertEquals(JsonPrimitive(20 * MINUTE), rig.routines("sleep.status").getValue("remainingMs"))
        assertEquals(JsonPrimitive(35 * MINUTE), rig.routines("sleep.extend", args("minutes" to 15)).getValue("remainingMs"))
        runCurrent()
        assertEquals(JsonPrimitive(false), rig.routines("sleep.cancel").getValue("running"))
        advance(2 * HOUR)
        assertFalse("send Power(action=STANDBY)" in rig.sink.log)
        assertEquals(listOf("sleep", "sleep", "sleep"), rig.routineEvents.types())
    }

    @Test
    fun `a sleep timer that runs out puts the TV in standby`() = runTest {
        val rig = Rig(this)
        rig.routines("sleep.start", args("minutes" to 1))
        advance(MINUTE)
        assertTrue("send Power(action=STANDBY)" in rig.sink.log)
        assertEquals(JsonPrimitive(false), rig.routines("sleep.status").getValue("running"))
    }

    @Test
    fun `sleep timer requests that make no sense are refused`() = runTest {
        val rig = Rig(this)
        assertEquals(ErrorCode.BAD_REQUEST, refusal { rig.routines("sleep.start", args("minutes" to 0)) })
        assertEquals(ErrorCode.BAD_REQUEST, refusal { rig.routines("sleep.start", args("minutes" to "30")) })
        assertEquals(ErrorCode.BAD_REQUEST, refusal { rig.routines("sleep.start") })
        assertEquals(ErrorCode.UNAVAILABLE, refusal { rig.routines("sleep.extend", args("minutes" to 5)) })
    }

    @Test
    fun `idle settings are read, changed one at a time and announced`() = runTest {
        val rig = Rig(this)
        assertEquals(args("ambientAfterMinutes" to 10, "standbyAfterMinutes" to 60), rig.routines("idle.get"))
        assertEquals(args("ambientAfterMinutes" to 10, "standbyAfterMinutes" to 30), rig.routines("idle.set", args("standbyAfterMinutes" to 30)))
        assertEquals(args("ambientAfterMinutes" to null, "standbyAfterMinutes" to 30), rig.routines("idle.set", args("ambientAfterMinutes" to null)))
        assertEquals(IdleSettings(null, 30), rig.idle.value.value)
        runCurrent()
        assertEquals("idle", rig.routineEvents.types().last())
    }

    @Test
    fun `idle settings that cannot work are refused`() = runTest {
        val rig = Rig(this)
        assertEquals(ErrorCode.BAD_REQUEST, refusal { rig.routines("idle.set", args("standbyAfterMinutes" to 5)) })
        assertEquals(ErrorCode.BAD_REQUEST, refusal { rig.routines("idle.set", args("ambientAfterMinutes" to "soon")) })
        assertEquals(IdleSettings(10, 60), rig.idle.value.value)
    }

    @Test
    fun `teams are followed and unfollowed, and the change is announced`() = runTest {
        val rig = Rig(this)
        assertEquals(listOf("Mumbai"), rig.ticker("follow", args("team" to " Mumbai ")).getValue("teams").jsonArray.map { it.jsonPrimitive.content })
        rig.ticker("follow", args("team" to "Arsenal"))
        rig.ticker("follow", args("team" to "mumbai"))
        assertEquals(listOf("Mumbai", "Arsenal"), rig.tickerSettings.value.value.teams)
        assertEquals(listOf("Arsenal"), rig.ticker("unfollow", args("team" to "MUMBAI")).getValue("teams").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(ErrorCode.BAD_REQUEST, refusal { rig.ticker("follow", args("team" to "  ")) })
        assertEquals(ErrorCode.BAD_REQUEST, refusal { rig.ticker("follow") })
        runCurrent()
        assertTrue(rig.tickerEvents.types().all { it == "teams" })
        assertEquals(listOf(JsonPrimitive("Arsenal")), rig.tickerEvents.last().data.jsonObject.getValue("teams").jsonArray.toList())
    }

    @Test
    fun `the current matches come with the followed teams and the toast on screen`() = runTest {
        val rig = Rig(this)
        val game = Match(id = "m1", competition = "IPL", home = "Mumbai", away = "Chennai", status = MatchStatus.LIVE, startsAtMs = START)
        rig.ticker("follow", args("team" to "Mumbai"))
        rig.feed = listOf(game)
        rig.watcher.poll()
        runCurrent()
        val reply = rig.ticker("matches")
        assertEquals(listOf(game), reply.getValue("matches").jsonArray.map { AutomationJson.decodeFromJsonElement(Match.serializer(), it) })
        assertEquals(listOf(JsonPrimitive("Mumbai")), reply.getValue("teams").jsonArray.toList())
        assertEquals("match:m1", reply.getValue("toast").jsonObject.getValue("id").jsonPrimitive.content)
        assertEquals(setOf("teams", "matches", "toast"), rig.tickerEvents.types().toSet())
    }

    @Test
    fun `a toast is dismissed from the remote and the empty screen is announced`() = runTest {
        val rig = Rig(this)
        rig.toasts.post(Toast(id = "hello", title = "Hello"))
        runCurrent()
        assertEquals(JsonPrimitive(true), rig.ticker("toast.dismiss", args("id" to "hello")).getValue("dismissed"))
        assertEquals(JsonPrimitive(false), rig.ticker("toast.dismiss").getValue("dismissed"))
        runCurrent()
        assertNull(rig.toasts.current.value)
        assertEquals(listOf("toast", "toast"), rig.tickerEvents.types())
        assertEquals(JsonNull, rig.tickerEvents.last().data.jsonObject.getValue("toast"))
        assertEquals(ErrorCode.NOT_FOUND, refusal { rig.ticker("bet") })
    }
}
