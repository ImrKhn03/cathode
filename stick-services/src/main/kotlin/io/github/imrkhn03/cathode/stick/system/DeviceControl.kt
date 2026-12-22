package io.github.imrkhn03.cathode.stick.system

import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.Settings
import androidx.core.content.pm.PackageInfoCompat
import io.github.imrkhn03.cathode.stick.core.tailLines
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class VolumeSpace(val totalBytes: Long, val freeBytes: Long)

data class StorageFacts(val phone: VolumeSpace, val card: VolumeSpace?)

data class BatteryFacts(
    val percent: Int?,
    val health: Int,
    val celsius: Float?,
    val charging: Boolean,
    val cycles: Int?,
)

data class AboutFacts(
    val version: String,
    val android: String,
    val model: String,
    val build: String,
    val securityPatch: String,
    val uptimeMs: Long,
)

class DeviceControl(private val context: Context, private val owner: OwnerPolicy) {
    fun storage(): StorageFacts {
        val card = context.getExternalFilesDirs(null)
            .filterNotNull()
            .firstOrNull { folder ->
                try {
                    Environment.isExternalStorageRemovable(folder)
                } catch (_: IllegalArgumentException) {
                    false
                }
            }
        return StorageFacts(phone = phoneSpace(), card = card?.let { spaceAt(it.path) })
    }

    fun battery(): BatteryFacts {
        val status = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = status?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = status?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val tenths = status?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val cycles = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            status?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, 0)?.takeIf { it > 0 }
        } else {
            null
        }
        return BatteryFacts(
            percent = if (level >= 0 && scale > 0) level * 100 / scale else null,
            health = status?.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN)
                ?: BatteryManager.BATTERY_HEALTH_UNKNOWN,
            celsius = tenths.takeIf { it != Int.MIN_VALUE }?.let { it / 10f },
            charging = (status?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
            cycles = cycles,
        )
    }

    fun about(): AboutFacts {
        val version = try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            "${info.versionName ?: "?"} (${PackageInfoCompat.getLongVersionCode(info)})"
        } catch (_: PackageManager.NameNotFoundException) {
            "unknown"
        }
        return AboutFacts(
            version = version,
            android = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            model = "${Build.MANUFACTURER} ${Build.MODEL}",
            build = Build.DISPLAY,
            securityPatch = Build.VERSION.SECURITY_PATCH,
            uptimeMs = SystemClock.elapsedRealtime(),
        )
    }

    fun restart(): String? = owner.attempt { admin -> reboot(admin) }

    /** Android refuses this unless the admin declaration lists the wipe-data policy. */
    fun factoryReset(): String? = owner.attempt {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) wipeDevice(0) else wipeData(0)
    }

    fun developerOptionsIntent(): Intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)

    suspend fun recentLog(): List<String> = withContext(Dispatchers.IO) {
        try {
            val logcat = ProcessBuilder("logcat", "-d", "-v", "time", "-t", LOG_READ_LINES.toString(), "*:W")
                .redirectErrorStream(true)
                .start()
            try {
                tailLines(logcat.inputStream.bufferedReader().use { it.readText() }, LOG_SHOWN_LINES, LOG_LINE_WIDTH)
            } finally {
                logcat.destroy()
            }
        } catch (_: IOException) {
            emptyList()
        }
    }

    private fun phoneSpace(): VolumeSpace = try {
        val stats = context.getSystemService(StorageStatsManager::class.java)
        VolumeSpace(stats.getTotalBytes(StorageManager.UUID_DEFAULT), stats.getFreeBytes(StorageManager.UUID_DEFAULT))
    } catch (_: IOException) {
        spaceAt(Environment.getDataDirectory().path)
    } catch (_: SecurityException) {
        spaceAt(Environment.getDataDirectory().path)
    }

    private fun spaceAt(path: String): VolumeSpace = try {
        StatFs(path).let { VolumeSpace(it.totalBytes, it.availableBytes) }
    } catch (_: IllegalArgumentException) {
        VolumeSpace(0, 0)
    }

    private companion object {
        const val LOG_READ_LINES = 400
        const val LOG_SHOWN_LINES = 40
        const val LOG_LINE_WIDTH = 150
    }
}
