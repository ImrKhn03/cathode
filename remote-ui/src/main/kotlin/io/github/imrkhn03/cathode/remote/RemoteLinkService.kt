package io.github.imrkhn03.cathode.remote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.NowPlaying
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.protocol.Reply
import io.github.imrkhn03.cathode.protocol.StickStatus
import io.github.imrkhn03.cathode.remote.client.Connection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Base64

/**
 * Keeps the link to the TV while the app is closed, and puts what the TV is playing on this phone's lock
 * screen with working controls. With nothing left to do it lets the link go, so a phone that left the house
 * is not left searching for the TV.
 */
class RemoteLinkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var session: MediaSession
    private var volume: VolumeProvider? = null

    private data class Shown(val connection: Connection, val playing: NowPlaying?, val status: StickStatus?, val listening: Boolean)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val runtime = remote
        val controller = runtime.controller
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Connected TV", NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "Cathode remote").apply {
            setCallback(
                object : MediaSession.Callback() {
                    override fun onPlay() = controller.send(Command.Key(RemoteKey.PLAY_PAUSE))

                    override fun onPause() = controller.send(Command.Key(RemoteKey.PLAY_PAUSE))

                    override fun onSkipToNext() = controller.send(Command.Key(RemoteKey.NEXT))

                    override fun onSkipToPrevious() = controller.send(Command.Key(RemoteKey.PREVIOUS))

                    override fun onFastForward() = controller.send(Command.SeekBy(SKIP_MS))

                    override fun onRewind() = controller.send(Command.SeekBy(-SKIP_MS))

                    override fun onSeekTo(position: Long) = controller.send(Command.Seek(position))
                },
            )
        }
        foreground(notification(null, null))

        val shown = combine(controller.connection, controller.nowPlaying, controller.status, runtime.sound.listening, ::Shown)
        scope.launch {
            var artFor: String? = null
            var art: Bitmap? = null
            shown.collectLatest { now ->
                if (now.connection is Connection.Idle || now.connection is Connection.Failed) {
                    stopSelf()
                    return@collectLatest
                }
                val name = now.status?.name ?: (now.connection as? Connection.Connected)?.tv?.name
                val wanted = now.playing?.artId
                if (wanted != artFor) {
                    art = null
                    publish(now, name, null)
                    art = wanted?.let { (controller.ask(Command.Artwork) as? Reply.Art)?.let { reply -> decode(reply.jpegBase64) } }
                    artFor = wanted
                }
                publish(now, name, art)
            }
        }
        scope.launch {
            combine(shown, runtime.visible) { now, visible -> now to visible }.collectLatest { (now, visible) ->
                if (visible) return@collectLatest
                val wanted = now.playing != null || now.listening || runtime.prefs.sharing || runtime.phone.tvSettings.value?.presence == true
                when {
                    now.connection is Connection.Connecting -> delay(SEARCH_MS)
                    !wanted -> delay(IDLE_MS)
                    else -> return@collectLatest
                }
                controller.disconnect()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) remote.controller.disconnect()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        session.release()
        super.onDestroy()
    }

    private fun publish(now: Shown, tvName: String?, art: Bitmap?) {
        val playing = now.playing
        if (playing == null) {
            session.isActive = false
        } else {
            session.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, playing.title ?: tvName)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, playing.artist ?: tvName)
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, playing.album)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, playing.durationMs ?: -1)
                    .putBitmap(MediaMetadata.METADATA_KEY_ART, art)
                    .build(),
            )
            var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE
            if (playing.canSeek) actions = actions or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND
            if (playing.canSkipNext) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
            if (playing.canSkipPrevious) actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
            session.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(actions)
                    .setState(
                        if (playing.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                        playing.positionMs,
                        if (playing.playing) playing.speed else 0f,
                        SystemClock.elapsedRealtime(),
                    )
                    .build(),
            )
            routeVolume(now)
            session.isActive = true
        }
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(playing, tvName))
    }

    /** The volume buttons turn the TV up and down, unless its sound is playing on this phone. */
    private fun routeVolume(now: Shown) {
        val status = now.status
        if (now.listening || status == null) {
            volume = null
            session.setPlaybackToLocal(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            return
        }
        val current = volume?.takeIf { it.maxVolume == status.volumeMax }
            ?: object : VolumeProvider(VOLUME_CONTROL_RELATIVE, status.volumeMax, status.volume) {
                override fun onAdjustVolume(direction: Int) {
                    val key = when {
                        direction > 0 -> RemoteKey.VOLUME_UP
                        direction < 0 -> RemoteKey.VOLUME_DOWN
                        else -> return
                    }
                    remote.controller.send(Command.Key(key))
                }
            }.also {
                volume = it
                session.setPlaybackToRemote(it)
            }
        current.currentVolume = if (status.muted) 0 else status.volume
    }

    private fun notification(playing: NowPlaying?, tvName: String?): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, RemoteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val disconnect = PendingIntent.getService(
            this,
            1,
            Intent(this, RemoteLinkService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.remote_notification)
            .setContentTitle(playing?.title ?: tvName ?: "Cathode")
            .setContentText(if (playing != null) listOfNotNull(playing.artist, tvName).joinToString(" · ") else "Connected as a remote")
            .setContentIntent(open)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .apply {
                if (playing != null) {
                    setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken))
                } else {
                    addAction(Notification.Action.Builder(null, "Disconnect", disconnect).build())
                }
            }
            .build()
    }

    private fun foreground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION, notification, type)
    }

    private suspend fun decode(jpegBase64: String): Bitmap? = withContext(Dispatchers.Default) {
        try {
            val bytes = Base64.getDecoder().decode(jpegBase64)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    companion object {
        private const val CHANNEL = "remote-link"
        private const val NOTIFICATION = 41
        private const val ACTION_DISCONNECT = "io.github.imrkhn03.cathode.remote.DISCONNECT"
        private const val SKIP_MS = 10_000L
        private const val SEARCH_MS = 120_000L
        private const val IDLE_MS = 600_000L

        /** Starts the service if the person wants the link kept, which Android allows only while the app is in front. */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, RemoteLinkService::class.java))
            } catch (_: IllegalStateException) {
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RemoteLinkService::class.java))
        }
    }
}
