package io.github.imrkhn03.cathode.stick.system

import android.app.PendingIntent
import android.app.usage.StorageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class InstalledApp(
    val packageName: String,
    val label: String,
    val system: Boolean,
    val version: String,
    val installedAtMs: Long,
    val appBytes: Long,
    val dataBytes: Long,
    val cacheBytes: Long,
) {
    val totalBytes: Long get() = appBytes + dataBytes
}

data class AppList(val apps: List<InstalledApp>, val measured: Boolean)

sealed interface UninstallOutcome {
    data object Removed : UninstallOutcome
    data class NeedsConfirmation(val prompt: Intent) : UninstallOutcome
    data class Failed(val reason: String) : UninstallOutcome
}

class AppControl(private val context: Context, private val owner: OwnerPolicy) {
    private val packages = context.packageManager
    private val storage = context.getSystemService(StorageStatsManager::class.java)
    private val requests = AtomicInteger()

    suspend fun installed(): AppList = withContext(Dispatchers.IO) {
        var measured = true
        @Suppress("DEPRECATION")
        val apps = packages.getInstalledApplications(0)
            .filter { it.packageName != context.packageName }
            .map { info ->
                val sizes = sizes(info)
                if (sizes == null) measured = false
                describe(info, sizes ?: Sizes(packageBytes(info), 0, 0))
            }
        AppList(apps, measured)
    }

    fun infoIntent(packageName: String): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))

    fun usageAccessIntent(): Intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)

    suspend fun clearData(packageName: String): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return "Clearing data from here needs Android 9 or newer."
        val answer = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
            Answer(
                suspendCancellableCoroutine { continuation ->
                    val refused = owner.attempt { admin ->
                        clearApplicationUserData(admin, packageName, ContextCompat.getMainExecutor(context)) { _, succeeded ->
                            if (continuation.isActive) {
                                continuation.resume(if (succeeded) null else "Android would not clear this app's data.")
                            }
                        }
                    }
                    if (refused != null) continuation.resume(refused)
                },
            )
        }
        return if (answer == null) "Android did not answer. Try again." else answer.problem
    }

    /** Silent when Cathode owns the phone. Otherwise Android answers with its own confirmation to show. */
    suspend fun uninstall(packageName: String): UninstallOutcome {
        val action = "${context.packageName}.system.UNINSTALL_${requests.incrementAndGet()}"
        val outcome = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        context.unregisterReceiver(this)
                        if (continuation.isActive) continuation.resume(outcomeOf(intent))
                    }
                }
                ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
                continuation.invokeOnCancellation {
                    try {
                        context.unregisterReceiver(receiver)
                    } catch (_: IllegalArgumentException) {
                    }
                }
                val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val answer = PendingIntent.getBroadcast(
                    context,
                    requests.get(),
                    Intent(action).setPackage(context.packageName),
                    PendingIntent.FLAG_UPDATE_CURRENT or mutable,
                )
                try {
                    packages.packageInstaller.uninstall(packageName, answer.intentSender)
                } catch (e: SecurityException) {
                    continuation.resume(UninstallOutcome.Failed("Android refused: ${e.message ?: "no reason given"}"))
                } catch (_: IllegalArgumentException) {
                    continuation.resume(UninstallOutcome.Failed("That app is no longer installed."))
                }
            }
        }
        return outcome ?: UninstallOutcome.Failed("Android did not answer. Try again.")
    }

    private fun outcomeOf(intent: Intent): UninstallOutcome =
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> UninstallOutcome.Removed
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                    ?.let(UninstallOutcome::NeedsConfirmation)
                    ?: UninstallOutcome.Failed("Android wants a confirmation it did not provide.")
            else -> UninstallOutcome.Failed(
                intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Android would not remove this app.",
            )
        }

    private fun describe(info: ApplicationInfo, sizes: Sizes): InstalledApp {
        val details = try {
            packages.getPackageInfo(info.packageName, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        return InstalledApp(
            packageName = info.packageName,
            label = info.loadLabel(packages).toString(),
            system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0,
            version = details?.let { "${it.versionName ?: "?"} (${PackageInfoCompat.getLongVersionCode(it)})" } ?: "unknown",
            installedAtMs = details?.firstInstallTime ?: 0,
            appBytes = sizes.app,
            dataBytes = sizes.data,
            cacheBytes = sizes.cache,
        )
    }

    /** Null without usage access, which Android asks for before it reveals what another app has stored. */
    private fun sizes(info: ApplicationInfo): Sizes? = try {
        val stats = storage.queryStatsForPackage(info.storageUuid, info.packageName, Process.myUserHandle())
        Sizes(stats.appBytes, stats.dataBytes, stats.cacheBytes)
    } catch (_: SecurityException) {
        null
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: IOException) {
        null
    }

    private fun packageBytes(info: ApplicationInfo): Long =
        (listOfNotNull(info.sourceDir) + info.splitSourceDirs.orEmpty()).sumOf { File(it).length() }

    private class Sizes(val app: Long, val data: Long, val cache: Long)

    private class Answer(val problem: String?)

    private companion object {
        const val REQUEST_TIMEOUT_MS = 60_000L
    }
}
