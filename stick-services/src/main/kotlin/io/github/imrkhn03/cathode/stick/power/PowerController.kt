package io.github.imrkhn03.cathode.stick.power

import android.content.Context
import android.os.PowerManager
import io.github.imrkhn03.cathode.stick.admin.DevicePolicy
import io.github.imrkhn03.cathode.stick.input.InputEngine

/** Standby turns the phone's screen off, which also stops the picture going to the monitor. */
class PowerController(context: Context, private val policy: DevicePolicy, private val input: InputEngine) {
    private val power = context.getSystemService(PowerManager::class.java)

    val screenOn: Boolean get() = power.isInteractive

    fun standby(): Boolean = !power.isInteractive || policy.lockNow() || input.lockScreen()

    fun wake(): Boolean {
        if (power.isInteractive) return true
        @Suppress("DEPRECATION")
        val lock = power.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "cathode:wake",
        )
        lock.acquire(WAKE_HOLD_MS)
        return true
    }

    private companion object {
        const val WAKE_HOLD_MS = 3_000L
    }
}
