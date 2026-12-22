package io.github.imrkhn03.cathode.stick.admin

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings

class DevicePolicy(private val context: Context, private val admin: ComponentName) {
    private val manager = context.getSystemService(DevicePolicyManager::class.java)

    val isDeviceOwner: Boolean get() = manager.isDeviceOwnerApp(context.packageName)

    val isAdmin: Boolean get() = manager.isAdminActive(admin)

    fun lockNow(): Boolean {
        if (!isAdmin) return false
        manager.lockNow()
        return true
    }

    /**
     * Makes the phone behave like an appliance: no lock screen, Cathode as the home app, awake while
     * powered, and the runtime permissions the stick needs granted without a dialog nobody can tap.
     */
    fun applyStickPolicies(home: ComponentName) {
        if (!isDeviceOwner) return
        manager.setKeyguardDisabled(admin, true)
        takeHome(home)
        val plugged = BatteryManager.BATTERY_PLUGGED_AC or BatteryManager.BATTERY_PLUGGED_USB or
            BatteryManager.BATTERY_PLUGGED_WIRELESS
        manager.setGlobalSetting(admin, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, plugged.toString())
        for (permission in runtimePermissions()) {
            manager.setPermissionGrantState(
                admin,
                context.packageName,
                permission,
                DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
            )
        }
    }

    /** Makes [home] the home screen whatever else is installed. */
    fun takeHome(home: ComponentName) {
        if (!isDeviceOwner) return
        val homeFilter = IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        manager.addPersistentPreferredActivity(admin, homeFilter, home)
    }

    /** Lets another home screen, such as DeX's, take over until [takeHome]. */
    fun releaseHome() {
        if (isDeviceOwner) manager.clearPackagePersistentPreferredActivities(admin, context.packageName)
    }

    /** Hands the phone back: Cathode stops being Device Owner and can then be uninstalled normally. */
    fun release() {
        if (!isDeviceOwner) return
        manager.clearPackagePersistentPreferredActivities(admin, context.packageName)
        manager.setKeyguardDisabled(admin, false)
        @Suppress("DEPRECATION")
        manager.clearDeviceOwnerApp(context.packageName)
    }

    private fun runtimePermissions(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.READ_MEDIA_IMAGES)
            add(Manifest.permission.READ_MEDIA_VIDEO)
            add(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        add(Manifest.permission.READ_CALENDAR)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.CAMERA)
        add(Manifest.permission.RECORD_AUDIO)
    }
}
