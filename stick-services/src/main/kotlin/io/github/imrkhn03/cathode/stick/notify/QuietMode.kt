package io.github.imrkhn03.cathode.stick.notify

import android.Manifest
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.RequiresApi
import io.github.imrkhn03.cathode.stick.core.NotifyStanding
import io.github.imrkhn03.cathode.stick.core.appsToQuiet
import io.github.imrkhn03.cathode.stick.media.CathodeNotificationListener
import java.io.File

/**
 * Keeps notifications off the TV: Do Not Disturb with alarms only, which still lets media play, every notification
 * hidden while it is on, and the "Allow notifications?" question answered no in advance for apps that would ask.
 * [leave] puts back what it changed.
 */
class QuietMode(private val context: Context, private val admin: ComponentName) {
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val policy = context.getSystemService(DevicePolicyManager::class.java)
    private val answered = File(context.filesDir, "quiet-answered.txt")
    private val saved = File(context.filesDir, "quiet-saved.txt")

    /** Null when everything is quiet, otherwise what is still missing. */
    fun enter(): String? {
        answerInAdvance()
        return silence()
    }

    fun leave() {
        restoreFilter()
        if (!policy.isDeviceOwnerApp(context.packageName) || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        for (packageName in answeredPackages()) {
            policy.setPermissionGrantState(
                admin,
                packageName,
                Manifest.permission.POST_NOTIFICATIONS,
                DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT,
            )
        }
        answered.delete()
    }

    /** Covers apps installed while the TV is on. */
    fun answerInAdvance() {
        if (!policy.isDeviceOwnerApp(context.packageName) || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val quiet = appsToQuiet(standings(), context.packageName)
        if (quiet.isEmpty()) return
        val done = quiet.filter { packageName ->
            policy.setPermissionGrantState(
                admin,
                packageName,
                Manifest.permission.POST_NOTIFICATIONS,
                DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED,
            )
        }
        answered.writeText((answeredPackages() + done).distinct().joinToString("\n"))
    }

    private fun silence(): String? {
        if (!notifications.isNotificationPolicyAccessGranted) return "Notification access is off, so Do Not Disturb cannot be turned on"
        if (!saved.exists()) {
            saved.writeText("${notifications.currentInterruptionFilter}\n${encode(notifications.notificationPolicy)}")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            notifications.setNotificationPolicy(NotificationManager.Policy(0, 0, 0, hiddenEffects()))
        }
        val listener = CathodeNotificationListener.instance
        if (listener != null) {
            listener.requestInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
        } else {
            notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
        }
        return null
    }

    private fun restoreFilter() {
        val lines = saved.takeIf { it.exists() }?.readLines() ?: return
        if (!notifications.isNotificationPolicyAccessGranted) return
        decode(lines.getOrNull(1))?.let(notifications::setNotificationPolicy)
        val filter = lines.firstOrNull()?.toIntOrNull() ?: NotificationManager.INTERRUPTION_FILTER_ALL
        notifications.setInterruptionFilter(filter)
        saved.delete()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun standings(): List<NotifyStanding> {
        val packages = context.packageManager
        val installed = packages.getInstalledPackages(PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
        return installed.map { info -> standing(info) }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun standing(info: PackageInfo): NotifyStanding {
        val index = info.requestedPermissions?.indexOf(Manifest.permission.POST_NOTIFICATIONS) ?: -1
        val granted = index >= 0 &&
            (info.requestedPermissionsFlags?.getOrNull(index) ?: 0) and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
        val fixed = index >= 0 && policy.getPermissionGrantState(admin, info.packageName, Manifest.permission.POST_NOTIFICATIONS) !=
            DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT
        return NotifyStanding(info.packageName, requested = index >= 0, granted = granted, fixed = fixed)
    }

    private fun answeredPackages(): List<String> =
        answered.takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() }.orEmpty()

    private fun encode(policy: NotificationManager.Policy): String =
        listOf(policy.priorityCategories, policy.priorityCallSenders, policy.priorityMessageSenders, policy.suppressedVisualEffects)
            .joinToString(",")

    private fun decode(line: String?): NotificationManager.Policy? {
        val parts = line?.split(",")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 4 } ?: return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            NotificationManager.Policy(parts[0], parts[1], parts[2], parts[3])
        } else {
            NotificationManager.Policy(parts[0], parts[1], parts[2])
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun hiddenEffects(): Int =
        NotificationManager.Policy.SUPPRESSED_EFFECT_FULL_SCREEN_INTENT or
            NotificationManager.Policy.SUPPRESSED_EFFECT_LIGHTS or
            NotificationManager.Policy.SUPPRESSED_EFFECT_PEEK or
            NotificationManager.Policy.SUPPRESSED_EFFECT_STATUS_BAR or
            NotificationManager.Policy.SUPPRESSED_EFFECT_BADGE or
            NotificationManager.Policy.SUPPRESSED_EFFECT_AMBIENT or
            NotificationManager.Policy.SUPPRESSED_EFFECT_NOTIFICATION_LIST
}
