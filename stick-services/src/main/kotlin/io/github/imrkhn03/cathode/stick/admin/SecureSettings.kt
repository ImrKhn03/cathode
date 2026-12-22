package io.github.imrkhn03.cathode.stick.admin

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.inputmethod.InputMethodManager

/**
 * Switches on Cathode's own accessibility service and keyboard without a trip through system Settings.
 * Works once `adb shell pm grant <package> android.permission.WRITE_SECURE_SETTINGS` has run. Every call
 * returns false instead of throwing when this Android build will not allow it.
 */
class SecureSettings(private val context: Context) {
    private val resolver get() = context.contentResolver
    private val inputMethods = context.getSystemService(InputMethodManager::class.java)

    val granted: Boolean
        get() = context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    fun enableAccessibilityService(service: ComponentName): Boolean = write {
        val setting = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        val entry = service.flattenToString()
        val current = Settings.Secure.getString(resolver, setting).orEmpty().split(':').filter { it.isNotEmpty() }
        if (entry !in current) Settings.Secure.putString(resolver, setting, (current + entry).joinToString(":"))
        Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
    }

    fun enableNotificationListener(service: ComponentName): Boolean = write {
        val entry = service.flattenToString()
        val current = Settings.Secure.getString(resolver, NOTIFICATION_LISTENERS).orEmpty().split(':').filter { it.isNotEmpty() }
        if (entry !in current) Settings.Secure.putString(resolver, NOTIFICATION_LISTENERS, (current + entry).joinToString(":"))
    }

    /**
     * The list of enabled keyboards is rebuilt from the public API because Android 14 and later refuse to
     * let apps read the setting itself.
     */
    fun selectInputMethod(service: ComponentName): Boolean = write {
        val id = service.flattenToShortString()
        val enabled = inputMethods.enabledInputMethodList.map { it.id }
        if (id !in enabled) {
            Settings.Secure.putString(resolver, Settings.Secure.ENABLED_INPUT_METHODS, (enabled + id).joinToString(":"))
        }
        Settings.Secure.putString(resolver, Settings.Secure.DEFAULT_INPUT_METHOD, id)
    }

    fun isInputMethodSelected(service: ComponentName): Boolean {
        val id = service.flattenToShortString()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return inputMethods.currentInputMethodInfo?.id == id
        }
        return Settings.Secure.getString(resolver, Settings.Secure.DEFAULT_INPUT_METHOD) == id
    }

    /** Lets the display code reach the window manager calls that `wm size` uses. Read at process start. */
    fun allowHiddenApis(): Boolean = write { Settings.Global.putInt(resolver, HIDDEN_API_POLICY, 1) }

    private inline fun write(change: () -> Unit): Boolean {
        if (!granted) return false
        return try {
            change()
            true
        } catch (_: SecurityException) {
            false
        }
    }

    private companion object {
        const val HIDDEN_API_POLICY = "hidden_api_policy"
        const val NOTIFICATION_LISTENERS = "enabled_notification_listeners"
    }
}
