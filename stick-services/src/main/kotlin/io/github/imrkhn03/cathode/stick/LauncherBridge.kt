package io.github.imrkhn03.cathode.stick

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

enum class LauncherEvent { MENU, SEARCH, VOICE, HOME, SETTINGS }

/** How a remote reaches the TV's own screens, which need no injected key because they share this process. */
class LauncherBridge {
    private val raised = MutableSharedFlow<LauncherEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<LauncherEvent> get() = raised

    private val front = MutableStateFlow(false)

    /** Whether the TV's own screens are showing, rather than another app. */
    val showing: StateFlow<Boolean> get() = front

    var inFront: Boolean
        get() = front.value
        set(value) {
            front.value = value
        }

    fun raise(event: LauncherEvent): Boolean = inFront && raised.tryEmit(event)

    private val query = MutableStateFlow<String?>(null)

    /** Words to search for, waiting for the Search tab to take them. */
    val searchFor: StateFlow<String?> get() = query

    /** Opens the Search tab with [text] typed in, whether the launcher is in front or about to be. */
    fun search(text: String) {
        query.value = text
        raised.tryEmit(LauncherEvent.SEARCH)
    }

    /** The Search tab calls this once it has the words, so they are not typed in again later. */
    fun searchTaken() {
        query.value = null
    }

    /** The Home key: back to the Home tab, whether the launcher is in front or about to be. */
    fun home() {
        raised.tryEmit(LauncherEvent.HOME)
    }

    /** The remote's Settings button: the Settings tab, from any tab or any app. */
    fun settings() {
        raised.tryEmit(LauncherEvent.SETTINGS)
    }
}
