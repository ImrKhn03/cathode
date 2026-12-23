package io.github.imrkhn03.cathode.stick.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.util.Log
import io.github.imrkhn03.cathode.automation.Toast
import io.github.imrkhn03.cathode.automation.ToastQueue
import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.PowerAction
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.features.Net
import io.github.imrkhn03.cathode.vision.CameraSettings
import io.github.imrkhn03.cathode.vision.DozeWatch
import io.github.imrkhn03.cathode.vision.armsCrossed
import io.github.imrkhn03.cathode.vision.CrossWatch
import io.github.imrkhn03.cathode.vision.GestureEvent
import io.github.imrkhn03.cathode.vision.GestureReader
import io.github.imrkhn03.cathode.vision.GestureState
import io.github.imrkhn03.cathode.vision.HandSample
import io.github.imrkhn03.cathode.vision.Person
import io.github.imrkhn03.cathode.vision.PresenceAction
import io.github.imrkhn03.cathode.vision.PresencePolicy
import io.github.imrkhn03.cathode.vision.RoomWatch
import io.github.imrkhn03.cathode.vision.SwipeDirection
import io.github.imrkhn03.cathode.vision.headRegion
import io.github.imrkhn03.cathode.vision.raisedHands
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale

data class CameraStatus(
    val running: Boolean = false,
    val people: Int = 0,
    val framesPerSecond: Float = 0f,
    val problem: String? = null,
)

/**
 * The camera features: hand gestures, pausing when the room empties and resuming on return, standby for an
 * empty room, waking when someone walks in, and pausing for someone who dozed off. Pictures stay in memory
 * for the moment it takes to read them and never leave the phone. The camera is shut whenever every feature
 * is off or the household switched the cameras and microphones off.
 */
class CameraWatch internal constructor(
    private val context: Context,
    private val runtime: StickRuntime,
    private val store: BlobStore,
    net: Net,
    private val toasts: ToastQueue,
    private val allowed: StateFlow<Boolean>,
) {
    private val models = ModelStore(context, net)
    private val camera = RoomCamera(context)
    private val chosen = MutableStateFlow(CameraSettings.decode(store.read()))
    private val state = MutableStateFlow(CameraStatus())
    private val hands = MutableStateFlow(GestureState())

    val settings: StateFlow<CameraSettings> = chosen.asStateFlow()
    val status: StateFlow<CameraStatus> = state.asStateFlow()
    val modelState get() = models.status

    /** A raised hand and how close a held palm is to pausing, for the hint on screen. */
    val gesture: StateFlow<GestureState> = hands.asStateFlow()

    fun update(next: CameraSettings) {
        store.write(next.encode())
        chosen.value = next
    }

    suspend fun run() {
        combine(chosen, allowed) { settings, allowed -> allowed && settings.anyOn }.distinctUntilChanged().collectLatest { on ->
            state.value = CameraStatus()
            hands.value = GestureState()
            if (!on) return@collectLatest
            while (true) {
                try {
                    watch()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: CameraUnavailableException) {
                    state.value = CameraStatus(problem = e.message)
                    return@collectLatest
                } catch (e: IOException) {
                    state.value = CameraStatus(problem = "The camera models could not be fetched; trying again shortly")
                } catch (e: RuntimeException) {
                    Log.w(TAG, "The camera stopped", e)
                    state.value = CameraStatus(problem = "The camera stopped; trying again shortly")
                }
                delay(RETRY_MS)
            }
        }
    }

    private suspend fun watch() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) throw CameraUnavailableException("The camera features need Android 9 or newer")
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            throw CameraUnavailableException("Cathode may not use the camera")
        }
        models.ensure(needed(chosen.value))
        Sight(context, models).use { sight ->
            val room = RoomWatch()
            val policy = PresencePolicy()
            val reader = GestureReader()
            var followedHand = 0
            val doze = DozeWatch()
            val cross = CrossWatch()
            var frames = 0
            var windowStart = SystemClock.uptimeMillis()
            var lastEyes = 0L
            var lastEmptyCheck = 0L
            camera.frames(chosen.value.facing) { gapFor(chosen.value, hands.value.hand) }.collect { frame ->
                try {
                    val settings = chosen.value
                    models.ensure(needed(settings))
                    val now = frame.timeMs
                    val people = sight.people(frame.picture, now)
                    val playing = runtime.media.nowPlaying.value?.playing == true
                    val asleep = !runtime.power.screenOn
                    policy.onPlaying(playing, now)
                    if (settings.presence) {
                        room.see(now, people.size)?.let { change ->
                            policy.onRoom(change, now, playing, asleep, settings.rules)?.let { act(it) }
                        }
                        val emptySince = room.emptySinceMs
                        if (emptySince != null && now - lastEmptyCheck >= EMPTY_CHECK_MS) {
                            lastEmptyCheck = now
                            policy.onEmpty(emptySince, now, playing, asleep, settings.rules)?.let { act(it) }
                        }
                    }
                    val crossed = settings.gestures && !asleep && people.firstOrNull()?.let(::armsCrossed) == true
                    if (cross.see(now, crossed)) switchAwayPause(settings)
                    if (settings.hands && !asleep) {
                        reader.palmGestures = settings.gestures
                        reader.pointing = settings.pointing
                        reader.pointerSpeed = settings.cursorSpeedFactor
                        val seen = if (crossed) null else raisedHand(sight, frame.picture, people, followedHand)
                        if (seen != null) followedHand = seen.first
                        reader.read(now, seen?.second, followedHand).forEach { act(it) }
                        reader.ignoredReturn?.let { Log.d(TAG, "Gesture: a sweep $it ignored as the hand coming back") }
                        reader.sweepDetail?.let { Log.d(TAG, "Gesture: that sweep was $it, hand $followedHand") }
                        hands.value = reader.state
                    } else {
                        hands.value = GestureState()
                    }
                    if (settings.doze && playing && now - lastEyes >= EYES_EVERY_MS) {
                        lastEyes = now
                        val shut = people.firstOrNull()?.let { headRegion(it, aspect(frame.picture)) }?.let { sight.eyesShut(frame.picture, it) }
                        if (doze.see(now, shut)) dozedOff()
                    }
                    frames++
                    val elapsed = now - windowStart
                    if (elapsed >= FPS_WINDOW_MS) {
                        state.value = CameraStatus(running = true, people = people.size, framesPerSecond = frames * 1_000f / elapsed)
                        Log.d(TAG, "Camera: ${state.value.framesPerSecond} looks a second, ${people.size} in view, hand ${hands.value.hand}")
                        frames = 0
                        windowStart = now
                    } else if (!state.value.running || state.value.people != people.size) {
                        state.value = state.value.copy(running = true, people = people.size, problem = null)
                    }
                } finally {
                    frame.release()
                }
            }
        }
    }

    /** A raised hand with its number, read from a crop around it; the hand [followed] last is tried first. */
    private fun raisedHand(sight: Sight, picture: Bitmap, people: List<Person>, followed: Int): Pair<Int, HandSample>? =
        raisedHands(people, aspect(picture), followed).firstNotNullOfOrNull { raised ->
            sight.hand(picture, raised.region)?.let { raised.id to it }
        }

    private fun switchAwayPause(settings: CameraSettings) {
        val on = !settings.awayPause
        Log.d(TAG, "Gesture: crossed arms, pause when everyone leaves is now ${if (on) "on" else "off"}")
        update(settings.withAwayPause(on))
        val wait = settings.rules.pauseAfterEmptyMinutes
        toasts.post(
            Toast(
                id = "away-pause",
                title = if (on) "Pausing when everyone leaves is on" else "Pausing when everyone leaves is off",
                body = if (on) "After $wait ${if (wait == 1) "minute" else "minutes"} of an empty room. Cross your arms again to switch it off" else null,
                durationMs = SWITCH_TOAST_MS,
            ),
        )
    }

    private suspend fun act(event: GestureEvent) {
        if (event == GestureEvent.Swipe(SwipeDirection.LEFT) && withContext(Dispatchers.Main) { runtime.media.previousTrack() }) {
            Log.d(TAG, "Gesture: $event")
            return
        }
        val command = when (event) {
            GestureEvent.PlayPause -> Command.Key(RemoteKey.PLAY_PAUSE)
            is GestureEvent.Swipe -> Command.Key(if (event.direction == SwipeDirection.RIGHT) RemoteKey.NEXT else RemoteKey.PREVIOUS)
            is GestureEvent.Pointer -> Command.Pointer(event.dx.coerceIn(-1f, 1f), event.dy.coerceIn(-1f, 1f))
            GestureEvent.Click -> Command.Click()
        }
        if (event !is GestureEvent.Pointer) Log.d(TAG, "Gesture: $event")
        runtime.handler.handle(CAMERA, command)
    }

    private suspend fun act(action: PresenceAction) {
        Log.i(TAG, "Room: $action")
        when (action) {
            PresenceAction.PAUSE -> withContext(Dispatchers.Main) { runtime.media.pause() }
            PresenceAction.RESUME -> withContext(Dispatchers.Main) { runtime.media.play() }
            PresenceAction.STANDBY -> runtime.handler.handle(CAMERA, Command.Power(PowerAction.STANDBY))
            PresenceAction.WAKE -> {
                runtime.handler.handle(CAMERA, Command.Power(PowerAction.WAKE))
                withContext(Dispatchers.Main) { runtime.ambient.preview() }
            }
        }
    }

    private suspend fun dozedOff() {
        val playing = runtime.media.nowPlaying.value
        withContext(Dispatchers.Main) { runtime.media.pause() }
        toasts.post(
            Toast(
                id = "doze",
                title = "Paused while you rested your eyes",
                body = playing?.title?.let { "${it.take(TITLE_CHARS)} stopped at ${clock(playing.positionMs)}" },
                durationMs = DOZE_TOAST_MS,
            ),
        )
    }

    private companion object {
        const val TAG = "CathodeCamera"
        const val SWITCH_TOAST_MS = 5_000L
        const val RETRY_MS = 15_000L
        const val FPS_WINDOW_MS = 2_000L
        const val EYES_EVERY_MS = 1_000L
        const val EMPTY_CHECK_MS = 30_000L
        const val DOZE_TOAST_MS = 15_000L
        const val TITLE_CHARS = 40

        /** Camera features act as a member of the household would: they play and steer, they manage nothing. */
        val CAMERA = Caller(deviceId = "camera", name = "Camera", role = DeviceRole.HOUSEHOLD)

        fun needed(settings: CameraSettings): Set<VisionModel> = buildSet {
            add(VisionModel.POSE)
            if (settings.hands) add(VisionModel.HANDS)
            if (settings.doze) add(VisionModel.FACE)
        }

        /** A raised hand is followed closely; otherwise a few looks a second are enough to see who is in. */
        fun gapFor(settings: CameraSettings, handUp: Boolean): Long = when {
            settings.hands && handUp -> 50L
            settings.hands -> 150L
            else -> 500L
        }

        fun aspect(picture: Bitmap): Float = picture.width.toFloat() / picture.height

        fun clock(ms: Long): String {
            val seconds = ms / 1_000
            val hours = seconds / 3_600
            return if (hours > 0) {
                String.format(Locale.ROOT, "%d:%02d:%02d", hours, seconds / 60 % 60, seconds % 60)
            } else {
                String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
            }
        }
    }
}
