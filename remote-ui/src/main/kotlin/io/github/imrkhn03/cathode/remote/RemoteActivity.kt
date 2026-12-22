package io.github.imrkhn03.cathode.remote

import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.remote.client.Connection

class RemoteActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val runtime = remote
        if (savedInstanceState == null && runtime.lastTv == null) {
            runtime.lastTv = runtime.store.tvs.value.lastOrNull()
        }
        val becomeTv = runtime.useAsTv?.let { become -> { become(this) } }
        setContent { RemoteApp(runtime, onUseAsTv = becomeTv) }
    }

    override fun onStart() {
        super.onStart()
        val runtime = remote
        runtime.discovery.start()
        runtime.shown(true)
        val tv = runtime.lastTv
        if (tv != null && runtime.controller.connection.value is Connection.Idle) runtime.controller.connect(tv)
    }

    override fun onStop() {
        val runtime = remote
        runtime.discovery.stop()
        if (!isChangingConfigurations) runtime.shown(false)
        super.onStop()
    }

    /** The phone's own volume buttons turn the TV up and down while it is connected. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val key = when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> RemoteKey.VOLUME_UP
            KeyEvent.KEYCODE_VOLUME_DOWN -> RemoteKey.VOLUME_DOWN
            else -> return super.onKeyDown(keyCode, event)
        }
        val controller = remote.controller
        if (controller.connection.value !is Connection.Connected) return super.onKeyDown(keyCode, event)
        controller.send(Command.Key(key))
        return true
    }
}
