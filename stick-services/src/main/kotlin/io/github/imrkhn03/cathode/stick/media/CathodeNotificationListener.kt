package io.github.imrkhn03.cathode.stick.media

import android.service.notification.NotificationListenerService
import io.github.imrkhn03.cathode.stick.stick

/** Android only lets an app see other apps' media sessions while it holds notification access. */
class CathodeNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        instance = this
        stick.media.start()
    }

    override fun onListenerDisconnected() {
        instance = null
    }

    companion object {
        @Volatile
        var instance: CathodeNotificationListener? = null
            private set
    }
}
