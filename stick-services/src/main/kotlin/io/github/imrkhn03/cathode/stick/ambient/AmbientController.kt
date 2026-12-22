package io.github.imrkhn03.cathode.stick.ambient

import android.content.Context
import android.content.Intent
import io.github.imrkhn03.cathode.automation.IdleState
import io.github.imrkhn03.cathode.protocol.RemoteKey
import io.github.imrkhn03.cathode.stick.StickRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** Moves the TV between awake, ambient and standby as the idle ladder says, and lets any key wake it. */
class AmbientController internal constructor(private val context: Context, private val runtime: StickRuntime) {
    private val showing = MutableStateFlow(false)
    private val leave = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val onScreen: StateFlow<Boolean> get() = showing

    /** Ambient mode listens to this and closes. */
    val dismissals: SharedFlow<Unit> get() = leave

    fun shown(on: Boolean) {
        showing.value = on
    }

    /**
     * True when the key only woke the TV from ambient mode and should do nothing else. Volume and media keys
     * still act, so music playing under ambient mode can be turned down without waking the screen.
     */
    fun wakeFor(key: RemoteKey): Boolean {
        if (!showing.value || key in PASS_THROUGH) return false
        leave.tryEmit(Unit)
        return true
    }

    fun preview(): Boolean = show()

    suspend fun run() {
        runtime.features.idle.state.collect { state ->
            withContext(Dispatchers.Main) {
                when (state) {
                    IdleState.AWAKE -> leave.tryEmit(Unit)
                    IdleState.AMBIENT -> if (runtime.power.screenOn) show()
                    IdleState.STANDBY -> {
                        leave.tryEmit(Unit)
                        if (runtime.power.screenOn) runtime.power.standby()
                    }
                }
            }
        }
    }

    private fun show(): Boolean {
        val target = runtime.activities.ambient ?: return false
        if (showing.value) return true
        return runtime.displays.launchOnTv(Intent(context, target))
    }

    private companion object {
        val PASS_THROUGH = setOf(
            RemoteKey.VOLUME_UP, RemoteKey.VOLUME_DOWN, RemoteKey.MUTE, RemoteKey.PLAY_PAUSE,
            RemoteKey.NEXT, RemoteKey.PREVIOUS, RemoteKey.REWIND, RemoteKey.FAST_FORWARD,
        )
    }
}
