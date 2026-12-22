package io.github.imrkhn03.cathode.voice

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolsTest {
    private val tv = FakeTv()
    private val dispatcher = ToolDispatcher(tv)

    private fun errorOf(result: ToolResult): JsonObject {
        assertTrue("expected an error result", result.isError)
        return result.content.json().at("error") as JsonObject
    }

    private fun problemsOf(result: ToolResult): List<Pair<String, String>> =
        errorOf(result).getValue("problems").jsonArray.map {
            it.at("path").jsonPrimitive.content to it.at("problem").jsonPrimitive.content
        }

    @Test
    fun `there is one tool for each row of the plan's table`() {
        val expected = listOf(
            "open_app", "search_titles", "play_title", "media_control", "volume_power", "navigate", "type_text",
            "change_setting", "watchlist", "smart_home", "screen_context", "run_routine", "agent_task",
        )
        assertEquals(expected, TvToolRegistry.specs.map { it.name })
    }

    @Test
    fun `every tool has a description and a closed object schema`() {
        for (spec in TvToolRegistry.specs) {
            assertTrue(spec.name, spec.description.length > 20)
            assertEquals(spec.name, JsonPrimitive("object"), spec.schema["type"])
            assertEquals(spec.name, JsonPrimitive(false), spec.schema["additionalProperties"])
            val properties = spec.schema.getValue("properties") as JsonObject
            for (required in spec.schema.getValue("required").jsonArray) {
                assertTrue("${spec.name} requires an argument it does not define", required.jsonPrimitive.content in properties)
            }
        }
    }

    @Test
    fun `open app reaches the tv with the spoken name`() = runTest {
        val result = dispatcher.dispatch(call("open_app", """{"app":"Hotstar"}"""))
        assertFalse(result.isError)
        assertEquals("call_open_app", result.callId)
        assertEquals("""{"ok":true}""", result.content)
        assertEquals(listOf("openApp" to "Hotstar"), tv.calls)
    }

    @Test
    fun `go back thirty seconds becomes a backwards seek`() = runTest {
        dispatcher.dispatch(call("media_control", """{"action":"seek_by","seconds":-30}"""))
        assertEquals(listOf("mediaControl" to MediaAction.SeekBy(-30)), tv.calls)
    }

    @Test
    fun `skip the intro and speed are media actions`() = runTest {
        dispatcher.dispatch(call("media_control", """{"action":"skip_intro"}"""))
        dispatcher.dispatch(call("media_control", """{"action":"set_speed","speed":1.5}"""))
        assertEquals(listOf("mediaControl" to MediaAction.SkipIntro, "mediaControl" to MediaAction.Speed(1.5f)), tv.calls)
    }

    @Test
    fun `turn off in forty minutes sets the sleep timer`() = runTest {
        dispatcher.dispatch(call("volume_power", """{"action":"power_off","delay_minutes":40}"""))
        dispatcher.dispatch(call("volume_power", """{"action":"mute"}"""))
        dispatcher.dispatch(call("volume_power", """{"action":"set_volume","percent":30}"""))
        assertEquals(
            listOf(
                "volumeAndPower" to VolumePowerAction.PowerOff(afterMinutes = 40),
                "volumeAndPower" to VolumePowerAction.Mute(true),
                "volumeAndPower" to VolumePowerAction.SetVolume(30),
            ),
            tv.calls,
        )
    }

    @Test
    fun `select the second one and scroll down are navigation`() = runTest {
        dispatcher.dispatch(call("navigate", """{"action":"select_item","index":2}"""))
        dispatcher.dispatch(call("navigate", """{"action":"scroll_down","times":3}"""))
        dispatcher.dispatch(call("navigate", """{"action":"left"}"""))
        assertEquals(
            listOf(
                "navigate" to NavAction.SelectItem(2),
                "navigate" to NavAction.Scroll(Direction.DOWN, times = 3),
                "navigate" to NavAction.Move(Direction.LEFT, times = 1),
            ),
            tv.calls,
        )
    }

    @Test
    fun `typed text is submitted unless told otherwise`() = runTest {
        dispatcher.dispatch(call("type_text", """{"text":"lo-fi beats"}"""))
        dispatcher.dispatch(call("type_text", """{"text":"lo-fi","submit":false}"""))
        assertEquals(listOf("typeText" to ("lo-fi beats" to true), "typeText" to ("lo-fi" to false)), tv.calls)
    }

    @Test
    fun `plain-language settings arrive as a setting and a direction`() = runTest {
        dispatcher.dispatch(call("change_setting", """{"setting":"dialogue_boost","adjustment":"increase"}"""))
        dispatcher.dispatch(call("change_setting", """{"setting":"picture_mode","adjustment":"set","value":"cinema"}"""))
        assertEquals(
            listOf(
                "changeSetting" to SettingChange(TvSetting.DIALOGUE_BOOST, Adjustment.INCREASE),
                "changeSetting" to SettingChange(TvSetting.PICTURE_MODE, Adjustment.SET, "cinema"),
            ),
            tv.calls,
        )
    }

    @Test
    fun `the remaining tools carry their arguments through`() = runTest {
        dispatcher.dispatch(call("search_titles", """{"query":"thrillers","genre":"thriller","max_minutes":120}"""))
        dispatcher.dispatch(call("play_title", """{"title":"Panchayat","next_episode":true}"""))
        dispatcher.dispatch(call("watchlist", """{"action":"add"}"""))
        dispatcher.dispatch(call("smart_home", """{"action":"activate_scene","target":"movie mode"}"""))
        dispatcher.dispatch(call("screen_context", """{"question":"who is this actor"}"""))
        dispatcher.dispatch(call("run_routine", """{"name":"good night"}"""))
        dispatcher.dispatch(call("agent_task", """{"goal":"find yesterday's match highlights and play them"}"""))
        assertEquals(
            listOf(
                "searchTitles" to TitleQuery("thrillers", genre = "thriller", maxMinutes = 120),
                "playTitle" to PlayRequest("Panchayat", nextEpisode = true),
                "watchlist" to WatchlistAction.Add(null),
                "smartHome" to SmartHomeAction.Scene("movie mode"),
                "screenContext" to "who is this actor",
                "runRoutine" to "good night",
                "agentTask" to ("find yesterday's match highlights and play them" to null),
            ),
            tv.calls,
        )
    }

    @Test
    fun `an unknown tool is refused with the names that exist`() = runTest {
        val error = errorOf(dispatcher.dispatch(call("order_pizza")))
        assertEquals("unknown_tool", error.text("code"))
        assertTrue(error.text("message")!!.contains("open_app"))
        assertTrue(tv.calls.isEmpty())
    }

    @Test
    fun `a tool name in the wrong letter case still runs`() = runTest {
        assertFalse(dispatcher.dispatch(call("Open_App", """{"app":"Hotstar"}""")).isError)
        assertEquals(listOf("openApp" to "Hotstar"), tv.calls)
    }

    @Test
    fun `a missing required argument is reported by name and nothing runs`() = runTest {
        val result = dispatcher.dispatch(call("open_app", "{}"))
        assertEquals("invalid_arguments", errorOf(result).text("code"))
        assertEquals(listOf("app" to "is required"), problemsOf(result))
        assertTrue(tv.calls.isEmpty())
    }

    @Test
    fun `wrong types unknown names and values outside the allowed set are all reported`() = runTest {
        val result = dispatcher.dispatch(call("volume_power", """{"action":"explode","percent":"loud","colour":"red"}"""))
        val problems = problemsOf(result).toMap()
        assertEquals(setOf("action", "percent", "colour"), problems.keys)
        assertTrue(problems.getValue("action").contains("volume_up"))
        assertEquals("must be a whole number", problems.getValue("percent"))
        assertTrue(tv.calls.isEmpty())
    }

    @Test
    fun `numbers outside the allowed range are refused`() = runTest {
        assertEquals(
            listOf("percent" to "must be at most 100"),
            problemsOf(dispatcher.dispatch(call("volume_power", """{"action":"set_volume","percent":150}"""))),
        )
        assertEquals(
            listOf("index" to "must be at least 1"),
            problemsOf(dispatcher.dispatch(call("navigate", """{"action":"select_item","index":0}"""))),
        )
        assertEquals(
            listOf("seconds" to "must be a whole number"),
            problemsOf(dispatcher.dispatch(call("media_control", """{"action":"seek_by","seconds":1.5}"""))),
        )
    }

    @Test
    fun `an argument that only some actions need is demanded for those actions`() = runTest {
        assertEquals(
            listOf("seconds" to "is required when action is seek_by"),
            problemsOf(dispatcher.dispatch(call("media_control", """{"action":"seek_by"}"""))),
        )
        assertEquals(
            listOf("value" to "is required when adjustment is set"),
            problemsOf(dispatcher.dispatch(call("change_setting", """{"setting":"picture_mode","adjustment":"set"}"""))),
        )
        assertTrue(tv.calls.isEmpty())
    }

    @Test
    fun `arguments that are not an object are refused`() = runTest {
        val result = dispatcher.dispatch(ToolCall("c1", "open_app", JsonPrimitive("{app: Hotstar")))
        assertEquals(listOf("arguments" to "must be an object"), problemsOf(result))
    }

    @Test
    fun `a blank string does not count as an answer`() = runTest {
        assertEquals(listOf("app" to "must not be empty"), problemsOf(dispatcher.dispatch(call("open_app", """{"app":"  "}"""))))
    }

    @Test
    fun `a failure the tv explains reaches the model with its code and words`() = runTest {
        tv.failure = ToolException(ToolFailure.NOT_FOUND, "No app called Hotstar is installed")
        val error = errorOf(dispatcher.dispatch(call("open_app", """{"app":"Hotstar"}""")))
        assertEquals("not_found", error.text("code"))
        assertEquals("No app called Hotstar is installed", error.text("message"))
    }

    @Test
    fun `an unexpected crash is reported without its internals`() = runTest {
        tv.failure = IllegalStateException("NullPointerException at com.secret.Internal")
        val result = dispatcher.dispatch(call("open_app", """{"app":"Hotstar"}"""))
        assertEquals("failed", errorOf(result).text("code"))
        assertFalse(result.content.contains("secret"))
    }

    @Test
    fun `fast-path intents use the same tv functions as the tools`() = runTest {
        tv.perform(VoiceIntent.Pause)
        tv.perform(VoiceIntent.SeekBy(-30_000))
        tv.perform(VoiceIntent.PowerOff(afterMinutes = 40))
        tv.perform(VoiceIntent.SelectItem(2))
        tv.perform(VoiceIntent.Search("lo-fi beats", app = "YouTube"))
        assertEquals(
            listOf(
                "mediaControl" to MediaAction.Pause,
                "mediaControl" to MediaAction.SeekBy(-30),
                "volumeAndPower" to VolumePowerAction.PowerOff(afterMinutes = 40),
                "navigate" to NavAction.SelectItem(2),
                "searchTitles" to TitleQuery("lo-fi beats", service = "YouTube"),
            ),
            tv.calls,
        )
    }

    @Test
    fun `a spoken search with no app named shows the TV's own search, and one in an app does not`() = runTest {
        tv.perform(VoiceIntent.Search("heat"))
        tv.perform(VoiceIntent.Search("heat", app = "Netflix"))
        assertEquals(
            listOf(
                "showSearch" to "heat",
                "searchTitles" to TitleQuery("heat"),
                "searchTitles" to TitleQuery("heat", service = "Netflix"),
            ),
            tv.calls,
        )
    }
}
