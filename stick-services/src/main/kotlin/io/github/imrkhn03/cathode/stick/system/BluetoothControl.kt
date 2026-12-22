package io.github.imrkhn03.cathode.stick.system

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import io.github.imrkhn03.cathode.stick.core.AccessoryKind
import io.github.imrkhn03.cathode.stick.core.accessoryKind
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn

data class Accessory(
    val address: String,
    val name: String,
    val kind: AccessoryKind,
    val paired: Boolean,
    val pairing: Boolean,
    val connected: Boolean,
)

data class BluetoothState(
    val on: Boolean = false,
    val scanning: Boolean = false,
    val paired: List<Accessory> = emptyList(),
    val nearby: List<Accessory> = emptyList(),
)

@SuppressLint("MissingPermission")
class BluetoothControl(private val context: Context) {
    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val profiles = ConcurrentHashMap<Int, BluetoothProfile>()

    val supported: Boolean get() = adapter != null

    val permissions: List<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
    } else {
        listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    fun watch(): Flow<BluetoothState> = callbackFlow {
        val adapter = adapter ?: run {
            close()
            return@callbackFlow
        }
        val found = LinkedHashMap<String, BluetoothDevice>()
        val linked = HashSet<String>()

        fun read(): BluetoothState {
            val connected = linked + profiles.values.flatMap { profile -> profile.connectedDevices.map { it.address } }
            val bonded = if (adapter.isEnabled) adapter.bondedDevices.orEmpty() else emptySet()
            return BluetoothState(
                on = adapter.isEnabled,
                scanning = adapter.isEnabled && adapter.isDiscovering,
                paired = bonded.map { describe(it, connected) }.sortedBy { it.name.lowercase() },
                nearby = found.values
                    .filter { device -> device.name != null && bonded.none { it.address == device.address } }
                    .map { describe(it, connected) },
            )
        }

        fun publish() {
            trySend(
                try {
                    read()
                } catch (_: SecurityException) {
                    BluetoothState(on = adapter.isEnabled)
                },
            )
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                when (intent.action) {
                    BluetoothDevice.ACTION_FOUND, BluetoothDevice.ACTION_NAME_CHANGED ->
                        device?.let { found[it.address] = it }
                    BluetoothDevice.ACTION_ACL_CONNECTED -> device?.let { linked += it.address }
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> device?.let { linked -= it.address }
                    BluetoothAdapter.ACTION_DISCOVERY_STARTED -> found.clear()
                }
                publish()
            }
        }
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                profiles[profile] = proxy
                publish()
            }

            override fun onServiceDisconnected(profile: Int) {
                profiles.remove(profile)
            }
        }
        val events = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothDevice.ACTION_NAME_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, events, ContextCompat.RECEIVER_EXPORTED)
        for (profile in WATCHED_PROFILES) adapter.getProfileProxy(context, listener, profile)
        publish()
        awaitClose {
            context.unregisterReceiver(receiver)
            stopScan()
            for ((profile, proxy) in profiles) adapter.closeProfileProxy(profile, proxy)
            profiles.clear()
        }
    }.flowOn(Dispatchers.Main.immediate)

    fun setEnabled(on: Boolean): String? {
        val adapter = adapter ?: return NO_BLUETOOTH
        @Suppress("DEPRECATION")
        val asked = guarded { if (on) adapter.enable() else adapter.disable() }
        return if (asked) null else "Android keeps this switch for its own Bluetooth screen on this version."
    }

    fun scan(): String? {
        val adapter = adapter ?: return NO_BLUETOOTH
        return when {
            !adapter.isEnabled -> "Switch Bluetooth on first."
            guarded { adapter.isDiscovering || adapter.startDiscovery() } -> null
            else -> "Android would not start looking. Bluetooth access may be missing."
        }
    }

    fun stopScan() {
        guarded { adapter?.cancelDiscovery() == true }
    }

    fun pair(address: String): String? {
        val device = device(address) ?: return NO_BLUETOOTH
        stopScan()
        return if (guarded { device.createBond() }) null else "Android would not start pairing. Put the accessory in pairing mode and try again."
    }

    fun connect(address: String): String? {
        val device = device(address) ?: return NO_BLUETOOTH
        val asked = profiles.values.map { hidden(it, "connect", device) }.any { it }
        return if (asked) null else "Switch the accessory on and it reconnects by itself. Android keeps manual connecting for its own Bluetooth screen."
    }

    fun forget(address: String): String? {
        val device = device(address) ?: return NO_BLUETOOTH
        return if (hidden(device, "removeBond")) null else "Android keeps forgetting accessories for its own Bluetooth screen on this build."
    }

    private fun device(address: String): BluetoothDevice? = try {
        adapter?.getRemoteDevice(address)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun describe(device: BluetoothDevice, connected: Set<String>): Accessory = Accessory(
        address = device.address,
        name = device.name ?: device.address,
        kind = accessoryKind(device.bluetoothClass?.deviceClass ?: 0),
        paired = device.bondState == BluetoothDevice.BOND_BONDED,
        pairing = device.bondState == BluetoothDevice.BOND_BONDING,
        connected = device.address in connected,
    )

    private fun hidden(target: Any, name: String, vararg arguments: BluetoothDevice): Boolean = try {
        val types = Array(arguments.size) { BluetoothDevice::class.java }
        target.javaClass.getMethod(name, *types).invoke(target, *arguments) == true
    } catch (_: ReflectiveOperationException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private inline fun guarded(call: () -> Boolean): Boolean = try {
        call()
    } catch (_: SecurityException) {
        false
    }

    private companion object {
        const val NO_BLUETOOTH = "This phone has no Bluetooth."

        /** The input-device profile has no public constant; 4 is its number on every Android version. */
        const val HID_HOST = 4
        val WATCHED_PROFILES = listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET, HID_HOST)
    }
}
