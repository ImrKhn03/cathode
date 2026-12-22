package io.github.imrkhn03.cathode.stick.system

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.wifi.SupplicantState
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import io.github.imrkhn03.cathode.stick.core.WifiSecurity
import io.github.imrkhn03.cathode.stick.core.WifiSighting
import io.github.imrkhn03.cathode.stick.core.quoteSsid
import io.github.imrkhn03.cathode.stick.core.unquoteSsid
import io.github.imrkhn03.cathode.stick.core.wifiPasswordProblem
import io.github.imrkhn03.cathode.stick.core.wifiSecurity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class SavedNetwork(val id: Int, val ssid: String)

data class WifiLink(val ssid: String?, val networkId: Int, val rssi: Int)

enum class ScanBlock { WIFI_OFF, PERMISSION, LOCATION_OFF }

/** Android 10 took adding and joining networks away from ordinary apps and kept them for the Device Owner. */
@Suppress("DEPRECATION")
@SuppressLint("MissingPermission")
class WifiControl(private val context: Context, private val owner: OwnerPolicy) {
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private val location = context.getSystemService(LocationManager::class.java)

    val scanPermissions = listOf(Manifest.permission.ACCESS_FINE_LOCATION)

    val enabled: Boolean get() = wifi.isWifiEnabled

    val canManage: Boolean get() = owner.isOwner || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    fun setEnabled(on: Boolean): String? = when {
        !canManage -> NOT_OWNER
        wifi.setWifiEnabled(on) -> null
        else -> "Android would not switch Wi-Fi."
    }

    fun scanBlock(): ScanBlock? = when {
        !wifi.isWifiEnabled -> ScanBlock.WIFI_OFF
        !owner.grantSelf(scanPermissions) -> ScanBlock.PERMISSION
        !LocationManagerCompat.isLocationEnabled(location) && !owner.turnLocationOn() -> ScanBlock.LOCATION_OFF
        else -> null
    }

    fun scans(): Flow<List<WifiSighting>> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(sightings())
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        trySend(sightings())
        launch {
            while (isActive) {
                try {
                    wifi.startScan()
                } catch (_: SecurityException) {
                }
                delay(RESCAN_MS)
            }
        }
        awaitClose { context.unregisterReceiver(receiver) }
    }.flowOn(Dispatchers.IO)

    fun link(): WifiLink? {
        val info = wifi.connectionInfo ?: return null
        if (info.supplicantState != SupplicantState.COMPLETED) return null
        return WifiLink(unquoteSsid(info.ssid), info.networkId, info.rssi)
    }

    fun saved(): List<SavedNetwork> = try {
        wifi.configuredNetworks.orEmpty()
            .mapNotNull { network -> unquoteSsid(network.SSID)?.let { SavedNetwork(network.networkId, it) } }
            .distinctBy { it.ssid }
            .sortedBy { it.ssid.lowercase() }
    } catch (_: SecurityException) {
        emptyList()
    }

    suspend fun join(ssid: String, security: WifiSecurity, password: String): String? = withContext(Dispatchers.IO) {
        if (!canManage) return@withContext NOT_OWNER
        wifiPasswordProblem(security, password)?.let { return@withContext it }
        val network = WifiConfiguration().apply { SSID = quoteSsid(ssid) }
        when (security) {
            WifiSecurity.PASSWORD -> {
                network.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK)
                network.preSharedKey = if (password.length == HEX_KEY_LENGTH) password else quoteSsid(password)
            }
            WifiSecurity.WPA3 -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    return@withContext "WPA3-only networks need Android 11 or newer."
                }
                network.setSecurityParams(WifiConfiguration.SECURITY_TYPE_SAE)
                network.preSharedKey = quoteSsid(password)
            }
            WifiSecurity.ENHANCED_OPEN -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    network.setSecurityParams(WifiConfiguration.SECURITY_TYPE_OWE)
                } else {
                    network.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
                }
            }
            else -> network.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
        }
        val known = saved().any { it.ssid == ssid }
        val id = wifi.addNetwork(network)
        if (id == NO_NETWORK) return@withContext "Android would not save this network."
        val problem = switchTo(id, ssid)
        if (problem != null && !known) wifi.removeNetwork(id)
        problem
    }

    suspend fun connect(network: SavedNetwork): String? = withContext(Dispatchers.IO) {
        if (!canManage) return@withContext NOT_OWNER
        switchTo(network.id, network.ssid)?.let { "$it To type a new password, forget it under Saved networks first." }
    }

    fun forget(network: SavedNetwork): String? = when {
        !canManage -> NOT_OWNER
        wifi.removeNetwork(network.id) -> null
        else -> "Android would not forget ${network.ssid}."
    }

    private suspend fun switchTo(id: Int, ssid: String): String? {
        wifi.disconnect()
        if (!wifi.enableNetwork(id, true)) return "Android would not switch to $ssid."
        wifi.reconnect()
        val joined = withTimeoutOrNull(JOIN_TIMEOUT_MS) {
            while (link()?.let { it.networkId == id || it.ssid == ssid } != true) delay(JOIN_POLL_MS)
            true
        }
        return if (joined == true) null else "Could not join $ssid. Check the password and how far away the router is."
    }

    private fun sightings(): List<WifiSighting> = try {
        wifi.scanResults.orEmpty().map { WifiSighting(it.SSID.orEmpty(), it.level, wifiSecurity(it.capabilities.orEmpty())) }
    } catch (_: SecurityException) {
        emptyList()
    }

    private companion object {
        const val RESCAN_MS = 30_000L
        const val JOIN_TIMEOUT_MS = 25_000L
        const val JOIN_POLL_MS = 500L
        const val NO_NETWORK = -1
        const val HEX_KEY_LENGTH = 64
    }
}
