package io.github.imrkhn03.cathode.automation

import io.github.imrkhn03.cathode.protocol.Command
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
enum class ToastPriority { LOW, NORMAL, URGENT }

@Serializable
enum class ToastOrigin { APP, PHONE }

@Serializable
data class ToastAction(val label: String, val command: Command)

/** [id] names what the toast is about. Two toasts with one id are the same news told twice. */
@Serializable
data class Toast(
    val id: String,
    val title: String,
    val body: String? = null,
    val priority: ToastPriority = ToastPriority.NORMAL,
    val origin: ToastOrigin = ToastOrigin.APP,
    val durationMs: Long = 5_000,
    val action: ToastAction? = null,
)

enum class ToastOutcome { ACCEPTED, DUPLICATE, QUIET }

/** With do-not-disturb chosen, only the app's own urgent toasts interrupt something that is playing. */
fun passesQuiet(toast: Toast, playing: Boolean, quietWhilePlaying: Boolean): Boolean =
    !(quietWhilePlaying && playing) || (toast.origin == ToastOrigin.APP && toast.priority == ToastPriority.URGENT)

class ToastQueue(
    private val clock: WallClock,
    private val scope: CoroutineScope,
    private val playing: () -> Boolean,
    private val repeatWindowMs: Long = 30_000,
) {
    private val lock = Any()
    private val leftAtMs = mutableMapOf<String, Long>()
    private var waiting = listOf<Toast>()
    private var timer: Job? = null
    private val showing = MutableStateFlow<Toast?>(null)

    @Volatile
    var quietWhilePlaying: Boolean = false

    val current: StateFlow<Toast?> get() = showing

    fun post(toast: Toast): ToastOutcome = synchronized(lock) {
        val now = clock.nowMs()
        leftAtMs.values.removeAll { now - it >= repeatWindowMs }
        val onScreen = showing.value
        when {
            !passesQuiet(toast, playing(), quietWhilePlaying) -> ToastOutcome.QUIET
            onScreen?.id == toast.id || waiting.any { it.id == toast.id } || toast.id in leftAtMs -> ToastOutcome.DUPLICATE
            else -> {
                when {
                    onScreen == null -> show(toast)
                    toast.priority > onScreen.priority -> {
                        waiting = waiting.inserting(onScreen, ahead = true)
                        show(toast)
                    }
                    else -> waiting = waiting.inserting(toast, ahead = false)
                }
                ToastOutcome.ACCEPTED
            }
        }
    }

    /** Takes down the named toast, or the one on screen when no id is given. */
    fun dismiss(id: String? = null): Boolean = synchronized(lock) {
        val onScreen = showing.value
        when {
            onScreen != null && (id == null || id == onScreen.id) -> {
                timer?.cancel()
                leave(onScreen)
                true
            }
            waiting.any { it.id == id } -> {
                waiting = waiting.filterNot { it.id == id }
                true
            }
            else -> false
        }
    }

    /** The remote's OK press. Null when the toast on screen has no action, and the press belongs to the app below. */
    fun confirm(): ToastAction? = synchronized(lock) {
        val onScreen = showing.value
        val action = onScreen?.action ?: return null
        timer?.cancel()
        leave(onScreen)
        action
    }

    private fun show(toast: Toast) {
        timer?.cancel()
        showing.value = toast
        timer = scope.launch {
            delay(toast.durationMs)
            synchronized(lock) {
                if (showing.value === toast) {
                    timer = null
                    leave(toast)
                }
            }
        }
    }

    private fun leave(toast: Toast) {
        leftAtMs[toast.id] = clock.nowMs()
        val next = waiting.firstOrNull()
        waiting = waiting.drop(1)
        if (next == null) {
            showing.value = null
            timer = null
        } else {
            show(next)
        }
    }
}

private fun List<Toast>.inserting(toast: Toast, ahead: Boolean): List<Toast> {
    val index = indexOfFirst { if (ahead) it.priority <= toast.priority else it.priority < toast.priority }
    val at = if (index < 0) size else index
    return take(at) + toast + drop(at)
}
