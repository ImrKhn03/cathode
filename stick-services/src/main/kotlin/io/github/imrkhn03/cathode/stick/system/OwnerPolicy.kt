package io.github.imrkhn03.cathode.stick.system

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import io.github.imrkhn03.cathode.stick.admin.DevicePolicy
import io.github.imrkhn03.cathode.stick.admin.SecureSettings

const val NOT_OWNER = "This works once Cathode owns the phone. Run scripts/provision.sh from a computer."
const val NO_SECURE_SETTINGS = "This needs secure settings access. Run scripts/provision.sh from a computer."

/** Every call here and in the controls built on it returns null when it worked, or one sentence saying what stopped it. */
class OwnerPolicy(private val context: Context, private val policy: DevicePolicy) {
    val manager: DevicePolicyManager = context.getSystemService(DevicePolicyManager::class.java)

    val isOwner: Boolean get() = policy.isDeviceOwner

    val admin: ComponentName?
        get() = manager.activeAdmins?.firstOrNull { it.packageName == context.packageName }?.takeIf { isOwner }

    inline fun attempt(call: DevicePolicyManager.(ComponentName) -> Unit): String? {
        val admin = admin ?: return NOT_OWNER
        return try {
            manager.call(admin)
            null
        } catch (e: SecurityException) {
            "Android refused: ${e.message ?: "no reason given"}"
        } catch (e: IllegalStateException) {
            "Android cannot do that right now: ${e.message ?: "no reason given"}"
        } catch (e: IllegalArgumentException) {
            "Android did not accept that: ${e.message ?: "no reason given"}"
        } catch (_: UnsupportedOperationException) {
            "This phone does not support it."
        }
    }

    fun granted(permissions: List<String>): Boolean =
        permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    fun grantSelf(permissions: List<String>): Boolean {
        if (granted(permissions)) return true
        val admin = admin ?: return false
        for (permission in permissions) {
            try {
                manager.setPermissionGrantState(
                    admin,
                    context.packageName,
                    permission,
                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
                )
            } catch (_: SecurityException) {
                return false
            }
        }
        return granted(permissions)
    }

    fun turnLocationOn(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return attempt { setLocationEnabled(it, true) } == null
    }
}

class SettingsAccess(context: Context, private val secure: SecureSettings) {
    private val resolver = context.contentResolver

    fun global(name: String): String? = read { Settings.Global.getString(resolver, name) }

    fun system(name: String): String? = read { Settings.System.getString(resolver, name) }

    fun putGlobal(name: String, value: String): Boolean = write { Settings.Global.putString(resolver, name, value) }

    fun putSystem(name: String, value: String): Boolean = write { Settings.System.putString(resolver, name, value) }

    private inline fun read(get: () -> String?): String? = try {
        get()
    } catch (_: SecurityException) {
        null
    }

    private inline fun write(put: () -> Boolean): Boolean {
        if (!secure.granted) return false
        return try {
            put()
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}
