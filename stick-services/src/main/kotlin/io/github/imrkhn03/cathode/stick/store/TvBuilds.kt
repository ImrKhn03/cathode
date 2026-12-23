package io.github.imrkhn03.cathode.stick.store

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.ApkFacts
import io.github.imrkhn03.cathode.stick.core.DeviceTraits
import io.github.imrkhn03.cathode.stick.core.InstalledFacts
import io.github.imrkhn03.cathode.stick.core.TvBuildVerdict
import io.github.imrkhn03.cathode.stick.core.tvBuildVerdict
import io.github.imrkhn03.cathode.stick.core.unpackTvBuild
import io.github.imrkhn03.cathode.web.HookResult
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Installs an app's Android TV build from a file the owner uploaded. The Play Store gives those builds to
 * TVs only, so the file comes from somewhere else, and it is installed only once it is shown to be signed
 * by the publisher of the copy the Play Store installed.
 */
internal class TvBuilds(private val context: Context, private val runtime: StickRuntime) {
    suspend fun install(upload: File, replace: Boolean): HookResult = withContext(Dispatchers.IO) {
        val work = File(context.cacheDir, "tv-build")
        work.deleteRecursively()
        work.mkdirs()
        try {
            val parts = unpackTvBuild(upload, work, traits(), MAX_UNPACKED_BYTES) ?: return@withContext HookResult(false, "This is not an app file or a bundle of an app's parts")
            val file = facts(parts.first()) ?: return@withContext HookResult(false, "Android could not read this app file")
            when (val verdict = tvBuildVerdict(file, installed(file.packageName), replace)) {
                is TvBuildVerdict.Refuse -> HookResult(false, verdict.reason)
                TvBuildVerdict.Install -> started(file, parts)
                TvBuildVerdict.Replace -> when {
                    remove(file.packageName) -> started(file, parts)
                    else -> HookResult(false, "The installed app could not be removed, so nothing was changed")
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "Could not install the uploaded TV build", e)
            HookResult(false, "The file could not be read: ${e.message}")
        } finally {
            work.deleteRecursively()
        }
    }

    private fun started(file: ApkFacts, parts: List<File>): HookResult {
        StickInstaller(context, runtime).commit(file.packageName, parts)
        Log.i(TAG, "Installing the TV build of ${file.packageName}, version code ${file.versionCode}, in ${parts.size} parts")
        return HookResult(true, "Signed by the same publisher as the installed app. Installing ${file.packageName}; the TV says when it is done")
    }

    private fun traits(): DeviceTraits {
        val locales = context.resources.configuration.locales
        return DeviceTraits(
            abis = Build.SUPPORTED_ABIS.toList(),
            densityDpi = context.resources.displayMetrics.densityDpi,
            languages = (0 until locales.size()).map { locales[it].language },
        )
    }

    private fun facts(apk: File): ApkFacts? {
        val info = context.packageManager.getPackageArchiveInfo(apk.path, SIGNATURE_FLAGS or PackageManager.GET_CONFIGURATIONS) ?: return null
        val forTv = info.reqFeatures.orEmpty().any { it.name == PackageManager.FEATURE_LEANBACK } || (info.applicationInfo?.banner ?: 0) != 0
        return ApkFacts(info.packageName, versionCode(info), signers(info), forTv)
    }

    private fun installed(packageName: String): InstalledFacts? = try {
        val info = context.packageManager.getPackageInfo(packageName, SIGNATURE_FLAGS)
        InstalledFacts(versionCode(info), signers(info))
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun versionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()

    private suspend fun remove(packageName: String): Boolean = withTimeoutOrNull(REMOVE_TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            val action = "${context.packageName}.TV_BUILD_REMOVED.${System.nanoTime()}"
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(receiving: Context, intent: Intent) {
                    context.unregisterReceiver(this)
                    val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                    if (continuation.isActive) continuation.resume(status == PackageInstaller.STATUS_SUCCESS)
                }
            }
            ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
            continuation.invokeOnCancellation {
                try {
                    context.unregisterReceiver(receiver)
                } catch (_: IllegalArgumentException) {
                }
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            val done = PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName), flags)
            context.packageManager.packageInstaller.uninstall(packageName, done.intentSender)
        }
    } ?: false

    private companion object {
        const val TAG = "Cathode"
        const val MAX_UNPACKED_BYTES = 600L * 1024 * 1024
        const val REMOVE_TIMEOUT_MS = 60_000L
    }
}
