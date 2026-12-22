package io.github.imrkhn03.cathode.web

import io.github.imrkhn03.cathode.pairing.DeviceRole
import kotlinx.serialization.Serializable

@Serializable
data class RemoteInfo(val id: String, val name: String, val role: DeviceRole, val pairedAtMs: Long, val connected: Boolean)

@Serializable
data class HookResult(val ok: Boolean, val message: String = "")

@Serializable
data class UpdateStatus(val currentVersion: String, val offer: UpdateOffer? = null)

/** What the admin page needs from the Android side. Every call here was made by a signed-in owner. */
interface WebHooks {
    suspend fun remotes(): List<RemoteInfo>

    suspend fun revokeRemote(id: String): Boolean

    suspend fun installAdapter(json: String): HookResult

    /** Null when this TV has nothing to back up. */
    suspend fun exportBackup(): ByteArray?

    suspend fun restoreBackup(bytes: ByteArray): HookResult

    suspend fun checkForUpdate(): UpdateStatus

    suspend fun installUpdate(): HookResult

    suspend fun reboot(): Boolean

    /** A web guest's last socket closed, so features can stop waiting on them. */
    suspend fun guestLeft(deviceId: String) {}
}
