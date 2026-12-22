package io.github.imrkhn03.cathode.stick.listen

import androidx.annotation.RequiresApi
import android.os.Build
import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.annotation.RequiresPermission
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import io.github.imrkhn03.cathode.stick.R
import io.github.imrkhn03.cathode.stick.core.CAPTURE_RATE
import io.github.imrkhn03.cathode.stick.core.FRAME_BYTES
import io.github.imrkhn03.cathode.stick.stick
import kotlin.concurrent.thread

/** Holds Android's permission to hear what the TV plays, and reads it while running. */
class SoundCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var record: AudioRecord? = null
    private var reader: Thread? = null

    @Volatile
    private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val consent = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_CONSENT, Intent::class.java) }
        goForeground()
        if (consent == null || projection != null) {
            if (consent == null && projection == null) stopSelf()
            return START_NOT_STICKY
        }
        val granted = getSystemService(MediaProjectionManager::class.java).getMediaProjection(android.app.Activity.RESULT_OK, consent)
        if (granted == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        projection = granted
        granted.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() = stopSelf()
            },
            Handler(Looper.getMainLooper()),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            listen(granted)
        } else {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    private fun listen(granted: MediaProjection) {
        val config = AudioPlaybackCaptureConfiguration.Builder(granted)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(CAPTURE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val minimum = AudioRecord.getMinBufferSize(CAPTURE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val audio = AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(config)
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minimum, FRAME_BYTES * BUFFER_FRAMES))
            .build()
        record = audio
        running = true
        audio.startRecording()
        reader = thread(name = "cathode-capture", isDaemon = true) {
            val capture = applicationContext.stick.capture
            while (running) {
                val frame = ByteArray(FRAME_BYTES)
                var filled = 0
                while (running && filled < FRAME_BYTES) {
                    val read = audio.read(frame, filled, FRAME_BYTES - filled)
                    if (read <= 0) break
                    filled += read
                }
                if (filled == FRAME_BYTES) capture.deliver(frame) else if (running) Thread.sleep(FRAME_RETRY_MS)
            }
        }
    }

    private fun goForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.capture_channel), NotificationManager.IMPORTANCE_MIN))
        val notification = Notification.Builder(this, CHANNEL)
            .setContentTitle(getString(R.string.capture_title))
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    override fun onDestroy() {
        running = false
        reader?.join(JOIN_MS)
        record?.run {
            stop()
            release()
        }
        projection?.stop()
        applicationContext.stick.capture.ended()
        super.onDestroy()
    }

    internal companion object {
        const val EXTRA_CONSENT = "consent"
        const val CHANNEL = "capture"
        const val NOTIFICATION_ID = 7
        const val BUFFER_FRAMES = 10
        const val FRAME_RETRY_MS = 20L
        const val JOIN_MS = 500L
    }
}
