package io.github.imrkhn03.cathode.stick.store

import android.content.pm.PackageInfo
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.net.toUri
import io.github.imrkhn03.cathode.adapters.AppInstaller
import io.github.imrkhn03.cathode.adapters.InstallRoute
import io.github.imrkhn03.cathode.adapters.InstalledApp
import io.github.imrkhn03.cathode.adapters.InstalledAppsSource
import io.github.imrkhn03.cathode.automation.Toast
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.stick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Apps on the stick with the version each is at, so the Store can tell an update from an install. */
internal class StickInstalledApps(private val context: Context, private val runtime: StickRuntime) : InstalledAppsSource {
    override suspend fun installedApps(): List<InstalledApp> = withContext(Dispatchers.IO) {
        runtime.apps.apps.value.mapNotNull { entry ->
            val version = try {
                val info = context.packageManager.getPackageInfo(entry.packageName, 0)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
            } catch (_: PackageManager.NameNotFoundException) {
                return@mapNotNull null
            }
            InstalledApp(entry, version)
        }
    }
}

/**
 * Play apps open their Play page on the TV. A catalogue APK downloads over https and installs without a prompt,
 * as the stick is the device owner, but only when the file really is the package the catalogue names.
 */
class StickInstaller internal constructor(private val context: Context, private val runtime: StickRuntime) : AppInstaller {
    override suspend fun install(packageName: String, route: InstallRoute): Boolean = when (route) {
        is InstallRoute.PlayStore -> withContext(Dispatchers.Main) {
            runtime.displays.launchOnTv(Intent(Intent.ACTION_VIEW, "market://details?id=${route.packageName}".toUri()))
        }
        is InstallRoute.DirectApk -> installApk(packageName, route.apkUrl)
    }

    private suspend fun installApk(packageName: String, url: String): Boolean {
        val apk = File(context.cacheDir, "store/$packageName.apk")
        try {
            runtime.features.net.download(url, apk, MAX_APK_BYTES)
        } catch (e: IOException) {
            Log.w(TAG, "Could not download $packageName", e)
            announce(packageName, false)
            return false
        }
        val installed = installFile(packageName, apk, sameSignerAs = null)
        if (!installed) announce(packageName, false)
        return installed
    }

    /**
     * Installs [apk] only when it holds [packageName], and, with [sameSignerAs], only when it is signed by the
     * same key as that installed package, which is how an update proves it comes from the same author.
     */
    suspend fun installFile(packageName: String, apk: File, sameSignerAs: String?): Boolean = withContext(Dispatchers.IO) {
        try {
            val archive = context.packageManager.getPackageArchiveInfo(apk.path, SIGNATURE_FLAGS)
            if (archive?.packageName != packageName) {
                Log.w(TAG, "The file for $packageName holds ${archive?.packageName}; not installing it")
                return@withContext false
            }
            if (sameSignerAs != null) {
                val theirs = signers(archive)
                val ours = signers(context.packageManager.getPackageInfo(sameSignerAs, SIGNATURE_FLAGS))
                if (theirs.isEmpty() || theirs != ours) {
                    Log.w(TAG, "The file for $packageName is signed by someone else; not installing it")
                    return@withContext false
                }
            }
            commit(packageName, listOf(apk))
            true
        } catch (e: IOException) {
            Log.w(TAG, "Could not install $packageName", e)
            false
        } catch (e: PackageManager.NameNotFoundException) {
            Log.w(TAG, "Could not read the installed $sameSignerAs", e)
            false
        } finally {
            apk.delete()
        }
    }

    /** [parts] are the app itself and any further parts of it, installed together. */
    fun commit(packageName: String, parts: List<File>) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            parts.forEachIndexed { index, part ->
                session.openWrite("part$index.apk", 0, part.length()).use { out ->
                    part.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
            }
            val result = Intent(context, InstallResultReceiver::class.java).putExtra(InstallResultReceiver.EXTRA_PACKAGE, packageName)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            session.commit(PendingIntent.getBroadcast(context, id, result, flags).intentSender)
        }
    }

    private fun announce(packageName: String, installed: Boolean) = announceInstall(runtime, packageName, installed)

    private companion object {
        const val TAG = "Cathode"
        const val MAX_APK_BYTES = 400L * 1024 * 1024
    }
}

internal val SIGNATURE_FLAGS: Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES

internal fun signers(info: PackageInfo): Set<String> {
    val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        info.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
    } else {
        @Suppress("DEPRECATION") info.signatures
    }
    return signatures.orEmpty().map { it.toCharsString() }.toSet()
}

internal fun announceInstall(runtime: StickRuntime, packageName: String, installed: Boolean) {
    val name = runtime.catalogue.listed.firstOrNull { it.packageName == packageName }?.name ?: packageName
    runtime.features.toasts.post(
        Toast(
            id = "install:$packageName",
            title = if (installed) "$name is installed" else "$name could not be installed",
            body = if (installed) "It is on Home under Your apps." else null,
        ),
    )
}

/** Hears how an install the Store started went. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val packageName = intent.getStringExtra(EXTRA_PACKAGE) ?: return
        val runtime = context.stick
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> announceInstall(runtime, packageName, true)
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                confirm?.let { runtime.displays.launchOnTv(it) }
            }
            else -> {
                Log.w("Cathode", "Installing $packageName failed: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                announceInstall(runtime, packageName, false)
            }
        }
    }

    companion object {
        const val EXTRA_PACKAGE = "io.github.imrkhn03.cathode.extra.INSTALL_PACKAGE"
    }
}
