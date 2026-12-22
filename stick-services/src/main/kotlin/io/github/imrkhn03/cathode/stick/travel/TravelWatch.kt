package io.github.imrkhn03.cathode.stick.travel

import androidx.annotation.RequiresApi
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.net.toUri
import io.github.imrkhn03.cathode.automation.Toast
import io.github.imrkhn03.cathode.automation.ToastPriority
import io.github.imrkhn03.cathode.automation.ToastQueue
import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.social.ConnectivityCheck
import io.github.imrkhn03.cathode.social.DisplaySettings
import io.github.imrkhn03.cathode.social.TravelMode
import io.github.imrkhn03.cathode.social.TravelStep
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.DisplayStrategy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** What the TV knows about where it is. [network] is null while it is offline. */
data class TravelState(
    val network: String? = null,
    val homeNetwork: String? = null,
    val away: Boolean = false,
    val loginUrl: String? = null,
)

/**
 * Travel mode: away from the home network the borrowed screen runs at its own best mode, and a hotel's
 * login page opens on the TV so mirror touch on the remote can finish it. Back home, the home display returns.
 */
class TravelWatch(
    private val context: Context,
    private val runtime: StickRuntime,
    private val store: BlobStore,
    private val toasts: ToastQueue,
) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var mode = load()
    private val state = MutableStateFlow(TravelState(homeNetwork = mode.homeNetwork, away = mode.away))

    val travel: StateFlow<TravelState> = state.asStateFlow()

    /** Watches the network until cancelled. */
    suspend fun run() {
        joins().distinctUntilChanged().conflate().collectLatest { joined ->
            if (joined == null) {
                state.value = state.value.copy(network = null, loginUrl = null)
                return@collectLatest
            }
            arrive(joined)
        }
    }

    /** Takes the network the TV is on now as home, with the display as it is set now. */
    fun markHome(): Boolean {
        val network = state.value.network ?: return false
        mode = mode.markHome(network, currentDisplay() ?: return false)
        save()
        state.value = state.value.copy(homeNetwork = network, away = false)
        return true
    }

    private suspend fun arrive(joined: Joined) {
        val display = currentDisplay()
        if (mode.homeNetwork == null && display != null) {
            mode = mode.markHome(joined.name, display)
            save()
        }
        val check = withContext(Dispatchers.IO) { checkConnectivity(joined.network) }
        val update = mode.onNetwork(joined.name, display ?: mode.homeDisplay ?: return, check)
        mode = update.mode
        save()
        var login: String? = null
        for (step in update.steps) {
            when (step) {
                TravelStep.UseScreenDefaults -> runtime.displays.clearMirrorOverride()
                is TravelStep.RestoreDisplay -> if (runtime.displays.displays.value.strategy == DisplayStrategy.MIRROR) {
                    runtime.displays.applyMirrorOverride()
                }
                is TravelStep.MirrorTouchLogin -> login = step.loginUrl ?: CHECK_URL
            }
        }
        state.value = TravelState(joined.name, mode.homeNetwork, mode.away, login)
        login?.let { openLogin(it) }
    }

    private suspend fun openLogin(url: String) {
        val opened = withContext(Dispatchers.Main) {
            runtime.displays.launchOnTv(Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
        }
        toasts.post(
            Toast(
                id = "travel:login",
                title = "This Wi-Fi wants you to sign in",
                body = if (opened) "Use mirror touch on your remote to fill in the page" else "Open the network's page from the remote",
                priority = ToastPriority.URGENT,
                durationMs = LOGIN_TOAST_MS,
            ),
        )
    }

    /** Android 12 and later hide the Wi-Fi name from a callback that does not ask for location details. */
    private inner class JoinWatch : ConnectivityManager.NetworkCallback {
        private val send: (Joined?) -> Unit
        private var capabilities: NetworkCapabilities? = null
        private var links: LinkProperties? = null

        constructor(send: (Joined?) -> Unit) : super() {
            this.send = send
        }

        @RequiresApi(Build.VERSION_CODES.S)
        constructor(send: (Joined?) -> Unit, flags: Int) : super(flags) {
            this.send = send
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            capabilities = caps
            publish(network)
        }

        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
            links = properties
            publish(network)
        }

        override fun onLost(network: Network) = send(null)

        private fun publish(network: Network) {
            val caps = capabilities ?: return
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return
            send(Joined(network, nameOf(caps, links) ?: return))
        }
    }

    private fun joins() = callbackFlow {
        val send: (Joined?) -> Unit = { trySend(it) }
        val callback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            JoinWatch(send, ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO)
        } else {
            JoinWatch(send)
        }
        connectivity.registerDefaultNetworkCallback(callback)
        awaitClose { connectivity.unregisterNetworkCallback(callback) }
    }

    private fun nameOf(caps: NetworkCapabilities, links: LinkProperties?): String? {
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return ETHERNET
        val ssid = ssidOf(caps)?.removeSurrounding("\"")?.takeIf { it.isNotBlank() && it != WifiManager.UNKNOWN_SSID }
        if (ssid != null) return ssid
        val signature = links?.let { properties ->
            (properties.routes.mapNotNull { it.gateway?.hostAddress }.filter { it != "0.0.0.0" && it != "::" } + properties.domains.orEmpty())
                .sorted().joinToString(",")
        }
        return signature?.takeIf { it.isNotBlank() }?.let { "$UNNAMED$it" }
    }

    private fun ssidOf(caps: NetworkCapabilities): String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        (caps.transportInfo as? WifiInfo)?.ssid
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid
    }

    private fun checkConnectivity(network: Network): ConnectivityCheck = try {
        val connection = network.openConnection(URL(CHECK_URL)) as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = CHECK_TIMEOUT_MS
            connection.readTimeout = CHECK_TIMEOUT_MS
            val status = connection.responseCode
            val length = connection.inputStream.use { input -> bodyLength(input) }
            ConnectivityCheck(status, connection.getHeaderField("Location"), length)
        } catch (_: IOException) {
            ConnectivityCheck(connection.responseCodeOrNull(), connection.getHeaderField("Location"))
        } finally {
            connection.disconnect()
        }
    } catch (_: IOException) {
        ConnectivityCheck(null)
    }

    private fun HttpURLConnection.responseCodeOrNull(): Int? = try {
        responseCode.takeIf { it > 0 }
    } catch (_: IOException) {
        null
    }

    private fun currentDisplay(): DisplaySettings? = runtime.displays.displays.value.external?.let {
        DisplaySettings(it.width, it.height, it.refreshRate, it.densityDpi)
    }

    private fun load(): TravelMode = store.read()?.let { bytes ->
        try {
            Json.decodeFromString(TravelMode.serializer(), bytes.decodeToString())
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    } ?: TravelMode()

    private fun save() = store.write(Json.encodeToString(TravelMode.serializer(), mode).encodeToByteArray())

    private data class Joined(val network: Network, val name: String) {
        override fun equals(other: Any?): Boolean = other is Joined && other.name == name
        override fun hashCode(): Int = name.hashCode()
    }

    private companion object {
        const val CHECK_URL = "http://connectivitycheck.gstatic.com/generate_204"
        const val CHECK_TIMEOUT_MS = 6_000
        const val LOGIN_TOAST_MS = 20_000L
        const val ETHERNET = "Ethernet"
        const val UNNAMED = "network:"
    }
}

/** How much of a page there is, reading at most [MAX_BODY_BYTES] of it. */
private fun bodyLength(input: java.io.InputStream): Long {
    val buffer = ByteArray(MAX_BODY_BYTES)
    var total = 0
    while (total < buffer.size) {
        val read = input.read(buffer, total, buffer.size - total)
        if (read < 0) break
        total += read
    }
    return total.toLong()
}

private const val MAX_BODY_BYTES = 4_096
