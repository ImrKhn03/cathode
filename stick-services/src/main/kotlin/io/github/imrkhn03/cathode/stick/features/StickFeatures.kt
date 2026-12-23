package io.github.imrkhn03.cathode.stick.features

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.util.Log
import io.github.imrkhn03.cathode.adapters.AppPage
import io.github.imrkhn03.cathode.adapters.AppUpdate
import io.github.imrkhn03.cathode.adapters.CollectionView
import io.github.imrkhn03.cathode.adapters.StoreFeature
import io.github.imrkhn03.cathode.adapters.StoreSearch
import io.github.imrkhn03.cathode.adapters.appPage
import io.github.imrkhn03.cathode.adapters.searchStore
import io.github.imrkhn03.cathode.adapters.storeCollections
import io.github.imrkhn03.cathode.adapters.storeUpdates
import io.github.imrkhn03.cathode.adapters.UserLayoutStore
import io.github.imrkhn03.cathode.automation.AttentionTracker
import io.github.imrkhn03.cathode.automation.CalendarNudges
import io.github.imrkhn03.cathode.automation.IdleLadder
import io.github.imrkhn03.cathode.automation.IdleSettings
import io.github.imrkhn03.cathode.automation.JsonFeedScoreSource
import io.github.imrkhn03.cathode.automation.PhoneAware
import io.github.imrkhn03.cathode.automation.PhoneFeature
import io.github.imrkhn03.cathode.automation.RoutineEngine
import io.github.imrkhn03.cathode.automation.RoutineStore
import io.github.imrkhn03.cathode.automation.RoutinesFeature
import io.github.imrkhn03.cathode.automation.ScoreWatcher
import io.github.imrkhn03.cathode.automation.SleepTimer
import io.github.imrkhn03.cathode.automation.Stored
import io.github.imrkhn03.cathode.automation.Sunrise
import io.github.imrkhn03.cathode.automation.SunriseAlarm
import io.github.imrkhn03.cathode.automation.TickerFeature
import io.github.imrkhn03.cathode.automation.TickerSettings
import io.github.imrkhn03.cathode.automation.ToastQueue
import io.github.imrkhn03.cathode.automation.WallClock
import io.github.imrkhn03.cathode.automation.phoneSettings
import io.github.imrkhn03.cathode.automation.validated
import io.github.imrkhn03.cathode.library.LrcLib
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.protocol.AppCategory
import io.github.imrkhn03.cathode.putio.PUTIO_API
import io.github.imrkhn03.cathode.putio.PutIo
import io.github.imrkhn03.cathode.putio.PutIoClient
import io.github.imrkhn03.cathode.putio.PutIoException
import io.github.imrkhn03.cathode.putio.PutIoFeature
import io.github.imrkhn03.cathode.putio.PutIoLogin
import io.github.imrkhn03.cathode.smarthome.DoorbellEvent
import io.github.imrkhn03.cathode.smarthome.HomeFeature
import io.github.imrkhn03.cathode.smarthome.HomeSettingsStore
import io.github.imrkhn03.cathode.social.ChannelGuide
import io.github.imrkhn03.cathode.social.ChannelSource
import io.github.imrkhn03.cathode.social.LiveFeature
import io.github.imrkhn03.cathode.social.ParsedPlaylist
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.camera.CameraFeature
import io.github.imrkhn03.cathode.stick.camera.CameraWatch
import io.github.imrkhn03.cathode.stick.core.AmbientSettings
import io.github.imrkhn03.cathode.stick.core.KeyName
import io.github.imrkhn03.cathode.stick.core.albumAddressAllowed
import io.github.imrkhn03.cathode.stick.core.validated as ambientValidated
import io.github.imrkhn03.cathode.stick.desk.DeskSwitcher
import io.github.imrkhn03.cathode.stick.listen.Karaoke
import io.github.imrkhn03.cathode.stick.listen.ListenFeature
import io.github.imrkhn03.cathode.stick.listen.LiveCaptions
import io.github.imrkhn03.cathode.stick.listen.PrivateListening
import io.github.imrkhn03.cathode.stick.media.LocalMediaFinder
import io.github.imrkhn03.cathode.stick.store.StickInstalledApps
import io.github.imrkhn03.cathode.stick.store.StickInstaller
import io.github.imrkhn03.cathode.stick.travel.TravelWatch
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer

/**
 * A debug build can be pointed at a stand-in put.io on the home network, to try put.io without an account.
 * A release build always talks to put.io itself.
 */
/** A debug build can be pointed at a stand-in service on the home network by a file only adb can write. */
internal fun debugBase(context: Context, name: String, real: String): String {
    if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return real
    val override = File(context.filesDir, name).takeIf { it.isFile }?.readText()?.trim() ?: return real
    return override.takeIf { albumAddressAllowed(it) } ?: real
}

private fun putIoBase(context: Context): String = debugBase(context, "putio-base", PUTIO_API)

private const val LRCLIB = "https://lrclib.net"

/** IPTV lists name HLS streams by their .m3u8 ending; anything else the player works out for itself. */
private fun liveMime(url: String): String? = if (url.substringBefore('?').endsWith(".m3u8", ignoreCase = true)) "application/x-mpegURL" else null

/** Every feature beyond the basic remote, built once and run for as long as the stick runs. */
class StickFeatures internal constructor(context: Context, private val runtime: StickRuntime) {
    private val blobs = Blobs(File(context.filesDir, "features"))
    private val clock = WallClock { System.currentTimeMillis() }
    internal val net = Net()

    val keys = Keys(blobs.own("keys"))

    private val actions = StickActions(context, runtime) { name -> activateScene(name) }

    val toasts = ToastQueue(clock, runtime.scope, playing = { runtime.media.nowPlaying.value?.playing == true })
    val attention = AttentionTracker(clock)
    val resumes = Resumes(blobs.own("resume"), clock)
    val ambientSettings = Stored(blobs.shared("ambient"), AmbientSettings.serializer(), AmbientSettings()) { it.ambientValidated() }

    /** Set by the built-in player while it plays sound with no picture. */
    val playerListening = MutableStateFlow(false)
    val idleSettings = Stored(blobs.shared("idle"), IdleSettings.serializer(), IdleSettings()) { it.validated() }
    val idle = IdleLadder(attention, idleSettings.value, clock)
    val sleep = SleepTimer(actions, clock, runtime.scope)
    val routines = RoutineStore(blobs.own("routines"))
    val engine = RoutineEngine(routines, actions, toasts, attention, clock, runtime.scope)
    val sunriseAlarm = Stored(blobs.shared("sunrise"), SunriseAlarm.serializer().nullable, null) { it?.validated() }
    private val sunrise = Sunrise(sunriseAlarm.value, actions, clock)
    val tickerSettings = Stored(blobs.shared("ticker"), TickerSettings.serializer(), TickerSettings()) { it.validated() }
    val scores = ScoreWatcher(
        source = JsonFeedScoreSource(url = { tickerSettings.value.value.feedUrl }) { url -> net.text(url, MAX_FEED_BYTES) },
        settings = tickerSettings.value,
        toasts = toasts,
        clock = clock,
    )

    val putIo = PutIo(
        client = PutIoClient({ net.client }, { keys[KeyName.PUTIO_TOKEN] }, putIoBase(context)),
        login = object : PutIoLogin {
            override val token get() = keys[KeyName.PUTIO_TOKEN]
            override val appId get() = keys[KeyName.PUTIO_APP_ID]

            override fun keep(token: String) {
                keys.set(KeyName.PUTIO_TOKEN, token)?.let { throw PutIoException(PutIoException.Reason.NOT_FOUND, it) }
            }

            override fun forget() {
                keys.clear(KeyName.PUTIO_TOKEN)
            }
        },
        screen = { runtime.device.playOnTv(it.url, it.mime, it.title, it.key, it.startMs) },
        scope = runtime.scope,
        clientName = "Cathode TV",
    )

    /** Where the player got to with [key], kept here and, for put.io files, at put.io too. */
    suspend fun watched(key: String, positionMs: Long, durationMs: Long?) {
        resumes.note(key, positionMs, durationMs)
        putIo.noteProgress(key, positionMs, durationMs)
    }

    val media = LocalMediaFinder(context)

    val guide = ChannelGuide(blobs.own("channels")) { channel ->
        when (channel.source) {
            ChannelSource.YOUTUBE -> runtime.device.open(channel.url, null, channel.name)
            ChannelSource.PLAYLIST -> runtime.device.playOnTv(channel.url, liveMime(channel.url), channel.name, "live:${channel.number}", null)
        }
    }

    /** The address the channel list was last read from, so it can be read again for changes. */
    val playlistAddress = Stored(blobs.own("playlist-address"), String.serializer().nullable, null)

    /** Reads an M3U channel list from [address] and makes it the TV's channels. Throws [IOException] when it cannot be read. */
    suspend fun importPlaylist(address: String): ParsedPlaylist {
        val parsed = guide.importPlaylist(net.text(address.trim(), MAX_PLAYLIST_BYTES, homeHttp = true))
        if (parsed.entries.isNotEmpty()) playlistAddress.set(address.trim())
        return parsed
    }

    val settingsPages = SettingsDirectory()

    val library = stickLibrary(
        LibraryParts(
            runtime = runtime,
            blobs = blobs,
            keys = keys,
            net = net,
            putIo = putIo,
            guide = guide,
            media = media,
            settingsPages = settingsPages,
            backedUp = mapOf(
                "ambient" to blobs.shared("ambient"),
                "idle" to blobs.shared("idle"),
                "sunrise" to blobs.shared("sunrise"),
                "ticker" to blobs.shared("ticker"),
                "phone" to blobs.shared("phone"),
            ),
        ),
    )

    val homeSettings = HomeSettingsStore(blobs.own("home"))
    val home = stickHome(context, runtime, homeSettings, net, runtime.scope)

    /** The doorbell camera as it is now; null when there is no picture to show. */
    suspend fun doorbellPicture(event: DoorbellEvent): Bitmap? = doorbellPicture(net, event)

    val voice = StickVoice(
        VoiceParts(context, runtime, keys, { net.client }, blobs.shared("voice"), library, home, routines, engine, sleep, blobs.own("wake"), runtime.system.sensors),
    )

    val camera = CameraWatch(context, runtime, blobs.own("camera"), net, toasts, runtime.system.sensors)

    private val phoneChoices = phoneSettings(blobs.shared("phone"))
    private val phoneAware = PhoneAware(actions, toasts, clock, phoneChoices.value) { runtime.media.current()?.playing == true }
    private val nudges = CalendarNudges(toasts, clock, phoneChoices.value)

    val travel = TravelWatch(context, runtime, blobs.own("travel"), toasts)
    val desk = DeskSwitcher(context, runtime, actions, toasts, blobs.own("desk"))

    val web = StickWeb(context, runtime, library, net, blobs.own("guest-passes")) { actions.reboot() }

    val privately = PrivateListening(context, runtime.capture, runtime.scope)
    val captions = LiveCaptions(context, runtime.capture) { voice.providers.stt }
    val karaoke = Karaoke(runtime.media, LrcLib(net.client, debugBase(context, "lrclib-base", LRCLIB)))
    internal val listen = ListenFeature(runtime, privately, captions, karaoke)

    private val installedApps = StickInstalledApps(context, runtime)
    private val installer = StickInstaller(context, runtime)

    suspend fun storeCollections(): List<CollectionView> = runtime.catalogue.storeCollections(installedApps.installedApps())

    suspend fun storeSearch(query: String): StoreSearch = runtime.catalogue.searchStore(query, installedApps.installedApps())

    suspend fun storeUpdates(): List<AppUpdate> = runtime.catalogue.storeUpdates(installedApps.installedApps())

    suspend fun storePage(packageName: String): AppPage? = runtime.catalogue.appPage(packageName, installedApps.installedApps())

    /** Opens a Play app's page on the TV, or downloads and installs a catalogue APK; false when that failed. */
    suspend fun install(page: AppPage): Boolean = installer.install(page.summary.packageName, page.update?.install ?: page.install)

    val all: List<Feature> = library.features + voice.features +
        socialFeatures(SocialParts(runtime, library, scores, net) { voice.providers.llm }) + listOf(
        web.feature,
        LauncherFeature(runtime),
        runtime.shell.feature,
        PhoneAssistantFeature(runtime.assistant),
        listen,
        CameraFeature(camera, { runtime.system.sensors.value }, runtime.system::setSensors),
        PhoneFeature(phoneChoices, phoneAware, nudges),
        ModesFeature(desk, travel),
        HomeFeature(home, homeSettings),
        KeysFeature(keys),
        PutIoFeature(putIo),
        LiveFeature(guide),
        StoreFeature(
            catalogue = { runtime.catalogue },
            installedApps = installedApps,
            installer = installer,
            layouts = UserLayoutStore(blobs.own("tabs")),
        ),
        RoutinesFeature(routines, engine, sleep, idleSettings, clock),
        TickerFeature(tickerSettings, scores, toasts),
    )

    /** Runs every loop. One that fails is logged and started again a little later, without taking the others down. */
    suspend fun run() = coroutineScope {
        keep("idle") { idle.run() }
        keep("focus-ring", Dispatchers.Default) { runtime.focus.run() }
        keep("sunrise") { sunrise.run() }
        keep("scores") { scores.run() }
        keep("routines") { engine.run() }
        keep("playing") { followPlaying() }
        keep("home", Dispatchers.Default) { home.run() }
        keep("voice") { voice.run() }
        keep("web", Dispatchers.Default) { web.serve() }
        keep("shell", Dispatchers.Default) { runtime.shell.run() }
        keep("phone-assistant", Dispatchers.Default) { runtime.assistant.run() }
        keep("caught-links", Dispatchers.Default) { runtime.caughtLinks.run() }
        keep("listen") { listen.run() }
        keep("camera", Dispatchers.Default) { camera.run() }
        keep("calendar") { nudges.run() }
        keep("tv-calendar") { followOwnCalendar(runtime, nudges, phoneChoices.value) }
        keep("presence") { followPresence(runtime, engine, actions, phoneChoices.value) }
        keep("travel") { travel.run() }
        keep("home-feed", Dispatchers.Default) { feedHome(home, runtime, toasts) }
        keep("putio") { keys.state.map { it[KeyName.PUTIO_TOKEN] }.distinctUntilChanged().collect { putIo.refresh() } }
    }

    private suspend fun followPlaying() {
        combine(runtime.media.nowPlaying, playerListening, runtime.apps.apps) { playing, ownAudio, apps ->
            Triple(playing, ownAudio, apps)
        }.collect { (playing, ownAudio, apps) ->
            val app = playing?.app
            val listening = when (app) {
                null -> false
                runtime.ownPackage -> ownAudio
                else -> apps.firstOrNull { it.packageName == app }?.category == AppCategory.MUSIC
            }
            attention.setPlaying(playing?.playing == true, listening)
            engine.onNowPlaying(playing)
            library.observe(playing)
        }
    }

    /**
     * Keeps [loop] running. Loops start on the main thread, which Android's speech recogniser needs; ones
     * that only talk to the network or crunch numbers pass [Dispatchers.Default] so they never wait on the screen.
     */
    private fun kotlinx.coroutines.CoroutineScope.keep(name: String, context: CoroutineContext = EmptyCoroutineContext, loop: suspend () -> Unit) = launch(context) {
        while (true) {
            try {
                loop()
                return@launch
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "The $name loop stopped; starting it again", e)
                delay(RESTART_MS)
            }
        }
    }

    private companion object {
        const val TAG = "Cathode"
        const val MAX_FEED_BYTES = 512 * 1024
        const val MAX_PLAYLIST_BYTES = 4_000_000
        const val RESTART_MS = 30_000L
    }

    /** A routine's "set the scene" step, by the scene's name in Home Assistant. */
    private suspend fun activateScene(name: String): Boolean = try {
        val scene = home.scenes().firstOrNull { it.name.equals(name, ignoreCase = true) }
        scene?.let { home.activate(it.id) } != null
    } catch (_: io.github.imrkhn03.cathode.smarthome.HomeAssistantException) {
        false
    }
}
