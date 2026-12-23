package io.github.imrkhn03.cathode.stick.voice

import io.github.imrkhn03.cathode.stick.core.NightSound
import android.content.Intent
import androidx.core.net.toUri
import io.github.imrkhn03.cathode.adapters.AppAdapter
import io.github.imrkhn03.cathode.adapters.searchIntent
import io.github.imrkhn03.cathode.automation.RoutineEngine
import io.github.imrkhn03.cathode.automation.RoutineStore
import io.github.imrkhn03.cathode.automation.SleepTimer
import io.github.imrkhn03.cathode.library.Library
import io.github.imrkhn03.cathode.library.SearchResult
import io.github.imrkhn03.cathode.library.TitleSourceException
import io.github.imrkhn03.cathode.library.TitleSummary
import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.pairing.allows
import io.github.imrkhn03.cathode.protocol.AppEntry
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.EditAction
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.protocol.PowerAction
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.protocol.Reply
import io.github.imrkhn03.cathode.smarthome.HomeAssistantException
import io.github.imrkhn03.cathode.smarthome.SmartHome
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.input.CathodeAccessibilityService
import io.github.imrkhn03.cathode.voice.Adjustment
import io.github.imrkhn03.cathode.voice.AgentRunner
import io.github.imrkhn03.cathode.voice.Direction
import io.github.imrkhn03.cathode.voice.MediaAction
import io.github.imrkhn03.cathode.voice.NavAction
import io.github.imrkhn03.cathode.voice.PlayRequest
import io.github.imrkhn03.cathode.voice.SettingChange
import io.github.imrkhn03.cathode.voice.SmartHomeAction
import io.github.imrkhn03.cathode.voice.TitleQuery
import io.github.imrkhn03.cathode.voice.ToolException
import io.github.imrkhn03.cathode.voice.ToolFailure
import io.github.imrkhn03.cathode.voice.TvSetting
import io.github.imrkhn03.cathode.voice.TvTools
import io.github.imrkhn03.cathode.voice.VolumePowerAction
import io.github.imrkhn03.cathode.voice.WatchlistAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt
import io.github.imrkhn03.cathode.stick.core.YOUTUBE_PACKAGE
import io.github.imrkhn03.cathode.stick.core.youTubeSearchLink
import io.github.imrkhn03.cathode.stick.core.youTubeTvUrl
import io.github.imrkhn03.cathode.stick.YouTubeRoute

/** Speech from the TV's own microphone comes from whoever is in the room. */
private val ROOM = Caller(deviceId = "tv-microphone", name = "The TV's microphone", role = DeviceRole.HOUSEHOLD)

internal class ToolParts(
    val runtime: StickRuntime,
    val library: Library,
    val home: SmartHome,
    val routines: RoutineStore,
    val engine: RoutineEngine,
    val sleep: SleepTimer,
    val device: StickAgentDevice,
    val agent: () -> AgentRunner,
)

/**
 * The assistant's hands on the TV. Commands go through the same handler as a remote's, as the person who
 * spoke, so the assistant can never do more than that person's remote could.
 */
internal class StickTvTools(private val parts: ToolParts) : TvTools {
    private val runtime = parts.runtime

    override suspend fun openApp(app: String): JsonElement {
        val entry = findApp(app) ?: fail(ToolFailure.NOT_FOUND, "No app called $app is on this TV")
        send(Command.Launch(entry.packageName))
        return buildJsonObject { put("opened", entry.label) }
    }

    override suspend fun searchTitles(query: TitleQuery): JsonElement {
        query.service?.let { service -> return searchInApp(service, query.query) }
        val outcome = parts.library.search.search(query.query)
        val results = outcome.results.filter { it !is SearchResult.Link }.take(query.limit)
        return buildJsonObject {
            put("query", query.query)
            put("results", JsonArray(results.map(::describe)))
            if (outcome.failedSources.isNotEmpty()) put("unavailable", JsonArray(outcome.failedSources.map(::JsonPrimitive)))
        }
    }

    override suspend fun showSearch(query: String) {
        if (runtime.recents.ownScreen == YOUTUBE_PACKAGE) return send(Command.Open(youTubeSearchLink(query)))
        withContext(Dispatchers.Main) {
            runtime.launcher.search(query)
            runtime.displays.showLauncher()
        }
    }

    override suspend fun playTitle(request: PlayRequest): JsonElement {
        val episode = request.season?.let { season -> "season $season" + (request.episode?.let { ", episode $it" } ?: "") }
        if (request.service == null) {
            ownCopy(request.title)?.let { media ->
                send(Command.Open(media.media.uri, null, media.media.title))
                return buildJsonObject {
                    put("playing", media.media.title)
                    put("from", if (media.media.uri.startsWith("putio:")) "put.io" else "this TV's storage")
                }
            }
        }
        val title = findTitle(request.title)
        val app = request.service?.let { service -> appAdapter(service) ?: fail(ToolFailure.NOT_FOUND, "$service is not on this TV") }
            ?: title?.let { streamingAppFor(it) }
            ?: fail(ToolFailure.NOT_FOUND, "None of the apps on this TV has ${request.title}")
        val opened = searchInApp(app.name, title?.title ?: request.title)
        return buildJsonObject {
            put("opened", app.name)
            put("searchingFor", title?.title ?: request.title)
            put("next", "The title's page is open in ${app.name}; press play or pick ${episode ?: "the episode"} on screen")
            put("detail", opened)
        }
    }

    override suspend fun mediaControl(action: MediaAction): JsonElement {
        require(Permission.PLAYBACK)
        val media = runtime.media
        val done = when (action) {
            MediaAction.Play -> media.play()
            MediaAction.Pause, MediaAction.Stop -> media.pause()
            MediaAction.Next -> media.next()
            MediaAction.Previous -> media.previous()
            MediaAction.SkipIntro -> parts.device.pressLabelled(SKIP_LABELS) != null
            is MediaAction.SeekBy -> sendOk(Command.SeekBy(action.seconds * 1000L))
            is MediaAction.SeekTo -> sendOk(Command.Seek(action.seconds * 1000L))
            is MediaAction.Speed -> sendOk(Command.Speed(action.rate))
        }
        if (!done) {
            val why = if (action == MediaAction.SkipIntro) "There is no skip button on screen" else "Nothing is playing"
            fail(ToolFailure.UNAVAILABLE, why)
        }
        return buildJsonObject { put("done", action.toString()) }
    }

    override suspend fun volumeAndPower(action: VolumePowerAction): JsonElement {
        val sound = runtime.system.sound
        when (action) {
            is VolumePowerAction.Step -> send(Command.Key(if (action.up) RemoteKey.VOLUME_UP else RemoteKey.VOLUME_DOWN))
            is VolumePowerAction.SetVolume -> {
                require(Permission.PLAYBACK)
                val max = sound.read().max
                sound.setVolume((action.percent.coerceIn(0, 100) * max / 100f).roundToInt())?.let { fail(ToolFailure.FAILED, it) }
            }
            is VolumePowerAction.Mute -> {
                require(Permission.PLAYBACK)
                sound.setMuted(action.muted)?.let { fail(ToolFailure.FAILED, it) }
            }
            is VolumePowerAction.PowerOff -> if (action.afterMinutes <= 0) {
                send(Command.Power(PowerAction.STANDBY))
            } else {
                require(Permission.POWER)
                parts.sleep.start(action.afterMinutes * 60_000L)
            }
            VolumePowerAction.CancelPowerOff -> {
                require(Permission.POWER)
                if (!parts.sleep.cancel()) fail(ToolFailure.NOT_FOUND, "No sleep timer is set")
            }
            VolumePowerAction.PowerOn -> send(Command.Power(PowerAction.WAKE))
        }
        val now = sound.read()
        return buildJsonObject {
            put("done", action.toString())
            if (now.max > 0) put("volumePercent", now.volume * 100 / now.max)
            put("muted", now.muted)
        }
    }

    override suspend fun navigate(action: NavAction): JsonElement {
        when (action) {
            is NavAction.Move -> repeat(action.times.coerceIn(1, MAX_MOVES)) { send(Command.Key(keyFor(action.direction))) }
            is NavAction.Scroll -> {
                require(Permission.NAVIGATE)
                repeat(action.times.coerceIn(1, MAX_MOVES)) {
                    if (!parts.device.scroll(null, action.direction)) {
                        repeat(KEYS_PER_SCROLL) { send(Command.Key(keyFor(action.direction))) }
                    }
                }
            }
            NavAction.Select -> send(Command.Key(RemoteKey.OK))
            NavAction.Back -> send(Command.Key(RemoteKey.BACK))
            NavAction.Home -> send(Command.Key(RemoteKey.HOME))
            is NavAction.SelectItem -> {
                require(Permission.NAVIGATE)
                val items = parts.device.visibleText()
                val label = items.getOrNull(action.index - 1) ?: fail(ToolFailure.NOT_FOUND, "There are only ${items.size} items on screen")
                parts.device.pressLabelled(listOf(label)) ?: fail(ToolFailure.FAILED, "Item ${action.index} cannot be pressed")
            }
            is NavAction.ClickText -> {
                require(Permission.NAVIGATE)
                parts.device.pressLabelled(listOf(action.text)) ?: fail(ToolFailure.NOT_FOUND, "Nothing on screen says ${action.text}")
            }
        }
        return buildJsonObject { put("done", action.toString()) }
    }

    override suspend fun typeText(text: String, submit: Boolean): JsonElement {
        send(Command.Text(text))
        if (submit) send(Command.Edit(EditAction.ENTER))
        return buildJsonObject {
            put("typed", text)
            put("submitted", submit)
        }
    }

    override suspend fun changeSetting(change: SettingChange): JsonElement {
        require(Permission.MANAGE)
        val picture = runtime.system.picture
        val night = runtime.system.nightSound
        val now = picture.choices.value
        var nightAfter = night.level.value
        when (change.setting) {
            TvSetting.NIGHT_MODE -> {
                nightAfter = nightLevel(nightAfter, change)
                night.setLevel(nightAfter)
                picture.setNightLight(
                    when (change.adjustment) {
                        Adjustment.ON -> NIGHT_LIGHT_ON
                        Adjustment.OFF -> 0
                        Adjustment.INCREASE -> now.nightLight + STEP
                        Adjustment.DECREASE -> now.nightLight - STEP
                        Adjustment.SET -> change.value?.toIntOrNull()?.coerceIn(0, 100) ?: NIGHT_LIGHT_ON
                    },
                )
            }
            TvSetting.DIALOGUE_BOOST -> {
                nightAfter = nightLevel(nightAfter, change)
                night.setLevel(nightAfter)
            }
            TvSetting.BRIGHTNESS -> picture.setDimming(
                when (change.adjustment) {
                    Adjustment.ON, Adjustment.INCREASE -> now.dimming - STEP
                    Adjustment.OFF, Adjustment.DECREASE -> now.dimming + STEP
                    Adjustment.SET -> 100 - percent(change)
                },
            )
            else -> fail(
                ToolFailure.UNAVAILABLE,
                "${change.setting.name.lowercase().replace('_', ' ')} is set inside the app that is playing; use agent_task to change it there",
            )
        }
        val after = picture.choices.value
        return buildJsonObject {
            put("nightSound", nightAfter.name.lowercase())
            put("nightLightPercent", after.nightLight)
            put("brightnessPercent", 100 - after.dimming)
        }
    }

    private fun nightLevel(now: NightSound, change: SettingChange): NightSound = when (change.adjustment) {
        Adjustment.ON -> if (now == NightSound.OFF) NightSound.LIGHT else now
        Adjustment.OFF -> NightSound.OFF
        Adjustment.INCREASE -> NightSound.entries[minOf(now.ordinal + 1, NightSound.entries.lastIndex)]
        Adjustment.DECREASE -> NightSound.entries[maxOf(now.ordinal - 1, 0)]
        Adjustment.SET -> NightSound.entries.firstOrNull { it.name.equals(change.value?.trim(), ignoreCase = true) } ?: NightSound.LIGHT
    }

    override suspend fun watchlist(action: WatchlistAction): JsonElement {
        val library = parts.library
        val profile = library.profiles.current.id
        return when (action) {
            WatchlistAction.Show -> {
                require(Permission.READ)
                buildJsonObject { put("watchlist", JsonArray(library.watchlists.list(profile).map { JsonPrimitive(it.title.title) })) }
            }
            is WatchlistAction.Add -> {
                require(Permission.MANAGE)
                val name = action.title ?: playingTitle() ?: fail(ToolFailure.INVALID_ARGUMENTS, "Say which title to add")
                val title = findTitle(name) ?: fail(ToolFailure.NOT_FOUND, "No film or series called $name was found")
                val added = try {
                    library.addToWatchlist(title.id)
                } catch (e: TitleSourceException) {
                    fail(ToolFailure.UNAVAILABLE, e.message.orEmpty())
                }
                buildJsonObject {
                    put("title", title.title)
                    put("added", added)
                }
            }
            is WatchlistAction.Remove -> {
                require(Permission.MANAGE)
                val name = action.title ?: playingTitle() ?: fail(ToolFailure.INVALID_ARGUMENTS, "Say which title to remove")
                val item = library.watchlists.list(profile).firstOrNull { sameName(it.title.title, name) }
                    ?: fail(ToolFailure.NOT_FOUND, "$name is not on the watchlist")
                buildJsonObject {
                    put("title", item.title.title)
                    put("removed", library.watchlists.remove(profile, item.title.id))
                }
            }
        }
    }

    override suspend fun smartHome(action: SmartHomeAction): JsonElement {
        require(Permission.POWER)
        val home = parts.home
        return try {
            when (action) {
                is SmartHomeAction.Scene -> {
                    val scene = home.scenes().bestMatch(action.name) { it.name } ?: fail(ToolFailure.NOT_FOUND, "There is no scene called ${action.name}")
                    home.activate(scene.id)
                    buildJsonObject { put("scene", scene.name) }
                }
                is SmartHomeAction.Switch -> {
                    val device = home.devices().bestMatch(action.device) { it.name } ?: fail(ToolFailure.NOT_FOUND, "There is no light or switch called ${action.device}")
                    home.switch(device.id, action.on)
                    buildJsonObject {
                        put("device", device.name)
                        put("on", action.on)
                    }
                }
                is SmartHomeAction.Level -> {
                    val device = home.devices().bestMatch(action.device) { it.name } ?: fail(ToolFailure.NOT_FOUND, "There is no light or fan called ${action.device}")
                    home.level(device.id, action.percent.coerceIn(0, 100))
                    buildJsonObject {
                        put("device", device.name)
                        put("percent", action.percent.coerceIn(0, 100))
                    }
                }
            }
        } catch (e: HomeAssistantException) {
            fail(ToolFailure.UNAVAILABLE, "Home Assistant: ${e.message}")
        }
    }

    override suspend fun screenContext(question: String?): JsonElement {
        require(Permission.READ)
        val playing = runtime.media.current()
        val front = CathodeAccessibilityService.foregroundApp.value
        val words = parts.device.visibleText()
        return buildJsonObject {
            front?.let { packageName -> put("app", runtime.apps.apps.value.firstOrNull { it.packageName == packageName }?.label ?: packageName) }
            playing?.let {
                put("playingTitle", it.title)
                it.artist?.let { artist -> put("playingArtist", artist) }
                put("playing", it.playing)
                put("positionSeconds", it.positionMs / 1000)
                it.durationMs?.let { length -> put("lengthSeconds", length / 1000) }
                put("playingIn", it.app)
            }
            put("textOnScreen", buildJsonArray { words.forEach { add(JsonPrimitive(it)) } })
        }
    }

    override suspend fun runRoutine(name: String): JsonElement {
        require(Permission.POWER)
        val routine = parts.routines.routines.value.bestMatch(name) { it.name } ?: fail(ToolFailure.NOT_FOUND, "There is no routine called $name")
        if (!parts.engine.start(routine)) fail(ToolFailure.UNAVAILABLE, "${routine.name} is already running")
        return buildJsonObject { put("started", routine.name) }
    }

    override suspend fun agentTask(goal: String, app: String?): JsonElement {
        require(Permission.NAVIGATE)
        require(Permission.TEXT)
        if (!parts.device.ready) fail(ToolFailure.UNAVAILABLE, "The TV's accessibility service is off, so it cannot work apps for you")
        app?.let {
            openApp(it)
            delay(APP_START_MS)
        }
        val run = parts.agent().run(goal)
        return buildJsonObject {
            put("succeeded", run.succeeded)
            put("summary", run.summary)
            put("app", run.packageName)
        }
    }

    private suspend fun caller(): Caller = coroutineContext[Speaker]?.caller ?: ROOM

    private suspend fun require(permission: Permission) {
        val caller = caller()
        if (!caller.role.allows(permission)) fail(ToolFailure.NOT_ALLOWED, "A ${caller.role.name.lowercase()} remote cannot do that")
    }

    private suspend fun send(command: Command) {
        val reply = runtime.handler.handle(caller(), command)
        if (reply is Reply.Error) fail(failureOf(reply.code), reply.message)
    }

    private suspend fun sendOk(command: Command): Boolean {
        send(command)
        return true
    }

    private fun findApp(name: String): AppEntry? {
        val apps = runtime.apps.apps.value.filter { it.packageName != runtime.ownPackage }
        apps.bestMatch(name) { it.label }?.let { return it }
        val adapter = runtime.catalogue.adapters.firstOrNull { adapter ->
            adapter.voiceAliases.any { sameName(it, name) } && apps.any { it.packageName in adapter.packages }
        } ?: return null
        return apps.first { it.packageName in adapter.packages }
    }

    private fun appAdapter(name: String): AppAdapter? {
        val installed = runtime.apps.apps.value.map { it.packageName }.toSet()
        return runtime.catalogue.adapters
            .filter { adapter -> adapter.packages.any { it in installed } }
            .firstOrNull { adapter -> sameName(adapter.name, name) || adapter.voiceAliases.any { sameName(it, name) } }
    }

    /** Opens [query] in the named app's own search, or the app itself when it has no search link. */
    private suspend fun searchInApp(service: String, query: String): JsonElement {
        val adapter = appAdapter(service)
        val link = adapter?.searchIntent(query)
        if (adapter == null || link == null) {
            openApp(service)
            return buildJsonObject {
                put("opened", service)
                put("note", "$service has no search link, so it opened on its home screen; type the search with type_text")
            }
        }
        if (youTubeTvUrl(link.uri) != null && runtime.settings.current().youtube == YouTubeRoute.TV_PAGE) {
            send(Command.Open(link.uri))
        } else {
            require(Permission.LAUNCH)
            val packageName = link.targetPackage ?: adapter.packages.first { pkg -> runtime.apps.apps.value.any { it.packageName == pkg } }
            val intent = Intent(link.action, link.uri.toUri()).setPackage(packageName)
            val opened = withContext(Dispatchers.Main) { runtime.displays.launchOnTv(intent) }
            if (!opened) fail(ToolFailure.FAILED, "${adapter.name} would not open its search")
        }
        return buildJsonObject {
            put("searchingIn", adapter.name)
            put("query", query)
        }
    }

    private suspend fun ownCopy(title: String): SearchResult.Media? =
        parts.library.search.search(title).results
            .filterIsInstance<SearchResult.Media>()
            .firstOrNull { closeEnough(it.media.title, title) }

    private suspend fun findTitle(name: String): TitleSummary? = try {
        parts.library.titles.search(name).titles.firstOrNull()
    } catch (_: TitleSourceException) {
        null
    }

    private suspend fun streamingAppFor(title: TitleSummary): AppAdapter? {
        val providers = try {
            parts.library.titles.watchProviders(title.id).providers
        } catch (_: TitleSourceException) {
            return null
        }
        return providers.firstNotNullOfOrNull { provider -> appAdapter(provider.name) }
    }

    private fun playingTitle(): String? = runtime.media.current()?.title?.takeIf { it.isNotBlank() }

    private fun describe(result: SearchResult): JsonElement = buildJsonObject {
        when (result) {
            is SearchResult.Title -> {
                put("type", "title")
                put("title", result.title.title)
                result.title.year?.let { put("year", it) }
                result.title.overview?.let { put("overview", it.take(OVERVIEW_CHARS)) }
            }
            is SearchResult.Media -> {
                put("type", "own copy")
                put("title", result.media.title)
            }
            else -> {
                put("type", result::class.simpleName.orEmpty().lowercase())
                put("title", result.label)
            }
        }
    }

    private fun percent(change: SettingChange): Int =
        change.value?.filter(Char::isDigit)?.toIntOrNull()?.coerceIn(0, 100) ?: fail(ToolFailure.INVALID_ARGUMENTS, "Give a percentage")

    private fun keyFor(direction: Direction): RemoteKey = when (direction) {
        Direction.UP -> RemoteKey.DPAD_UP
        Direction.DOWN -> RemoteKey.DPAD_DOWN
        Direction.LEFT -> RemoteKey.DPAD_LEFT
        Direction.RIGHT -> RemoteKey.DPAD_RIGHT
    }

    private fun failureOf(code: ErrorCode): ToolFailure = when (code) {
        ErrorCode.FORBIDDEN -> ToolFailure.NOT_ALLOWED
        ErrorCode.NOT_FOUND -> ToolFailure.NOT_FOUND
        ErrorCode.UNAVAILABLE -> ToolFailure.UNAVAILABLE
        ErrorCode.BAD_REQUEST -> ToolFailure.INVALID_ARGUMENTS
    }

    private companion object {
        const val MAX_MOVES = 20
        const val KEYS_PER_SCROLL = 4
        const val NIGHT_LIGHT_ON = 60
        const val STEP = 20
        const val APP_START_MS = 2_500L
        const val OVERVIEW_CHARS = 240
        val SKIP_LABELS = listOf("skip intro", "skip recap", "skip ad", "skip ads", "skip credits")
    }
}

private fun fail(failure: ToolFailure, message: String): Nothing = throw ToolException(failure, message)

private fun normalise(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

internal fun sameName(a: String, b: String): Boolean = normalise(a) == normalise(b)

/** "Big Film" matches "Big.Film.2024.1080p"; two letters are not enough to match anything. */
private fun closeEnough(found: String, wanted: String): Boolean {
    val want = normalise(wanted)
    return want.length >= 3 && normalise(found).contains(want)
}

/** The exact name first, then a name that starts with it, then one that contains it. */
internal fun <T> List<T>.bestMatch(name: String, nameOf: (T) -> String): T? {
    val wanted = normalise(name)
    if (wanted.isEmpty()) return null
    return firstOrNull { normalise(nameOf(it)) == wanted }
        ?: firstOrNull { normalise(nameOf(it)).startsWith(wanted) }
        ?: firstOrNull { wanted.length >= 3 && normalise(nameOf(it)).contains(wanted) }
}
