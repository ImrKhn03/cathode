package io.github.imrkhn03.cathode.stick

import io.github.imrkhn03.cathode.stick.core.volumeMove
import io.github.imrkhn03.cathode.stick.core.VolumeMove
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import androidx.core.graphics.scale
import androidx.core.net.toUri
import io.github.imrkhn03.cathode.library.TitleId
import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.protocol.AppEntry
import io.github.imrkhn03.cathode.protocol.EditAction
import io.github.imrkhn03.cathode.protocol.Event
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.protocol.PowerAction
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.protocol.Reply
import io.github.imrkhn03.cathode.protocol.StickMode
import io.github.imrkhn03.cathode.protocol.StickStatus
import io.github.imrkhn03.cathode.putio.PutIoException
import io.github.imrkhn03.cathode.putio.putIoFileOf
import io.github.imrkhn03.cathode.stick.core.PUTIO_PACKAGE
import io.github.imrkhn03.cathode.stick.core.StickDevice
import io.github.imrkhn03.cathode.stick.core.YOUTUBE_PACKAGE
import io.github.imrkhn03.cathode.stick.core.youTubeTvUrl
import io.github.imrkhn03.cathode.stick.input.CathodeAccessibilityService
import io.github.imrkhn03.cathode.stick.input.CathodeIme
import io.github.imrkhn03.cathode.stick.media.MediaRef
import io.github.imrkhn03.cathode.stick.media.PlayerIntents
import io.github.imrkhn03.cathode.stick.overlay.VolumeLevel
import io.github.imrkhn03.cathode.voice.PlayRequest
import io.github.imrkhn03.cathode.voice.ToolException
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.combine

class AndroidStickDevice(private val context: Context, private val runtime: StickRuntime) : StickDevice {
    private var lastHomeAt = 0L
    private val audio = context.getSystemService(AudioManager::class.java)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    @Volatile
    private var prefs: StickPrefs? = null

    override val textFields: Flow<Event.TextField>
        get() = combine(CathodeIme.field, runtime.input.pageField) { system, page -> page?.takeUnless { system.focused } ?: system }

    override val statusChanges: Flow<Unit> get() = changes

    init {
        val filter = IntentFilter().apply {
            addAction(VOLUME_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                changes.tryEmit(Unit)
            }
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        runtime.scope.launch {
            runtime.settings.current()
            runtime.settings.prefs.collect {
                prefs = it
                changes.tryEmit(Unit)
            }
        }
        runtime.scope.launch {
            CathodeAccessibilityService.foregroundApp.collect { changes.tryEmit(Unit) }
        }
    }

    override suspend fun key(key: RemoteKey, long: Boolean): Boolean {
        val arrivedAt = SystemClock.elapsedRealtime()
        if (key == RemoteKey.OK && !long && answerOverlay()) return true
        runtime.focus.keyPressed()
        return withContext(Dispatchers.Main) { press(key, long, arrivedAt) }
    }

    /** OK goes to a doorbell pop-up or a toast that offers something before it reaches the app below. */
    private suspend fun answerOverlay(): Boolean {
        if (runtime.features.home.dismissDoorbell()) return true
        val action = runtime.features.toasts.confirm() ?: return false
        runtime.handler.handle(ON_SCREEN, action.command)
        return true
    }

    private fun press(key: RemoteKey, long: Boolean, arrivedAt: Long): Boolean =
        if (runtime.ambient.wakeFor(key)) true else when (key) {
            RemoteKey.HOME -> if (long) runtime.panels.quickPanel() else home(arrivedAt)
            RemoteKey.OK -> if (long) menu() else runtime.input.press(key, runtime.displays.targetDisplayId())
            RemoteKey.MENU -> menu()
            RemoteKey.RECENTS -> runtime.panels.switcher()
            RemoteKey.VOLUME_UP -> volume(AudioManager.ADJUST_RAISE)
            RemoteKey.VOLUME_DOWN -> volume(AudioManager.ADJUST_LOWER)
            RemoteKey.MUTE -> volume(AudioManager.ADJUST_TOGGLE_MUTE)
            RemoteKey.PLAY_PAUSE -> runtime.media.playPause() || mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            RemoteKey.REWIND -> runtime.media.seekBy(-SEEK_STEP_MS) || mediaKey(KeyEvent.KEYCODE_MEDIA_REWIND)
            RemoteKey.FAST_FORWARD -> runtime.media.seekBy(SEEK_STEP_MS) || mediaKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
            RemoteKey.NEXT -> runtime.media.next() || mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
            RemoteKey.PREVIOUS -> runtime.media.previous() || mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            RemoteKey.CHANNEL_UP -> mediaKey(KeyEvent.KEYCODE_CHANNEL_UP)
            RemoteKey.CHANNEL_DOWN -> mediaKey(KeyEvent.KEYCODE_CHANNEL_DOWN)
            else -> runtime.input.press(key, runtime.displays.targetDisplayId()) || digit(key)
        }

    private fun home(arrivedAt: Long): Boolean {
        runtime.recents.capture()
        val second = arrivedAt - lastHomeAt < DOUBLE_PRESS_MS
        lastHomeAt = if (second) 0 else arrivedAt
        if (second) return runtime.panels.switcher()
        runtime.launcher.home()
        return runtime.displays.showLauncher()
    }

    private fun menu(): Boolean = when {
        runtime.pointer.cursor.value != null -> runtime.pointer.click(long = true)
        else -> runtime.launcher.raise(LauncherEvent.MENU) || runtime.panels.switcher()
    }

    override suspend fun text(text: String): Boolean = withContext(Dispatchers.Main) { runtime.input.type(text) }

    override suspend fun edit(action: EditAction): Boolean = withContext(Dispatchers.Main) { runtime.input.edit(action) }

    override suspend fun launch(packageName: String): Boolean {
        val tvPage = packageName == YOUTUBE_PACKAGE && runtime.settings.current().youtube == YouTubeRoute.TV_PAGE
        val started = withContext(Dispatchers.Main) {
            if (tvPage && openWeb(null)) return@withContext true
            val ownPutIo = runtime.activities.putIo?.takeIf { packageName == PUTIO_PACKAGE }
            if (ownPutIo != null) return@withContext runtime.displays.launchOnTv(Intent(context, ownPutIo))
            val intent = runtime.apps.launchIntent(packageName) ?: return@withContext false
            runtime.displays.launchOnTv(intent)
        }
        if (started) runtime.shelf.update { it.launched(packageName) }
        return started
    }

    override suspend fun power(action: PowerAction): Boolean = withContext(Dispatchers.Main) {
        when (action) {
            PowerAction.STANDBY -> runtime.power.standby()
            PowerAction.WAKE -> wake()
            PowerAction.TOGGLE -> if (runtime.power.screenOn) runtime.power.standby() else wake()
        }
    }

    override suspend fun apps(): List<AppEntry> = runtime.apps.apps.value

    override suspend fun iconPngBase64(packageName: String): String? =
        withContext(Dispatchers.IO) { runtime.apps.iconPngBase64(packageName) }

    override fun status(role: DeviceRole): StickStatus {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val tenths = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        return StickStatus(
            id = prefs?.id.orEmpty(),
            name = prefs?.name ?: Build.MODEL,
            mode = if (runtime.power.screenOn) StickMode.TV else StickMode.STANDBY,
            screenOn = runtime.power.screenOn,
            volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC),
            volumeMax = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
            muted = audio.isStreamMute(AudioManager.STREAM_MUSIC),
            currentApp = CathodeAccessibilityService.foregroundApp.value,
            batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else null,
            batteryCelsius = tenths.takeIf { it != Int.MIN_VALUE }?.let { it / 10f },
            wifiRssi = wifiRssi(),
            role = role.name,
        )
    }

    private fun wake(): Boolean {
        val woke = runtime.power.wake()
        runtime.displays.showLauncher()
        return woke
    }

    private fun volume(direction: Int): Boolean {
        val sound = runtime.system.nightSound
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val move = when (direction) {
            AudioManager.ADJUST_RAISE, AudioManager.ADJUST_LOWER -> volumeMove(
                up = direction == AudioManager.ADJUST_RAISE,
                level = audio.getStreamVolume(AudioManager.STREAM_MUSIC),
                max = max,
                muted = audio.isStreamMute(AudioManager.STREAM_MUSIC),
                boost = sound.boost.value,
            )
            else -> VolumeMove.Stream
        }
        val boost = when (move) {
            is VolumeMove.Boost -> move.to.also(sound::setBoost)
            VolumeMove.Stream -> sound.boost.value.also { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0) }
        }
        runtime.osd.showVolume(
            VolumeLevel(
                level = audio.getStreamVolume(AudioManager.STREAM_MUSIC),
                max = max,
                muted = audio.isStreamMute(AudioManager.STREAM_MUSIC),
                boostDb = boost.gainDb.toInt(),
            ),
        )
        return true
    }

    private fun digit(key: RemoteKey): Boolean {
        val number = key.name.removePrefix("NUM_").toIntOrNull() ?: return false
        return runtime.input.type(number.toString())
    }

    override val nowPlaying: Flow<NowPlaying?> get() = runtime.media.nowPlaying

    override fun currentNowPlaying(): NowPlaying? = runtime.media.nowPlaying.value

    override suspend fun artwork(): Reply.Art? = withContext(Dispatchers.Main) { runtime.media.artwork() }

    override suspend fun seek(positionMs: Long): Boolean = withContext(Dispatchers.Main) { runtime.media.seekTo(positionMs) }

    override suspend fun seekBy(deltaMs: Long): Boolean = withContext(Dispatchers.Main) { runtime.media.seekBy(deltaMs) }

    override suspend fun speed(rate: Float): Boolean = withContext(Dispatchers.Main) { runtime.media.setSpeed(rate) }

    override suspend fun pointer(dx: Float, dy: Float): Boolean = withContext(Dispatchers.Main) { runtime.pointer.move(dx, dy) }

    override suspend fun click(long: Boolean): Boolean = withContext(Dispatchers.Main) { runtime.pointer.click(long) }

    override suspend fun scroll(dx: Float, dy: Float): Boolean = withContext(Dispatchers.Main) { runtime.pointer.scroll(dx, dy) }

    override suspend fun tapAt(x: Float, y: Float, long: Boolean): Boolean =
        withContext(Dispatchers.Main) { runtime.pointer.tapAt(x, y, long) }

    override suspend fun swipeAt(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Int): Boolean =
        withContext(Dispatchers.Main) { runtime.pointer.swipeAt(x1, y1, x2, y2, durationMs) }

    override suspend fun preview(maxWidth: Int): Reply.Frame? {
        val service = CathodeAccessibilityService.instance ?: return null
        val shot = withContext(Dispatchers.Main) { service.screenshot(runtime.displays.targetDisplayId()) } ?: return null
        return withContext(Dispatchers.Default) {
            val width = minOf(maxWidth, shot.width)
            val height = shot.height * width / shot.width
            val sized = if (width == shot.width) shot else shot.scale(width, height)
            val jpeg = ByteArrayOutputStream().also { sized.compress(Bitmap.CompressFormat.JPEG, PREVIEW_QUALITY, it) }
            Reply.Frame(Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP), width, height)
        }
    }

    override suspend fun open(uri: String, mime: String?, title: String?): Boolean {
        putIoFileOf(uri)?.let { id ->
            return try {
                runtime.features.putIo.play(id)
                true
            } catch (_: PutIoException) {
                false
            }
        }
        TitleId.parse(uri.removePrefix(TITLE_SCHEME))?.takeIf { uri.startsWith(TITLE_SCHEME) }?.let { id ->
            val name = title ?: runtime.features.library.titles.runCatching { details(id).summary.title }.getOrNull() ?: return false
            return try {
                runtime.features.voice.tools.playTitle(PlayRequest(name))
                true
            } catch (_: ToolException) {
                false
            }
        }
        MediaRef.parse(uri)?.let { ref ->
            val found = runtime.features.media.resolve(ref) ?: return false
            return withContext(Dispatchers.Main) { openElsewhere(found.uri.toString(), found.mime, title ?: found.title) }
        }
        val tvPage = youTubeTvUrl(uri)?.takeIf { runtime.settings.current().youtube == YouTubeRoute.TV_PAGE }
        if (tvPage != null && withContext(Dispatchers.Main) { openWeb(tvPage) }) {
            runtime.shelf.update { it.launched(YOUTUBE_PACKAGE) }
            return true
        }
        return withContext(Dispatchers.Main) { openElsewhere(uri, mime, title) }
    }

    /** Plays [url] in the built-in player, resuming under [key] rather than the address. */
    suspend fun playOnTv(url: String, mime: String?, title: String, key: String, startMs: Long?): Boolean {
        val player = runtime.activities.player ?: return false
        val intent = Intent(context, player)
            .setDataAndType(url.toUri(), mime)
            .putExtra(Intent.EXTRA_TITLE, title)
            .putExtra(PlayerIntents.KEY, key)
        startMs?.let { intent.putExtra(PlayerIntents.START_MS, it) }
        return withContext(Dispatchers.Main) { runtime.displays.launchOnTv(intent) }
    }

    /** A null [url] brings the page back as it was left, the way an app resumes. */
    private fun openWeb(url: String?): Boolean {
        val web = runtime.activities.web ?: return false
        return runtime.displays.launchOnTv(Intent(context, web).setData(url?.toUri()))
    }

    private fun openElsewhere(uri: String, mime: String?, title: String?): Boolean {
        val target = uri.toUri()
        val player = runtime.activities.player
        val intent = when {
            player != null && mime != null && PLAYABLE.any(mime::startsWith) -> Intent(context, player)
                .setDataAndType(target, mime)
                .putExtra(Intent.EXTRA_TITLE, title)
            mime != null -> Intent(Intent.ACTION_VIEW).setDataAndType(target, mime)
            else -> Intent(Intent.ACTION_VIEW, target)
        }
        return runtime.displays.launchOnTv(intent)
    }

    private fun mediaKey(keyCode: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        return true
    }

    private fun wifiRssi(): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val strength = connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.signalStrength
        return strength?.takeIf { it != Int.MIN_VALUE }
    }

    private companion object {
        /** Whoever presses OK on a toast acts as a guest would, so the offer cannot do more than a guest could. */
        val ON_SCREEN = Caller(deviceId = "on-screen", name = "On-screen offer", role = DeviceRole.GUEST)
        const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        const val SEEK_STEP_MS = 10_000L
        const val DOUBLE_PRESS_MS = 400L
        const val PREVIEW_QUALITY = 60
        val PLAYABLE = listOf("video/", "audio/", "image/", "application/x-mpegurl", "application/vnd.apple.mpegurl", "application/dash+xml")
    }
}

/** A film or series from search or group pick, opened in whichever streaming app has it. */
private const val TITLE_SCHEME = "title:"
