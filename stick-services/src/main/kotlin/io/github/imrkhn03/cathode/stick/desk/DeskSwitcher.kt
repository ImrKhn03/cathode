package io.github.imrkhn03.cathode.stick.desk

import android.content.ComponentName
import android.content.Context
import io.github.imrkhn03.cathode.automation.ActionSink
import io.github.imrkhn03.cathode.automation.Toast
import io.github.imrkhn03.cathode.automation.ToastQueue
import io.github.imrkhn03.cathode.pairing.BlobStore
import io.github.imrkhn03.cathode.social.DeskState
import io.github.imrkhn03.cathode.social.DeskStep
import io.github.imrkhn03.cathode.social.switchTo
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.DisplayStrategy
import io.github.imrkhn03.cathode.stick.input.CathodeAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Desk mode: the same monitor becomes a Samsung DeX desktop, and the TV comes back afterwards with the app
 * that was open. Android gives apps no way to start or stop DeX, so the TV opens DeX's own launcher where it
 * is installed and says where to switch otherwise.
 */
class DeskSwitcher(
    private val context: Context,
    private val runtime: StickRuntime,
    private val sink: ActionSink,
    private val toasts: ToastQueue,
    private val store: BlobStore,
) {
    private val mutex = Mutex()
    private val state = MutableStateFlow(load())
    private var tvApp: String? = null

    val desk: StateFlow<DeskState> = state.asStateFlow()

    /** DeX is a Samsung feature: elsewhere there is no desk to switch to. */
    val available: Boolean get() = dexLauncher() != null || runtime.displays.displays.value.dexActive

    suspend fun switchTo(target: DeskState): Boolean = mutex.withLock {
        val change = state.value.switchTo(target)
        if (change.steps.isEmpty()) return@withLock true
        for (step in change.steps) run(step)
        state.value = change.state
        store.write(change.state.name.encodeToByteArray())
        true
    }

    private suspend fun run(step: DeskStep) {
        when (step) {
            DeskStep.PAUSE_PLAYBACK -> sink.pause()
            DeskStep.REMEMBER_TV_APP -> tvApp = CathodeAccessibilityService.foregroundApp.value
            DeskStep.RELEASE_HOME_SCREEN -> runtime.policy.releaseHome()
            DeskStep.CLEAR_DISPLAY_OVERRIDE -> runtime.displays.clearMirrorOverride()
            DeskStep.START_DEX -> startDex()
            DeskStep.STOP_DEX -> if (runtime.displays.displays.value.dexActive) {
                toasts.post(Toast(id = "desk:stop", title = "Leave DeX from its taskbar", body = "The TV comes back on the monitor when DeX closes"))
            }
            DeskStep.APPLY_DISPLAY_OVERRIDE -> if (runtime.displays.displays.value.strategy == DisplayStrategy.MIRROR) {
                runtime.displays.applyMirrorOverride()
            }
            DeskStep.TAKE_HOME_SCREEN -> runtime.policy.takeHome(ComponentName(context, runtime.activities.tv))
            DeskStep.RESUME_TV_APP -> {
                val app = tvApp
                tvApp = null
                if (app == null) withContext(Dispatchers.Main) { runtime.displays.showLauncher() } else runtime.device.launch(app)
            }
        }
    }

    private suspend fun startDex() {
        val launcher = dexLauncher()
        val opened = launcher != null && withContext(Dispatchers.Main) { runtime.displays.launchOnTv(launcher) }
        if (!opened) {
            toasts.post(Toast(id = "desk:start", title = "Start DeX from the phone's quick panel", body = "Use mirror touch on your remote to reach it"))
        }
    }

    private fun dexLauncher() = DEX_LAUNCHERS.firstNotNullOfOrNull { context.packageManager.getLaunchIntentForPackage(it) }

    private fun load(): DeskState = store.read()?.decodeToString()?.let { saved -> DeskState.entries.firstOrNull { it.name == saved } } ?: DeskState.TV

    private companion object {
        val DEX_LAUNCHERS = listOf("com.sec.android.app.desktoplauncher")
    }
}
