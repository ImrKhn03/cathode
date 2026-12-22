package io.github.imrkhn03.cathode

import io.github.imrkhn03.cathode.tv.putio.PutIoActivity
import io.github.imrkhn03.cathode.tv.ambient.AmbientActivity
import io.github.imrkhn03.cathode.tv.web.WebAppActivity
import io.github.imrkhn03.cathode.tv.player.PlayerActivity
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import io.github.imrkhn03.cathode.remote.RemoteRuntime
import io.github.imrkhn03.cathode.remote.RemoteRuntimeOwner
import io.github.imrkhn03.cathode.stick.StickActivities
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.StickRuntimeOwner
import io.github.imrkhn03.cathode.stick.core.RolePreference
import io.github.imrkhn03.cathode.tv.TvActivity
import io.github.imrkhn03.cathode.tv.overlay.TvOverlayWindow
import io.github.imrkhn03.cathode.tv.panel.PanelActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class CathodeApp : Application(), StickRuntimeOwner, RemoteRuntimeOwner {
    override val stick: StickRuntime by lazy {
        StickRuntime(
            context = this,
            activities = StickActivities(
                tv = TvActivity::class.java,
                entry = EntryActivity::class.java,
                panel = PanelActivity::class.java,
                player = PlayerActivity::class.java,
                web = WebAppActivity::class.java,
                ambient = AmbientActivity::class.java,
                putIo = PutIoActivity::class.java,
            ),
            admin = ComponentName(this, AdminReceiver::class.java),
        ).also { it.overlays = TvOverlayWindow(it) }
    }

    override val remote: RemoteRuntime by lazy {
        RemoteRuntime(this) { activity ->
            stick.scope.launch(Dispatchers.Main) {
                remote.controller.disconnect()
                stick.settings.setRole(RolePreference.TV)
                activity.startActivity(Intent(activity, EntryActivity::class.java))
                activity.finish()
            }
        }
    }
}
