package io.github.imrkhn03.cathode.stick.features

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.Settings
import io.github.imrkhn03.cathode.automation.Toast
import io.github.imrkhn03.cathode.automation.ToastPriority
import io.github.imrkhn03.cathode.automation.ToastQueue
import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.smarthome.CommandSink
import io.github.imrkhn03.cathode.smarthome.DoorbellEvent
import io.github.imrkhn03.cathode.smarthome.DoorbellSignal
import io.github.imrkhn03.cathode.smarthome.Frame
import io.github.imrkhn03.cathode.smarthome.FrameSource
import io.github.imrkhn03.cathode.smarthome.HomeSettingsStore
import io.github.imrkhn03.cathode.smarthome.PahoMqttLink
import io.github.imrkhn03.cathode.smarthome.SmartHome
import io.github.imrkhn03.cathode.smarthome.SocketUdpSender
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.input.CathodeAccessibilityService
import io.github.imrkhn03.cathode.stick.input.Grab
import io.github.imrkhn03.cathode.stick.media.edgePalette
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Home Assistant acts on the TV as a member of the household: it can steer and play, but not manage the TV. */
private val HOME_ASSISTANT = Caller(deviceId = "home-assistant", name = "Home Assistant", role = DeviceRole.HOUSEHOLD)

@SuppressLint("HardwareIds") // A stable name for this TV in Home Assistant, scoped to this app by Android.
internal fun stickId(context: Context): String =
    "cathode-" + (Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "tv")

internal fun stickHome(context: Context, runtime: StickRuntime, store: HomeSettingsStore, net: Net, scope: CoroutineScope): SmartHome = SmartHome(
    store = store,
    link = PahoMqttLink(),
    http = net.client,
    sink = CommandSink { command -> runtime.handler.handle(HOME_ASSISTANT, command) },
    udp = SocketUdpSender(),
    frames = ScreenFrames(scope) { runtime.displays.targetDisplayId() },
    stickId = stickId(context),
)

/** Tells the home hub what the TV is doing, and puts a doorbell ring on the screen. */
internal suspend fun feedHome(home: SmartHome, runtime: StickRuntime, toasts: ToastQueue) = coroutineScope {
    launch {
        runtime.media.nowPlaying.collect { playing ->
            home.onNowPlaying(playing)
            home.onArtworkColours(runtime.media.artBitmap()?.let(::edgePalette).orEmpty())
        }
    }
    launch { runtime.apps.apps.collect { home.onApps(it) } }
    launch {
        while (true) {
            home.onStatus(runtime.device.status(DeviceRole.HOUSEHOLD))
            delay(STATUS_EVERY_MS)
        }
    }
    launch {
        home.doorbellSignals.collect { signal ->
            if (signal is DoorbellSignal.Dismissed) toasts.dismiss(doorbellToast(signal.id))
            if (signal is DoorbellSignal.Rang && signal.event.snapshotUrl == null) {
                toasts.post(
                    Toast(
                        id = doorbellToast(signal.event.id),
                        title = signal.event.title,
                        body = "Press OK on the remote to dismiss",
                        priority = ToastPriority.URGENT,
                        durationMs = signal.event.dismissAfterMs,
                    ),
                )
            }
        }
    }
}

private fun doorbellToast(id: Long) = "doorbell:$id"

/**
 * The doorbell camera as it is now, for the pop-up in the corner. Null when the bell has no camera or the
 * camera does not answer; the pop-up then keeps the last picture it had.
 */
internal suspend fun doorbellPicture(net: Net, event: DoorbellEvent): Bitmap? {
    val url = event.snapshotUrl ?: return null
    val bytes = try {
        net.bytes(url, MAX_DOORBELL_BYTES, homeHttp = true)
    } catch (_: IOException) {
        return null
    }
    return withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
}

/**
 * The TV's picture for bias lighting, as small as the strip needs. Screenshots are slower than the strip
 * runs, so one is always being taken in the background and the strip gets the latest. A protected screen
 * gives none, and the lighting then turns to the artwork.
 */
internal class ScreenFrames(private val scope: CoroutineScope, private val display: () -> Int) : FrameSource {
    @Volatile
    private var latest: Frame? = null
    private var taking: Job? = null

    override suspend fun frame(): Frame? {
        if (taking?.isActive != true) taking = scope.launch { latest = next() }
        return latest
    }

    private suspend fun next(): Frame? {
        val service = CathodeAccessibilityService.instance ?: return null
        return when (val grab = service.smallScreenshot(display(), FRAME_WIDTH, FRAME_HEIGHT)) {
            is Grab.Pixels -> Frame(grab.argb, FRAME_WIDTH, FRAME_HEIGHT)
            Grab.Busy -> latest
            Grab.Unavailable -> null
        }
    }
}

private const val FRAME_WIDTH = 256
private const val FRAME_HEIGHT = 144
private const val MAX_DOORBELL_BYTES = 4 * 1024 * 1024
private const val STATUS_EVERY_MS = 30_000L
