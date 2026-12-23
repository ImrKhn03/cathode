package io.github.imrkhn03.cathode.remote

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.os.Build
import android.provider.Settings
import io.github.imrkhn03.cathode.pairing.android.KeystoreBlobStore
import io.github.imrkhn03.cathode.remote.client.Connection
import io.github.imrkhn03.cathode.remote.client.RemoteController
import io.github.imrkhn03.cathode.remote.client.SavedTv
import io.github.imrkhn03.cathode.remote.client.TvStore
import io.github.imrkhn03.cathode.remote.client.remoteTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

interface RemoteRuntimeOwner {
    val remote: RemoteRuntime
}

val Context.remote: RemoteRuntime get() = (applicationContext as RemoteRuntimeOwner).remote

@SuppressLint("HardwareIds") // Survives a reinstall, so the TV can tell this phone is pairing again. Only its hash leaves the phone.
private fun installTag(context: Context): String =
    remoteTag(Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID))

/** [useAsTv] is null in the remote-only app, which cannot be a TV. */
class RemoteRuntime(context: Context, val useAsTv: ((Activity) -> Unit)? = null) {
    private val app = context.applicationContext

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store = TvStore(KeystoreBlobStore(File(app.filesDir, "tvs.bin"), "cathode.tvs"))
    val controller = RemoteController(
        scope = scope,
        store = store,
        deviceName = Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL,
        deviceTag = installTag(app),
    )
    val discovery = TvDiscovery(app)
    val prefs = RemotePrefs(app)
    val sound = RemoteSound(app, controller, scope)
    val phone = PhoneReporter(app, controller, prefs, scope)
    private val shown = MutableStateFlow(false)

    /** Whether the remote is on this phone's screen. */
    val visible: StateFlow<Boolean> = shown.asStateFlow()

    init {
        scope.launch { phone.run() }
        scope.launch {
            controller.connection.map { it is Connection.Connected }.distinctUntilChanged().collect { connected ->
                if (connected && prefs.background) RemoteLinkService.start(app)
            }
        }
    }

    fun shown(now: Boolean) {
        shown.value = now
        if (now) return
        scope.launch { sound.stopSinging() }
        if (!prefs.background) controller.disconnect()
    }

    /** The TV to return to when the app comes back to the foreground. */
    var lastTv: SavedTv? = null

    fun leave() {
        lastTv = null
        controller.disconnect()
    }
}
