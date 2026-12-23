package io.github.imrkhn03.cathode.stick.shell

import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel

/**
 * Sees every app screen the phone is about to start, as `am monitor` does, and may stop one. Android lets
 * only the shell user do this, and has no public class for it, so the calls are answered by hand.
 * [allow] runs inside the system's own call while it holds its window lock, so it must answer at once.
 * The system drops the watcher by itself when this process ends.
 */
internal class StartWatcher(private val allow: (packageName: String, link: String?) -> Boolean) : Binder() {
    private val stub = Class.forName("$WATCHER\$Stub")
    private val starting = code("activityStarting")
    private val resuming = code("activityResuming")
    private val crashed = code("appCrashed")
    private val slow = setOf(code("appEarlyNotResponding"), code("appNotResponding"))
    private val systemStuck = code("systemNotResponding")

    fun install() {
        val manager = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)
        val watcher = stub.getMethod("asInterface", IBinder::class.java).invoke(null, this)
        Class.forName("android.app.IActivityManager")
            .getMethod("setActivityController", Class.forName(WATCHER), Boolean::class.javaPrimitiveType)
            .invoke(manager, watcher, false)
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        val answer = when (code) {
            starting -> {
                data.enforceInterface(WATCHER)
                val intent = if (data.readInt() != 0) Intent.CREATOR.createFromParcel(data) else null
                val packageName = data.readString().orEmpty()
                if (allow(packageName, intent?.dataString)) YES else NO
            }
            resuming, crashed -> YES
            in slow -> CARRY_ON
            systemStuck -> LET_THE_SYSTEM_DECIDE
            else -> return super.onTransact(code, data, reply, flags)
        }
        reply?.writeNoException()
        reply?.writeInt(answer)
        return true
    }

    private fun code(method: String): Int =
        stub.getDeclaredField("TRANSACTION_$method").apply { isAccessible = true }.getInt(null)

    private companion object {
        const val WATCHER = "android.app.IActivityController"
        const val YES = 1
        const val NO = 0
        const val CARRY_ON = 0
        const val LET_THE_SYSTEM_DECIDE = -1
    }
}
