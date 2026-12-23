package io.github.imrkhn03.cathode.stick.shell

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import io.github.imrkhn03.cathode.stick.core.AssistantState
import io.github.imrkhn03.cathode.stick.core.AssistantWatch
import io.github.imrkhn03.cathode.stick.core.ShellRequest
import io.github.imrkhn03.cathode.stick.core.assistantName
import io.github.imrkhn03.cathode.stick.core.assistantReport
import io.github.imrkhn03.cathode.stick.display.DisplayController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * The phone's own assistant, Gemini on most phones, shown on the TV. Android opens an assistant on the
 * phone's own screen, so only the privileged shell can bring it to the monitor, and it is the shell that
 * sees when the assistant has finished and can put it away.
 */
class PhoneAssistant internal constructor(
    private val context: Context,
    private val shell: ShellClient,
    private val displays: DisplayController,
    private val scope: CoroutineScope,
    private val playing: () -> Any?,
    private val lastInputMs: () -> Long,
) {
    private val state = MutableStateFlow<String?>(null)
    private val shownTask = MutableStateFlow<Int?>(null)
    private var watching: Job? = null

    /** True while the assistant is on the TV. It listens for itself then, so nothing else should hold the microphone. */
    val showing: Flow<Boolean> = shownTask.map { it != null }

    /** What the assistant is called, or null while it cannot be shown: no shell, or a phone without one. */
    val name: StateFlow<String?> = state.asStateFlow()

    /** Asks again now and then: a shell started before an update answers only once it is started again. */
    suspend fun run(): Nothing = shell.connected.collectLatest { connected ->
        if (!connected) state.value = null
        while (connected) {
            state.value = find()
            delay(RECHECK_MS)
        }
    }

    /** Null once the assistant is on the TV, or why it is not. It leaves again when it has done its work. */
    suspend fun open(): String? {
        val before = playing()
        val reply = shell.send(ShellRequest.Assistant(displays.targetDisplayId())) ?: return NO_SHELL
        if (!reply.ok) return reply.detail ?: "The assistant did not open"
        val task = reply.detail?.toIntOrNull() ?: return null
        watching?.cancel()
        shownTask.value = task
        watching = scope.launch {
            try {
                putAwayWhenDone(task, before)
            } finally {
                shownTask.compareAndSet(task, null)
            }
        }
        return null
    }

    private suspend fun putAwayWhenDone(task: Int, playingBefore: Any?) {
        var watch: AssistantWatch? = null
        while (true) {
            delay(LOOK_MS)
            val report = shell.send(ShellRequest.AssistantCheck(task))?.detail?.let(::assistantReport) ?: return
            if (report.state == AssistantState.GONE) return
            val scene = report.behind to playing()
            val current = watch ?: AssistantWatch(System.currentTimeMillis(), report.behind to playingBefore).also { watch = it }
            if (current.finished(System.currentTimeMillis(), report.state, lastInputMs(), scene)) {
                Log.i(TAG, "Assistant: done, putting it away")
                shell.send(ShellRequest.AssistantDismiss(task))
                return
            }
        }
    }

    private suspend fun find(): String? {
        val app = shell.send(ShellRequest.AssistantApp)?.takeIf { it.ok }?.detail ?: return null
        return assistantName(app, label(app))
    }

    private fun label(app: String): String = try {
        val packages = context.packageManager
        packages.getApplicationLabel(packages.getApplicationInfo(app, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        "Assistant"
    }

    private companion object {
        const val RECHECK_MS = 60_000L
        const val LOOK_MS = 1_200L
        const val TAG = "Cathode"
        const val NO_SHELL = "The privileged shell is not running. Start it with scripts/shell.sh"
    }
}
