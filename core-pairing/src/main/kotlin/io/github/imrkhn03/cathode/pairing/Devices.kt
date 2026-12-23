package io.github.imrkhn03.cathode.pairing

import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.RemoteKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
enum class DeviceRole { OWNER, HOUSEHOLD, GUEST }

enum class Permission { NAVIGATE, PLAYBACK, TEXT, LAUNCH, POWER, READ, SCREEN, SOCIAL, MANAGE }

private val GUEST_PERMISSIONS = setOf(Permission.NAVIGATE, Permission.PLAYBACK, Permission.READ, Permission.SOCIAL)

private val PLAYBACK_KEYS = setOf(
    RemoteKey.PLAY_PAUSE,
    RemoteKey.REWIND,
    RemoteKey.FAST_FORWARD,
    RemoteKey.NEXT,
    RemoteKey.PREVIOUS,
    RemoteKey.VOLUME_UP,
    RemoteKey.VOLUME_DOWN,
    RemoteKey.MUTE,
)

fun DeviceRole.allows(permission: Permission): Boolean = when (this) {
    DeviceRole.OWNER, DeviceRole.HOUSEHOLD -> true
    DeviceRole.GUEST -> permission in GUEST_PERMISSIONS
}

/** Null for [Command.Call], whose permission the called feature decides. */
fun Command.permission(): Permission? = when (this) {
    is Command.Key -> if (key in PLAYBACK_KEYS) Permission.PLAYBACK else Permission.NAVIGATE
    is Command.Pointer, is Command.Click, is Command.Scroll, is Command.TapAt, is Command.SwipeAt -> Permission.NAVIGATE
    is Command.Seek, is Command.SeekBy, is Command.Speed -> Permission.PLAYBACK
    is Command.Text, is Command.Edit -> Permission.TEXT
    is Command.Launch, is Command.Open -> Permission.LAUNCH
    is Command.Power -> Permission.POWER
    is Command.Preview -> Permission.SCREEN
    Command.ListApps, is Command.AppIcon, Command.GetStatus, Command.GetNowPlaying, Command.Artwork -> Permission.READ
    is Command.Call -> null
}

@Serializable
data class PairedDevice(
    val id: String,
    val name: String,
    val role: DeviceRole,
    val key: String,
    val pairedAtMs: Long,
    val tag: String = "",
) {
    fun keyBytes(): ByteArray = Crypto.decode(key)
}

/** Durable bytes. The Android side encrypts them with a Keystore key before they reach disk. */
interface BlobStore {
    fun read(): ByteArray?
    fun write(bytes: ByteArray)
}

class DeviceRegistry(private val store: BlobStore) {
    private val lock = Any()
    private val state = MutableStateFlow(load())

    val devices: StateFlow<List<PairedDevice>> get() = state

    fun find(id: String): PairedDevice? = state.value.firstOrNull { it.id == id }

    /**
     * The first remote to pair owns the TV. Later ones join the household until the owner changes that.
     * A remote names itself with [tag], so one that pairs again replaces its earlier entry and keeps its role.
     */
    fun add(name: String, deviceKey: ByteArray, nowMs: Long, tag: String = ""): PairedDevice = synchronized(lock) {
        val current = state.value
        val earlier = if (tag.isEmpty()) emptyList() else current.filter { it.tag == tag }
        val device = PairedDevice(
            id = deviceIdFor(deviceKey),
            name = name,
            role = earlier.minOfOrNull { it.role }
                ?: if (current.none { it.role == DeviceRole.OWNER }) DeviceRole.OWNER else DeviceRole.HOUSEHOLD,
            key = Crypto.encode(deviceKey),
            pairedAtMs = nowMs,
            tag = tag,
        )
        save(current.filterNot { it.id == device.id || it in earlier } + device)
        device
    }

    fun remove(id: String) = synchronized(lock) {
        save(state.value.filterNot { it.id == id })
    }

    fun setRole(id: String, role: DeviceRole) = synchronized(lock) {
        save(state.value.map { if (it.id == id) it.copy(role = role) else it })
    }

    private fun save(devices: List<PairedDevice>) {
        store.write(json.encodeToString(serializer, devices).encodeToByteArray())
        state.value = devices
    }

    private fun load(): List<PairedDevice> {
        val bytes = store.read() ?: return emptyList()
        return try {
            json.decodeFromString(serializer, bytes.decodeToString())
        } catch (_: SerializationException) {
            emptyList()
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        val serializer = ListSerializer(PairedDevice.serializer())
    }
}
