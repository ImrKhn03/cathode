package io.github.imrkhn03.cathode.voice

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

sealed interface MediaAction {
    data object Play : MediaAction
    data object Pause : MediaAction
    data object Stop : MediaAction
    data object Next : MediaAction
    data object Previous : MediaAction
    data object SkipIntro : MediaAction

    /** Negative [seconds] go back. */
    data class SeekBy(val seconds: Int) : MediaAction
    data class SeekTo(val seconds: Int) : MediaAction
    data class Speed(val rate: Float) : MediaAction
}

sealed interface VolumePowerAction {
    data class Step(val up: Boolean) : VolumePowerAction
    data class SetVolume(val percent: Int) : VolumePowerAction
    data class Mute(val muted: Boolean) : VolumePowerAction

    /** Zero [afterMinutes] turns the screen off now. Anything else sets the sleep timer. */
    data class PowerOff(val afterMinutes: Int = 0) : VolumePowerAction
    data object CancelPowerOff : VolumePowerAction
    data object PowerOn : VolumePowerAction
}

sealed interface NavAction {
    data class Move(val direction: Direction, val times: Int = 1) : NavAction
    data class Scroll(val direction: Direction, val times: Int = 1) : NavAction
    data object Select : NavAction
    data object Back : NavAction
    data object Home : NavAction

    /** [index] counts the items on screen from 1 in reading order. */
    data class SelectItem(val index: Int) : NavAction
    data class ClickText(val text: String) : NavAction
}

enum class TvSetting { BRIGHTNESS, DIALOGUE_BOOST, SUBTITLES, SUBTITLE_SIZE, PICTURE_MODE, SOUND_MODE, NIGHT_MODE, VIDEO_QUALITY }

enum class Adjustment { INCREASE, DECREASE, ON, OFF, SET }

/** [value] is only present for [Adjustment.SET], for example a picture mode's name. */
data class SettingChange(val setting: TvSetting, val adjustment: Adjustment, val value: String? = null)

data class TitleQuery(
    val query: String,
    val genre: String? = null,
    val actor: String? = null,
    val mood: String? = null,
    val maxMinutes: Int? = null,
    val service: String? = null,
    val limit: Int = DEFAULT_TITLE_LIMIT,
)

data class PlayRequest(
    val title: String,
    val season: Int? = null,
    val episode: Int? = null,
    val nextEpisode: Boolean = false,
    val service: String? = null,
)

/** A null title means whatever is playing now. */
sealed interface WatchlistAction {
    data class Add(val title: String? = null) : WatchlistAction
    data class Remove(val title: String? = null) : WatchlistAction
    data object Show : WatchlistAction
}

sealed interface SmartHomeAction {
    data class Scene(val name: String) : SmartHomeAction
    data class Switch(val device: String, val on: Boolean) : SmartHomeAction
    data class Level(val device: String, val percent: Int) : SmartHomeAction
}

enum class ToolFailure { UNKNOWN_TOOL, INVALID_ARGUMENTS, NOT_FOUND, UNAVAILABLE, NOT_ALLOWED, FAILED }

/** Thrown by [TvTools] with a message the assistant can read and act on. */
class ToolException(val failure: ToolFailure, message: String) : Exception(message)

/**
 * What the assistant can do to the TV, one function per tool it is offered. Each returns what the
 * assistant should know about the outcome and throws [ToolException] when the TV cannot do it.
 */
interface TvTools {
    suspend fun openApp(app: String): JsonElement
    suspend fun searchTitles(query: TitleQuery): JsonElement
    suspend fun playTitle(request: PlayRequest): JsonElement
    suspend fun mediaControl(action: MediaAction): JsonElement
    suspend fun volumeAndPower(action: VolumePowerAction): JsonElement
    suspend fun navigate(action: NavAction): JsonElement
    suspend fun typeText(text: String, submit: Boolean): JsonElement
    suspend fun changeSetting(change: SettingChange): JsonElement
    suspend fun watchlist(action: WatchlistAction): JsonElement
    suspend fun smartHome(action: SmartHomeAction): JsonElement

    /** What is on screen and playing: app, title, episode, position, visible text. */
    suspend fun screenContext(question: String?): JsonElement
    suspend fun runRoutine(name: String): JsonElement
    suspend fun agentTask(goal: String, app: String?): JsonElement

    /** Shows the TV's own search with [query] typed in, for a spoken "search for". */
    suspend fun showSearch(query: String) = Unit
}

suspend fun TvTools.perform(intent: VoiceIntent): JsonElement = when (intent) {
    VoiceIntent.Pause -> mediaControl(MediaAction.Pause)
    VoiceIntent.Play -> mediaControl(MediaAction.Play)
    VoiceIntent.Next -> mediaControl(MediaAction.Next)
    VoiceIntent.Previous -> mediaControl(MediaAction.Previous)
    is VoiceIntent.SeekBy -> mediaControl(MediaAction.SeekBy((intent.deltaMs / 1000).toInt()))
    is VoiceIntent.VolumeStep -> volumeAndPower(VolumePowerAction.Step(intent.up))
    is VoiceIntent.SetVolume -> volumeAndPower(VolumePowerAction.SetVolume(intent.percent))
    is VoiceIntent.Mute -> volumeAndPower(VolumePowerAction.Mute(intent.muted))
    is VoiceIntent.PowerOff -> volumeAndPower(VolumePowerAction.PowerOff(intent.afterMinutes))
    is VoiceIntent.OpenApp -> openApp(intent.name)
    VoiceIntent.Back -> navigate(NavAction.Back)
    VoiceIntent.Home -> navigate(NavAction.Home)
    VoiceIntent.Select -> navigate(NavAction.Select)
    is VoiceIntent.Scroll -> navigate(NavAction.Scroll(intent.direction))
    is VoiceIntent.SelectItem -> navigate(NavAction.SelectItem(intent.index))
    is VoiceIntent.Search -> {
        if (intent.app == null) showSearch(intent.query)
        searchTitles(TitleQuery(query = intent.query, service = intent.app))
    }
    is VoiceIntent.NightMode -> changeSetting(SettingChange(TvSetting.NIGHT_MODE, if (intent.on) Adjustment.ON else Adjustment.OFF))
}

internal class Tool(val spec: ToolSpec, val run: suspend (TvTools, JsonObject) -> JsonElement)

object TvToolRegistry {
    internal val tools: List<Tool> = listOf(
        Tool(
            ToolSpec(
                "open_app",
                "Open an installed app by the name the user said, such as Hotstar or YouTube. Call this when the " +
                    "user asks to open, launch or switch to an app.",
                objectSchema("app") { string("app", "The app's name as spoken. The TV matches it to an installed app.") },
            ),
        ) { tv, args -> tv.openApp(args.text("app")!!) },
        Tool(
            ToolSpec(
                "search_titles",
                "Find films and series across the streaming services this household pays for. Call this when the " +
                    "user describes what they want to watch by name, mood, genre, actor or length, or asks what to " +
                    "watch. Results come back as a list to choose from. Nothing starts playing.",
                objectSchema("query") {
                    string("query", "What to look for, in the user's words.")
                    string("genre", "A genre to keep to, such as thriller.")
                    string("actor", "A person who must be in it.")
                    string("mood", "A mood to match, such as light or tense.")
                    integer("max_minutes", "Longest running time in minutes.", min = 1)
                    string("service", "Keep to one service or app, such as Netflix.")
                    integer("limit", "How many results to return. Defaults to $DEFAULT_TITLE_LIMIT.", min = 1, max = MAX_TITLE_LIMIT)
                },
            ),
        ) { tv, args ->
            tv.searchTitles(
                TitleQuery(
                    query = args.text("query")!!,
                    genre = args.text("genre"),
                    actor = args.text("actor"),
                    mood = args.text("mood"),
                    maxMinutes = args.whole("max_minutes"),
                    service = args.text("service"),
                    limit = args.whole("limit") ?: DEFAULT_TITLE_LIMIT,
                ),
            )
        },
        Tool(
            ToolSpec(
                "play_title",
                "Start playing a named film, series, episode or video. Call this when the user asks to play or " +
                    "continue something by name. Set next_episode to carry on a series from where it was left.",
                objectSchema("title") {
                    string("title", "The film, series or video to play.")
                    integer("season", "Season number, when the user named one.", min = 1)
                    integer("episode", "Episode number, when the user named one.", min = 1)
                    boolean("next_episode", "True to play the episode after the last one watched.")
                    string("service", "The service or app to play it on, when the user named one.")
                },
            ),
        ) { tv, args ->
            tv.playTitle(
                PlayRequest(
                    title = args.text("title")!!,
                    season = args.whole("season"),
                    episode = args.whole("episode"),
                    nextEpisode = args.flag("next_episode") ?: false,
                    service = args.text("service"),
                ),
            )
        },
        Tool(
            ToolSpec(
                "media_control",
                "Control whatever is playing now: play, pause, stop, next, previous, jump by or to a time, skip the " +
                    "intro, or change speed. Call this for requests such as go back thirty seconds or skip the intro.",
                objectSchema("action") {
                    string("action", "What to do.", MEDIA_ACTIONS)
                    integer("seconds", "For seek_by, how far to jump, negative to go back. For seek_to, the position from the start.")
                    number("speed", "For set_speed, the playback rate, where 1 is normal.", min = 0, max = 4)
                },
            ),
        ) { tv, args -> tv.mediaControl(mediaAction(args)) },
        Tool(
            ToolSpec(
                "volume_power",
                "Change the volume, mute, or turn the TV off or on. Give delay_minutes with power_off to set a sleep " +
                    "timer, as in turn off in forty minutes.",
                objectSchema("action") {
                    string("action", "What to do.", VOLUME_POWER_ACTIONS)
                    integer("percent", "For set_volume, the level from 0 to 100.", min = 0, max = 100)
                    integer("delay_minutes", "For power_off, how long to wait first. Leave out to turn off now.", min = 1, max = 1440)
                },
            ),
        ) { tv, args -> tv.volumeAndPower(volumePowerAction(args)) },
        Tool(
            ToolSpec(
                "navigate",
                "Move around the screen like a remote: direction keys, select, back, home, scrolling, choosing the " +
                    "nth item on screen, or clicking something by its visible text. Call this for requests such as " +
                    "select the second one or scroll down.",
                objectSchema("action") {
                    string("action", "What to do.", NAV_ACTIONS)
                    integer("times", "How many times to repeat a move or scroll. Defaults to 1.", min = 1, max = MAX_REPEATS)
                    integer("index", "For select_item, which item, counting from 1 in reading order.", min = 1)
                    string("text", "For click_text, the visible text to click.")
                },
            ),
        ) { tv, args -> tv.navigate(navAction(args)) },
        Tool(
            ToolSpec(
                "type_text",
                "Type into the text field that has focus, for example a search box. Call this when the user dictates " +
                    "text or asks to search for something inside the app that is open.",
                objectSchema("text") {
                    string("text", "The text to type.")
                    boolean("submit", "True to press enter afterwards. Defaults to true.")
                },
            ),
        ) { tv, args -> tv.typeText(args.text("text")!!, args.flag("submit") ?: true) },
        Tool(
            ToolSpec(
                "change_setting",
                "Change a picture, sound or subtitle setting. Call this when the user describes a problem in plain " +
                    "words: voices too quiet means increase dialogue_boost, too bright means decrease brightness.",
                objectSchema("setting", "adjustment") {
                    string("setting", "Which setting.", TvSetting.entries.map { it.wire })
                    string("adjustment", "How to change it. Use set with a value for named modes.", Adjustment.entries.map { it.wire })
                    string("value", "For set, the mode or level to choose, such as cinema or large.")
                },
            ),
        ) { tv, args -> tv.changeSetting(settingChange(args)) },
        Tool(
            ToolSpec(
                "watchlist",
                "Add to, remove from, or show the household's watchlist. Leave title out to mean what is playing now, " +
                    "as in add this to my list.",
                objectSchema("action") {
                    string("action", "What to do.", WATCHLIST_ACTIONS)
                    string("title", "The film or series. Leave out for what is playing now.")
                },
            ),
        ) { tv, args ->
            tv.watchlist(
                when (args.text("action")) {
                    "add" -> WatchlistAction.Add(args.text("title"))
                    "remove" -> WatchlistAction.Remove(args.text("title"))
                    else -> WatchlistAction.Show
                },
            )
        },
        Tool(
            ToolSpec(
                "smart_home",
                "Control lights and other smart home devices, or switch on a scene such as movie mode.",
                objectSchema("action", "target") {
                    string("action", "What to do.", SMART_HOME_ACTIONS)
                    string("target", "The scene or device name as the user said it.")
                    integer("level", "For set_level, brightness or level from 0 to 100.", min = 0, max = 100)
                },
            ),
        ) { tv, args -> tv.smartHome(smartHomeAction(args)) },
        Tool(
            ToolSpec(
                "screen_context",
                "Read what is on the TV right now: the app, the title and episode, the playback position and the " +
                    "visible text. Call this before answering anything about what is playing or on screen, such as " +
                    "who is this actor or what is this song.",
                objectSchema { string("question", "What the user wants to know, to focus the answer.") },
            ),
        ) { tv, args -> tv.screenContext(args.text("question")) },
        Tool(
            ToolSpec(
                "run_routine",
                "Run one of the household's saved routines by name, such as good night.",
                objectSchema("name") { string("name", "The routine's name as the user said it.") },
            ),
        ) { tv, args -> tv.runRoutine(args.text("name")!!) },
        Tool(
            ToolSpec(
                "agent_task",
                "Hand over a multi-step job inside an app that the other tools cannot do, such as find yesterday's " +
                    "match highlights and play them. The TV works through the app's screens step by step and " +
                    "reports back. It is slow, so prefer the other tools when one of them fits.",
                objectSchema("goal") {
                    string("goal", "What should be true when the job is done, with every detail the user gave.")
                    string("app", "The app to do it in, when the user named one.")
                },
            ),
        ) { tv, args -> tv.agentTask(args.text("goal")!!, args.text("app")) },
    )

    val specs: List<ToolSpec> = tools.map { it.spec }
}

/** Runs the assistant's tool calls against the TV. Every failure comes back as a result the model can read. */
class ToolDispatcher(private val tv: TvTools) {
    suspend fun dispatch(call: ToolCall): ToolResult {
        val names = TvToolRegistry.specs.joinToString { it.name }
        val tool = find(call.name) ?: return failed(call, ToolFailure.UNKNOWN_TOOL, "No tool named ${call.name}. Tools: $names")
        val problems = validate(tool.spec.schema, call.arguments)
        if (problems.isNotEmpty()) return invalid(call, problems)
        return try {
            ToolResult(call.id, tool.run(tv, call.arguments as JsonObject).toString())
        } catch (e: BadArguments) {
            invalid(call, e.problems)
        } catch (e: ToolException) {
            failed(call, e.failure, e.message.orEmpty())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed(call, ToolFailure.FAILED, "The TV could not do that.")
        }
    }

    // Claude sometimes writes a tool's name in a different letter case.
    private fun find(name: String): Tool? =
        TvToolRegistry.tools.firstOrNull { it.spec.name == name }
            ?: TvToolRegistry.tools.singleOrNull { it.spec.name.equals(name, ignoreCase = true) }

    private fun invalid(call: ToolCall, problems: List<ArgumentProblem>) =
        failed(call, ToolFailure.INVALID_ARGUMENTS, "The arguments for ${call.name} are not valid.", problems)
}

internal fun failed(
    call: ToolCall,
    failure: ToolFailure,
    message: String,
    problems: List<ArgumentProblem> = emptyList(),
): ToolResult {
    val body = buildJsonObject {
        putJsonObject("error") {
            put("code", failure.name.lowercase())
            put("message", message)
            if (problems.isNotEmpty()) {
                put(
                    "problems",
                    buildJsonArray {
                        problems.forEach { add(buildJsonObject { put("path", it.path); put("problem", it.problem) }) }
                    },
                )
            }
        }
    }
    return ToolResult(call.id, body.toString(), isError = true)
}

private val TvSetting.wire get() = name.lowercase()
private val Adjustment.wire get() = name.lowercase()

private const val DEFAULT_TITLE_LIMIT = 10
private const val MAX_TITLE_LIMIT = 30
private const val MAX_REPEATS = 20

private val MEDIA_ACTIONS = listOf("play", "pause", "stop", "next", "previous", "seek_by", "seek_to", "skip_intro", "set_speed")
private val VOLUME_POWER_ACTIONS =
    listOf("volume_up", "volume_down", "set_volume", "mute", "unmute", "power_off", "cancel_power_off", "power_on")
private val NAV_ACTIONS = listOf(
    "up", "down", "left", "right", "select", "back", "home",
    "scroll_up", "scroll_down", "scroll_left", "scroll_right", "select_item", "click_text",
)
private val WATCHLIST_ACTIONS = listOf("add", "remove", "show")
private val SMART_HOME_ACTIONS = listOf("activate_scene", "turn_on", "turn_off", "set_level")

private fun mediaAction(args: JsonObject): MediaAction = when (val action = args.text("action")) {
    "play" -> MediaAction.Play
    "pause" -> MediaAction.Pause
    "stop" -> MediaAction.Stop
    "next" -> MediaAction.Next
    "previous" -> MediaAction.Previous
    "skip_intro" -> MediaAction.SkipIntro
    "seek_by" -> MediaAction.SeekBy(args.requireWhole("seconds", "action is seek_by"))
    "seek_to" -> args.requireWhole("seconds", "action is seek_to").let {
        if (it < 0) badArgument("seconds", "must not be negative for seek_to") else MediaAction.SeekTo(it)
    }
    else -> {
        val speed = args.decimal("speed") ?: badArgument("speed", "is required when action is $action")
        if (speed <= 0) badArgument("speed", "must be above 0") else MediaAction.Speed(speed.toFloat())
    }
}

private fun volumePowerAction(args: JsonObject): VolumePowerAction = when (args.text("action")) {
    "volume_up" -> VolumePowerAction.Step(up = true)
    "volume_down" -> VolumePowerAction.Step(up = false)
    "set_volume" -> VolumePowerAction.SetVolume(args.requireWhole("percent", "action is set_volume"))
    "mute" -> VolumePowerAction.Mute(true)
    "unmute" -> VolumePowerAction.Mute(false)
    "power_off" -> VolumePowerAction.PowerOff(args.whole("delay_minutes") ?: 0)
    "cancel_power_off" -> VolumePowerAction.CancelPowerOff
    else -> VolumePowerAction.PowerOn
}

private fun navAction(args: JsonObject): NavAction {
    val times = args.whole("times") ?: 1
    return when (val action = args.text("action")!!) {
        "select" -> NavAction.Select
        "back" -> NavAction.Back
        "home" -> NavAction.Home
        "select_item" -> NavAction.SelectItem(args.requireWhole("index", "action is select_item"))
        "click_text" -> NavAction.ClickText(args.require("text", "action is click_text"))
        else -> {
            val direction = Direction.valueOf(action.removePrefix("scroll_").uppercase())
            if (action.startsWith("scroll_")) NavAction.Scroll(direction, times) else NavAction.Move(direction, times)
        }
    }
}

private fun settingChange(args: JsonObject): SettingChange {
    val adjustment = Adjustment.valueOf(args.text("adjustment")!!.uppercase())
    val value = if (adjustment == Adjustment.SET) args.require("value", "adjustment is set") else null
    return SettingChange(TvSetting.valueOf(args.text("setting")!!.uppercase()), adjustment, value)
}

private fun smartHomeAction(args: JsonObject): SmartHomeAction {
    val target = args.text("target")!!
    return when (args.text("action")) {
        "activate_scene" -> SmartHomeAction.Scene(target)
        "turn_on" -> SmartHomeAction.Switch(target, on = true)
        "turn_off" -> SmartHomeAction.Switch(target, on = false)
        else -> SmartHomeAction.Level(target, args.requireWhole("level", "action is set_level"))
    }
}
