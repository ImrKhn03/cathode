package io.github.imrkhn03.cathode.stick.features

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Process
import android.util.Log
import io.github.imrkhn03.cathode.library.ImportResult
import io.github.imrkhn03.cathode.library.Library
import io.github.imrkhn03.cathode.pairing.Caller
import io.github.imrkhn03.cathode.pairing.Feature
import io.github.imrkhn03.cathode.pairing.FeatureException
import io.github.imrkhn03.cathode.pairing.Permission
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.store.StickInstaller
import io.github.imrkhn03.cathode.stick.store.TvBuilds
import io.github.imrkhn03.cathode.web.AdminAccess
import io.github.imrkhn03.cathode.web.AdminPrompt
import io.github.imrkhn03.cathode.web.DEFAULT_WEB_PORT
import io.github.imrkhn03.cathode.web.GuestPass
import io.github.imrkhn03.cathode.web.GuestPasses
import io.github.imrkhn03.cathode.web.HookResult
import io.github.imrkhn03.cathode.web.RemoteInfo
import io.github.imrkhn03.cathode.web.UpdateOffer
import io.github.imrkhn03.cathode.web.UpdateStatus
import io.github.imrkhn03.cathode.web.Updates
import io.github.imrkhn03.cathode.web.WebHooks
import io.github.imrkhn03.cathode.web.WebServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.security.MessageDigest

/** The code on the TV that lets the owner into the admin page. */
data class AdminCode(val code: String, val expiresAtMs: Long)

/** A guest link the TV is showing as a QR code. */
data class GuestInvite(val url: String, val pass: GuestPass)

/**
 * The plain-HTTP side of the TV on the home network: the guest remote at `/` and the owner's admin page at
 * `/admin`, both served by the phone itself. Nothing leaves the house.
 */
class StickWeb internal constructor(
    private val context: Context,
    private val runtime: StickRuntime,
    private val library: Library,
    private val net: Net,
    passStore: io.github.imrkhn03.cathode.pairing.BlobStore,
    private val reboot: suspend () -> Boolean,
) {
    private val code = MutableStateFlow<AdminCode?>(null)
    private val invite = MutableStateFlow<GuestInvite?>(null)
    private var offer: UpdateOffer? = null

    val adminCode: StateFlow<AdminCode?> = code.asStateFlow()
    val guestInvite: StateFlow<GuestInvite?> = invite.asStateFlow()

    val passes = GuestPasses(passStore, System::currentTimeMillis)

    private val admin = AdminAccess(
        object : AdminPrompt {
            override fun show(code: String, expiresAtMs: Long) {
                this@StickWeb.code.value = AdminCode(code, expiresAtMs)
            }

            override fun dismiss() {
                code.value = null
            }
        },
        System::currentTimeMillis,
    )

    private val server by lazy {
        WebServer(runtime.handler, runtime.device, runtime.features.all, passes, admin, Hooks(), DEFAULT_WEB_PORT)
    }

    /** Serves until cancelled. */
    suspend fun serve() {
        try {
            withContext(Dispatchers.IO) { server.start() }
            awaitCancellation()
        } finally {
            withContext(Dispatchers.IO) { server.stop() }
        }
    }

    /** This phone's address on the home Wi-Fi, or null when it is not on one. */
    fun homeAddress(): String? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        return connectivity.getLinkProperties(connectivity.activeNetwork)?.linkAddresses
            ?.map { it.address }
            ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }
            ?.hostAddress
    }

    /** Null when the phone is off Wi-Fi or every pass is in use. */
    fun invite(label: String, hours: Int?): GuestInvite? {
        val host = homeAddress() ?: return null
        val ttl = hours?.let { it.coerceIn(1, MAX_PASS_HOURS) * HOUR_MS } ?: GuestPasses.DEFAULT_TTL_MS
        val issued = passes.issue(label, ttl) ?: return null
        return GuestInvite(GuestPasses.guestUrl(host, DEFAULT_WEB_PORT, issued.token), issued.pass)
    }

    fun showInvite(label: String = "Guest on the TV"): GuestInvite? = invite(label, null)?.also { invite.value = it }

    fun hideInvite() {
        invite.value = null
    }

    internal val feature: Feature = WebFeature()

    private inner class Hooks : WebHooks {
        override suspend fun remotes(): List<RemoteInfo> {
            val connected = runtime.server.connected.value.map { it.deviceId }.toSet()
            return runtime.registry.devices.value.map { RemoteInfo(it.id, it.name, it.role, it.pairedAtMs, it.id in connected) }
        }

        override suspend fun revokeRemote(id: String): Boolean {
            if (runtime.registry.find(id) == null) return false
            runtime.registry.remove(id)
            return true
        }

        override suspend fun installAdapter(json: String): HookResult {
            val problem = runtime.adapters.install(json)
            return if (problem == null) HookResult(true, "Installed") else HookResult(false, problem)
        }

        override suspend fun exportBackup(): ByteArray = library.backup.exportText().encodeToByteArray()

        override suspend fun restoreBackup(bytes: ByteArray): HookResult =
            when (val result = library.backup.importText(bytes.decodeToString())) {
                is ImportResult.Refused -> HookResult(false, result.reason)
                is ImportResult.Imported -> {
                    runtime.scope.launch { restartSoon() }
                    HookResult(true, "Restored ${result.profiles} profiles. The TV restarts in a moment to load the rest")
                }
            }

        override suspend fun checkForUpdate(): UpdateStatus {
            val current = currentVersion()
            val found = try {
                Updates.newest(Updates.parseReleases(net.text(RELEASES_URL, MAX_RELEASES_BYTES)), current)
            } catch (e: IOException) {
                Log.w(TAG, "Could not check for an update", e)
                null
            }
            offer = found
            return UpdateStatus(current, found)
        }

        override suspend fun installUpdate(): HookResult {
            val update = offer ?: checkForUpdate().offer ?: return HookResult(false, "This is the newest version")
            if (!Updates.isTrustedDownload(update.apkUrl)) return HookResult(false, "The update is not on GitHub's download servers")
            val expected = update.sha256 ?: update.sha256Url?.let { url ->
                try {
                    Updates.sha256From(net.text(url, MAX_CHECKSUM_BYTES), update.apkName)
                } catch (_: IOException) {
                    null
                }
            } ?: return HookResult(false, "The release has no checksum, so it cannot be checked")
            val apk = File(context.cacheDir, "update/${update.apkName}")
            try {
                net.download(update.apkUrl, apk, MAX_APK_BYTES)
            } catch (e: IOException) {
                return HookResult(false, "The download failed: ${e.message}")
            }
            val actual = withContext(Dispatchers.IO) { sha256(apk) }
            if (!actual.equals(expected, ignoreCase = true)) {
                apk.delete()
                return HookResult(false, "The download does not match the release's checksum")
            }
            val installer = StickInstaller(context, runtime)
            val started = installer.installFile(context.packageName, apk, sameSignerAs = context.packageName)
            return if (started) {
                HookResult(true, "Installing ${update.version}. The TV restarts when it is done")
            } else {
                HookResult(false, "The update is not signed by the same key as this app")
            }
        }

        override suspend fun installTvBuild(file: File, replace: Boolean): HookResult = TvBuilds(context, runtime).install(file, replace)

        override suspend fun reboot(): Boolean = this@StickWeb.reboot()
    }

    private inner class WebFeature : Feature {
        override val name = "web"

        override fun permission(action: String): Permission? = when (action) {
            "address" -> Permission.READ
            "invite", "passes", "revoke", "show" -> Permission.MANAGE
            else -> null
        }

        override suspend fun call(caller: Caller, action: String, args: JsonObject): JsonElement = when (action) {
            "address" -> buildJsonObject {
                val host = homeAddress()
                put("remote", host?.let { "http://$it:$DEFAULT_WEB_PORT/" })
                put("admin", host?.let { "http://$it:$DEFAULT_WEB_PORT/admin" })
            }
            "invite", "show" -> {
                val label = (args["label"] as? JsonPrimitive)?.contentOrNull?.take(MAX_LABEL)?.ifBlank { null } ?: caller.name
                val hours = (args["hours"] as? JsonPrimitive)?.intOrNull
                val made = (if (action == "show") showInvite(label) else invite(label, hours))
                    ?: throw FeatureException(ErrorCode.UNAVAILABLE, if (homeAddress() == null) "The TV is not on Wi-Fi" else "Every guest pass is in use. Revoke one first")
                buildJsonObject {
                    put("url", made.url)
                    put("id", made.pass.id)
                    put("expiresAtMs", made.pass.expiresAtMs)
                }
            }
            "passes" -> buildJsonObject {
                put(
                    "passes",
                    JsonArray(
                        passes.active().map {
                            buildJsonObject {
                                put("id", it.id)
                                put("label", it.label)
                                put("expiresAtMs", it.expiresAtMs)
                            }
                        },
                    ),
                )
            }
            "revoke" -> {
                val id = (args["id"] as? JsonPrimitive)?.contentOrNull ?: throw FeatureException(ErrorCode.BAD_REQUEST, "Say which pass to revoke")
                val revoked = passes.revoke(id)
                if (revoked && invite.value?.pass?.id == id) invite.value = null
                buildJsonObject { put("revoked", revoked) }
            }
            else -> throw FeatureException(ErrorCode.NOT_FOUND, "The web side has no action named $action")
        }
    }

    private fun currentVersion(): String = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.0.0"

    /** A fresh process reads every restored store from disk. */
    private suspend fun restartSoon() {
        delay(RESTART_DELAY_MS)
        val home = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        withContext(Dispatchers.Main) { home?.let { runtime.displays.launchOnTv(it) } }
        Process.killProcess(Process.myPid())
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val TAG = "Cathode"
        const val RELEASES_URL = "https://api.github.com/repos/ImrKhn03/cathode/releases"
        const val MAX_RELEASES_BYTES = 2 * 1024 * 1024
        const val MAX_CHECKSUM_BYTES = 64 * 1024
        const val MAX_APK_BYTES = 200L * 1024 * 1024
        const val MAX_PASS_HOURS = 7 * 24
        const val HOUR_MS = 60 * 60_000L
        const val MAX_LABEL = 40
        const val RESTART_DELAY_MS = 1_500L
        const val BUFFER = 64 * 1024
    }
}
