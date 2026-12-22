package io.github.imrkhn03.cathode.stick

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.imrkhn03.cathode.stick.core.AppRole
import io.github.imrkhn03.cathode.stick.core.DisplayStrategy
import io.github.imrkhn03.cathode.stick.core.HeatSample
import io.github.imrkhn03.cathode.stick.core.decideRole
import io.github.imrkhn03.cathode.stick.input.CathodeAccessibilityService
import io.github.imrkhn03.cathode.stick.net.StickAdvertiser
import io.github.imrkhn03.cathode.stick.probe.FoundationsProbe
import java.io.FileDescriptor
import java.io.IOException
import java.io.PrintWriter
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class StickService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var advertiser: StickAdvertiser? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onCreate() {
        super.onCreate()
        showNotification()
        holdLocks()
        val runtime = stick
        val advertiser = StickAdvertiser(this).also { this.advertiser = it }
        scope.launch {
            val prefs = runtime.settings.current()
            runtime.displays.setPreference(prefs.strategy)
            val port = withContext(Dispatchers.IO) { runtime.server.start() }
            advertiser.start(prefs.id, prefs.name, port)
            launch {
                runtime.settings.prefs.collect {
                    runtime.displays.setPreference(it.strategy)
                    advertiser.start(it.id, it.name, port)
                }
            }
            launch { followMonitor(runtime) }
            launch { keepOverlaysOnTv(runtime) }
            launch { keepQuiet(runtime) }
            launch { runtime.features.run() }
            launch { runtime.ambient.run() }
            launch { runtime.media.keepStarted() }
            launch { keepServerUp(runtime, advertiser, port) }
            launch { recordHeat(runtime) }
            launch { declareSensors(runtime) }
        }
    }

    /** `adb shell dumpsys activity service <package>/.stick.StickService` prints the Phase 0 report. */
    override fun dump(fd: FileDescriptor, writer: PrintWriter, args: Array<out String>?) {
        writer.println(FoundationsProbe(this, stick).run().render())
    }

    override fun onDestroy() {
        scope.cancel()
        advertiser?.stop()
        stick.server.stop()
        wakeLock?.release()
        wifiLock?.release()
        super.onDestroy()
    }

    /** Plugging the monitor in wakes the TV; pulling it out puts a provisioned stick to sleep. */
    private suspend fun followMonitor(runtime: StickRuntime) {
        var monitorSeen = false
        runtime.displays.displays
            .map { it.external?.id to it.strategy }
            .distinctUntilChanged()
            .collect { (monitor, strategy) ->
                when {
                    monitor == null -> {
                        runtime.displays.clearMirrorOverride()
                        if (monitorSeen && runtime.policy.isDeviceOwner) runtime.power.standby()
                    }
                    strategy == DisplayStrategy.MIRROR -> {
                        monitorSeen = true
                        runtime.displays.applyMirrorOverride()
                        runtime.power.wake()
                        runtime.displays.showLauncher()
                    }
                    else -> {
                        monitorSeen = true
                        runtime.displays.clearMirrorOverride()
                        runtime.power.wake()
                        runtime.displays.showPanelGuard()
                        runtime.displays.showLauncher()
                    }
                }
            }
    }

    private suspend fun keepQuiet(runtime: StickRuntime) {
        withContext(Dispatchers.IO) { runtime.quiet.enter() }?.let { Log.w(TAG, it) }
        runtime.apps.apps.map { apps -> apps.map { it.packageName }.toSet() }.distinctUntilChanged().drop(1).collect {
            withContext(Dispatchers.IO) { runtime.quiet.answerInAdvance() }
        }
    }

    private suspend fun keepOverlaysOnTv(runtime: StickRuntime) {
        combine(CathodeAccessibilityService.connected, runtime.displays.displays) { connected, _ ->
            runtime.displays.targetDisplayId().takeIf { connected }
        }.distinctUntilChanged().collect { displayId ->
            val overlays = runtime.overlays ?: return@collect
            overlays.detach()
            val service = CathodeAccessibilityService.instance ?: return@collect
            val display = displayId?.let { runtime.displays.targetDisplay() } ?: return@collect
            overlays.attach(service, display)
        }
    }

    private suspend fun keepServerUp(runtime: StickRuntime, advertiser: StickAdvertiser, port: Int) {
        while (true) {
            delay(WATCHDOG_INTERVAL_MS)
            val listening = withContext(Dispatchers.IO) {
                try {
                    Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), WATCHDOG_TIMEOUT_MS) }
                    true
                } catch (_: IOException) {
                    false
                }
            }
            if (listening) continue
            withContext(Dispatchers.IO) {
                runtime.server.stop()
                runtime.server.start()
            }
            val prefs = runtime.settings.current()
            advertiser.start(prefs.id, prefs.name, port)
        }
    }

    private suspend fun recordHeat(runtime: StickRuntime) {
        val power = getSystemService(PowerManager::class.java)
        while (true) {
            val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val tenths = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
            if (tenths != Int.MIN_VALUE) {
                val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) power.currentThermalStatus else 0
                withContext(Dispatchers.IO) {
                    runtime.heat.add(HeatSample(System.currentTimeMillis(), tenths / 10f, thermal))
                }
            }
            delay(HEAT_INTERVAL_MS)
        }
    }

    /**
     * Android lets a service in the background use the camera or microphone only if it said so when it went
     * to the foreground. The service says so whenever a feature needs them, and stops saying so when none does.
     */
    private suspend fun declareSensors(runtime: StickRuntime) {
        val features = runtime.features
        combine(
            runtime.system.sensors,
            features.camera.settings.map { it.anyOn },
            features.voice.wake.wake.map { it.enabled },
        ) { allowed, camera, wake -> SensorUse(camera = allowed && camera, microphone = allowed && wake) }
            .distinctUntilChanged()
            .collect { showNotification(it) }
    }

    private data class SensorUse(val camera: Boolean, val microphone: Boolean)

    private fun showNotification(sensors: SensorUse = SensorUse(camera = false, microphone = false)) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.stick_channel_name), NotificationManager.IMPORTANCE_LOW),
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.stick_notification)
            .setContentTitle(getString(R.string.stick_notification_title))
            .setContentText(getString(R.string.stick_notification_text))
            .setOngoing(true)
            .build()
        val base = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        val type = base or sensorTypes(sensors)
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (e: RuntimeException) {
            if (type == base || (e !is SecurityException && e !is IllegalStateException)) throw e
            Log.w(TAG, "The camera and microphone could not be declared yet", e)
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, base)
        }
    }

    private fun sensorTypes(sensors: SensorUse): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return 0
        var types = 0
        if (sensors.camera && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        }
        if (sensors.microphone && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        return types
    }

    /** Standby must not take the server down with it, so the CPU and Wi-Fi stay up while the screen is off. */
    @SuppressLint("WakelockTimeout")
    private fun holdLocks() {
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cathode:server")
            .apply { acquire() }
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION")
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wifiLock = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(mode, "cathode:server")
            .apply { acquire() }
    }

    companion object {
        private const val TAG = "Cathode"
        private const val CHANNEL = "stick"
        private const val NOTIFICATION_ID = 1
        private const val WATCHDOG_INTERVAL_MS = 15_000L
        private const val WATCHDOG_TIMEOUT_MS = 2_000
        private const val HEAT_INTERVAL_MS = 60_000L

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, StickService::class.java))
        }

        fun stop(context: Context) {
            context.stick.quiet.leave()
            context.stopService(Intent(context, StickService::class.java))
        }

        suspend fun role(runtime: StickRuntime): AppRole = decideRole(
            externalDisplay = runtime.displays.displays.value.external != null,
            deviceOwner = runtime.policy.isDeviceOwner,
            preference = runtime.settings.current().role,
        )
    }
}
