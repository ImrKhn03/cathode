package io.github.imrkhn03.cathode.stick.system

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import io.github.imrkhn03.cathode.stick.core.DEFAULT_SPEED_TEST_URL
import io.github.imrkhn03.cathode.stick.core.PrivateDns
import io.github.imrkhn03.cathode.stick.core.isValidHostname
import io.github.imrkhn03.cathode.stick.core.megabitsPerSecond
import io.github.imrkhn03.cathode.stick.core.privateDnsMode
import io.github.imrkhn03.cathode.stick.core.speedTestUrlProblem
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

data class NetworkFacts(val online: Boolean, val wifi: Boolean, val address: String?, val rssi: Int?)

data class SpeedReading(val mbps: Double, val bytes: Long, val finished: Boolean, val problem: String? = null)

data class PrivateDnsState(val mode: PrivateDns, val host: String?)

class NetworkControl internal constructor(
    context: Context,
    private val owner: OwnerPolicy,
    private val settings: SettingsAccess,
    private val store: SystemStore,
) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    val speedTestUrl: Flow<String> = store.data.map { it[SystemStore.SPEED_TEST_URL] ?: DEFAULT_SPEED_TEST_URL }

    fun facts(): NetworkFacts {
        val network = connectivity.activeNetwork
        val capabilities = connectivity.getNetworkCapabilities(network)
        val address = connectivity.getLinkProperties(network)?.linkAddresses
            ?.map { it.address }
            ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
        val rssi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            capabilities?.signalStrength?.takeIf { it != Int.MIN_VALUE }
        } else {
            null
        }
        return NetworkFacts(
            online = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            wifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
            address = address,
            rssi = rssi,
        )
    }

    suspend fun setSpeedTestUrl(url: String): String? {
        val trimmed = url.trim()
        speedTestUrlProblem(trimmed)?.let { return it }
        store.put(SystemStore.SPEED_TEST_URL, trimmed)
        return null
    }

    fun speedTest(url: String): Flow<SpeedReading> = flow {
        speedTestUrlProblem(url)?.let {
            emit(SpeedReading(0.0, 0, finished = true, problem = it))
            return@flow
        }
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = SPEED_TIMEOUT_MS
                readTimeout = SPEED_TIMEOUT_MS
                useCaches = false
            }
            if (connection.responseCode !in 200..299) {
                emit(SpeedReading(0.0, 0, finished = true, problem = "The server answered ${connection.responseCode}."))
                return@flow
            }
            connection.inputStream.use { input ->
                val buffer = ByteArray(SPEED_BUFFER_BYTES)
                val started = SystemClock.elapsedRealtime()
                var reported = started
                var bytes = 0L
                while (true) {
                    val read = input.read(buffer)
                    val now = SystemClock.elapsedRealtime()
                    if (read < 0 || now - started >= SPEED_RUN_MS) {
                        bytes += maxOf(read, 0)
                        emit(SpeedReading(megabitsPerSecond(bytes, now - started), bytes, finished = true))
                        break
                    }
                    bytes += read
                    if (now - reported >= SPEED_REPORT_MS) {
                        reported = now
                        emit(SpeedReading(megabitsPerSecond(bytes, now - started), bytes, finished = false))
                    }
                }
            }
        } catch (e: IOException) {
            emit(SpeedReading(0.0, 0, finished = true, problem = "Could not reach the server: ${e.message ?: e.javaClass.simpleName}"))
        } finally {
            connection?.disconnect()
        }
    }.flowOn(Dispatchers.IO)

    fun privateDns(): PrivateDnsState {
        val admin = owner.admin
        if (admin != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val mode = when (owner.manager.getGlobalPrivateDnsMode(admin)) {
                DevicePolicyManager.PRIVATE_DNS_MODE_OFF -> PrivateDns.OFF
                DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME -> PrivateDns.HOSTNAME
                else -> PrivateDns.AUTOMATIC
            }
            return PrivateDnsState(mode, owner.manager.getGlobalPrivateDnsHost(admin))
        }
        return PrivateDnsState(privateDnsMode(settings.global(DNS_MODE)), settings.global(DNS_HOST))
    }

    /** Android looks the provider up on the network before accepting it, and refuses to do that on the main thread. */
    suspend fun setPrivateDns(mode: PrivateDns, host: String = ""): String? = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return@withContext "Private DNS needs Android 9 or newer."
        if (mode == PrivateDns.HOSTNAME && !isValidHostname(host)) {
            return@withContext "Type the provider's name, such as dns.google."
        }
        when {
            owner.isOwner && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mode != PrivateDns.OFF ->
                setThroughOwner(mode, host)
            !settings.putGlobal(DNS_MODE, settingFor(mode)) -> if (owner.isOwner) NO_SECURE_SETTINGS else NOT_OWNER
            mode == PrivateDns.HOSTNAME && !settings.putGlobal(DNS_HOST, host) -> NO_SECURE_SETTINGS
            else -> null
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun setThroughOwner(mode: PrivateDns, host: String): String? {
        var result = DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR
        val refused = owner.attempt { admin ->
            result = if (mode == PrivateDns.HOSTNAME) {
                setGlobalPrivateDnsModeSpecifiedHost(admin, host)
            } else {
                setGlobalPrivateDnsModeOpportunistic(admin)
            }
        }
        return refused ?: when (result) {
            DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR -> null
            DevicePolicyManager.PRIVATE_DNS_SET_ERROR_HOST_NOT_SERVING -> "$host does not answer private DNS requests."
            else -> "Android could not change private DNS."
        }
    }

    private fun settingFor(mode: PrivateDns): String = when (mode) {
        PrivateDns.OFF -> "off"
        PrivateDns.AUTOMATIC -> "opportunistic"
        PrivateDns.HOSTNAME -> "hostname"
    }

    private companion object {
        const val DNS_MODE = "private_dns_mode"
        const val DNS_HOST = "private_dns_specifier"
        const val SPEED_TIMEOUT_MS = 8_000
        const val SPEED_RUN_MS = 8_000L
        const val SPEED_REPORT_MS = 400L
        const val SPEED_BUFFER_BYTES = 64 * 1024
    }
}
