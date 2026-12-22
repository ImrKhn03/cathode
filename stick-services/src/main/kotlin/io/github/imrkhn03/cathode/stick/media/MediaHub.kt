package io.github.imrkhn03.cathode.stick.media

import io.github.imrkhn03.cathode.stick.core.onlyRewound
import io.github.imrkhn03.cathode.stick.core.Spot
import kotlinx.coroutines.delay
import android.service.notification.NotificationListenerService
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import androidx.core.graphics.scale
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.protocol.Reply
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayOutputStream

/** Follows whichever app is playing and drives it through its own media session. Main thread only. */
class MediaHub(context: Context) {
    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(context, CathodeNotificationListener::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val state = MutableStateFlow<NowPlaying?>(null)
    private var controller: MediaController? = null
    private var watched: List<MediaController> = emptyList()
    private var started = false

    val nowPlaying: StateFlow<NowPlaying?> get() = state

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { adopt(it.orEmpty()) }

    /** Every active session is watched, so the one that starts playing becomes the one on show. */
    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = choose()
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onSessionDestroyed() = refresh()
    }

    /** Does nothing until notification access is granted, so it is safe to call at every start. */
    fun start(): Boolean {
        if (started) return true
        started = try {
            manager.addOnActiveSessionsChangedListener(sessionsChanged, listener, handler)
            true
        } catch (_: SecurityException) {
            false
        }
        if (started) handler.post { refresh() }
        return started
    }

    /**
     * After an update Android takes notification access away until it binds the listener again, which it
     * may not do by itself; this asks it to, and keeps trying until the sessions can be read.
     */
    suspend fun keepStarted() {
        while (!start()) {
            NotificationListenerService.requestRebind(listener)
            delay(RETRY_MS)
        }
    }

    fun current(): NowPlaying? = controller?.let(::describe)

    fun playPause(): Boolean = act { if (isPlaying(it.playbackState)) it.transportControls.pause() else it.transportControls.play() }

    fun play(): Boolean = act { it.transportControls.play() }

    fun pause(): Boolean = act { it.transportControls.pause() }

    fun next(): Boolean = act { it.transportControls.skipToNext() }

    fun previous(): Boolean = act { it.transportControls.skipToPrevious() }

    /**
     * The track before this one, whatever the player makes of one press: most only go back to the start of the
     * song when it is past its first seconds, and that takes a second press.
     */
    suspend fun previousTrack(): Boolean {
        val player = controller ?: return false
        val before = spot(player) ?: return previous()
        player.transportControls.skipToPrevious()
        var after = before
        var waited = 0L
        while (waited < SKIP_SETTLE_MS && after == before) {
            delay(SKIP_POLL_MS)
            waited += SKIP_POLL_MS
            after = spot(player) ?: return true
        }
        delay(SKIP_POLL_MS)
        if (onlyRewound(before, spot(player) ?: return true)) player.transportControls.skipToPrevious()
        return true
    }

    private fun spot(player: MediaController): Spot? {
        val playback = player.playbackState ?: return null
        val metadata = player.metadata
        val track = metadata?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
            ?: metadata?.text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE)
        return Spot(track, positionNow(playback))
    }

    fun seekTo(positionMs: Long): Boolean = act { it.transportControls.seekTo(positionMs) }

    fun seekBy(deltaMs: Long): Boolean = act {
        val position = positionNow(it.playbackState ?: return@act)
        it.transportControls.seekTo((position + deltaMs).coerceAtLeast(0))
    }

    fun setSpeed(rate: Float): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return act { it.transportControls.setPlaybackSpeed(rate) }
    }

    fun artwork(): Reply.Art? {
        val metadata = controller?.metadata ?: return null
        val bitmap = art(metadata) ?: return null
        val id = artId(metadata, bitmap)
        val longest = maxOf(bitmap.width, bitmap.height)
        val sized = if (longest <= MAX_ART_PX) bitmap else {
            bitmap.scale(bitmap.width * MAX_ART_PX / longest, bitmap.height * MAX_ART_PX / longest)
        }
        val jpeg = ByteArrayOutputStream().also { sized.compress(Bitmap.CompressFormat.JPEG, ART_QUALITY, it) }
        return Reply.Art(id, Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP))
    }

    fun artBitmap(): Bitmap? = controller?.metadata?.let(::art)

    private fun act(block: (MediaController) -> Unit): Boolean {
        val target = controller ?: return false
        block(target)
        return true
    }

    private fun refresh() {
        val sessions = try {
            manager.getActiveSessions(listener)
        } catch (_: SecurityException) {
            emptyList()
        }
        adopt(sessions)
    }

    private fun adopt(sessions: List<MediaController>) {
        watched.forEach { it.unregisterCallback(callback) }
        watched = sessions
        sessions.forEach { it.registerCallback(callback, handler) }
        choose()
    }

    /** What is playing wins; with nothing playing, the last one shown stays, so a paused film is still there. */
    private fun choose() {
        val current = controller?.takeIf { shown -> watched.any { it.sessionToken == shown.sessionToken } }
        controller = when {
            current != null && isPlaying(current.playbackState) -> current
            else -> watched.firstOrNull { isPlaying(it.playbackState) } ?: current ?: watched.firstOrNull()
        }
        publish()
    }

    private fun publish() {
        state.value = controller?.let(::describe)
    }

    private fun describe(controller: MediaController): NowPlaying? {
        val metadata = controller.metadata
        val playback = controller.playbackState ?: return null
        if (playback.state == PlaybackState.STATE_NONE || playback.state == PlaybackState.STATE_STOPPED) return null
        val actions = playback.actions
        return NowPlaying(
            app = controller.packageName,
            title = metadata?.text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE),
            artist = metadata?.text(
                MediaMetadata.METADATA_KEY_ARTIST,
                MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
                MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,
            ),
            album = metadata?.text(MediaMetadata.METADATA_KEY_ALBUM),
            durationMs = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 },
            positionMs = positionNow(playback),
            playing = isPlaying(playback),
            speed = playback.playbackSpeed.takeIf { it > 0f && isPlaying(playback) } ?: 1f,
            artId = metadata?.let { data -> art(data)?.let { artId(data, it) } },
            canSeek = actions and PlaybackState.ACTION_SEEK_TO != 0L,
            canSkipNext = actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L,
            canSkipPrevious = actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L,
        )
    }

    private fun positionNow(playback: PlaybackState): Long {
        if (!isPlaying(playback)) return playback.position.coerceAtLeast(0)
        val elapsed = SystemClock.elapsedRealtime() - playback.lastPositionUpdateTime
        return (playback.position + (elapsed * playback.playbackSpeed).toLong()).coerceAtLeast(0)
    }

    private fun isPlaying(playback: PlaybackState?): Boolean =
        playback?.state == PlaybackState.STATE_PLAYING || playback?.state == PlaybackState.STATE_BUFFERING

    private fun art(metadata: MediaMetadata): Bitmap? =
        metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

    private fun artId(metadata: MediaMetadata, bitmap: Bitmap): String {
        val words = listOf(
            metadata.getString(MediaMetadata.METADATA_KEY_TITLE),
            metadata.getString(MediaMetadata.METADATA_KEY_ALBUM),
            "${bitmap.width}x${bitmap.height}",
            bitmap.generationId.toString(),
        )
        return Integer.toHexString(words.hashCode())
    }

    private fun MediaMetadata.text(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { getText(it)?.toString()?.takeIf(String::isNotBlank) }

    private companion object {
        const val SKIP_SETTLE_MS = 1_200L
        const val SKIP_POLL_MS = 150L
        const val MAX_ART_PX = 640
        const val ART_QUALITY = 85
        const val RETRY_MS = 5_000L
    }
}
