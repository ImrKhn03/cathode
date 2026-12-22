package io.github.imrkhn03.cathode.stick

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.imrkhn03.cathode.stick.core.AppRole
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val runtime = context.stick
        val pending = goAsync()
        runtime.scope.launch {
            try {
                if (StickService.role(runtime) != AppRole.REMOTE) StickService.start(context)
            } finally {
                pending.finish()
            }
        }
    }
}
