package io.github.imrkhn03.cathode.stick.input

import android.view.KeyEvent
import io.github.imrkhn03.cathode.protocol.EditAction
import io.github.imrkhn03.cathode.protocol.Event
import io.github.imrkhn03.cathode.protocol.RemoteKey
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * One of the TV's own screens that takes typing as key presses. A TV web page draws its own keyboard and has
 * no text field for the system keyboard to fill, so the letters go to it the way a plugged-in keyboard's would.
 */
interface KeyTaker {
    fun type(text: String): Boolean

    fun press(keyCode: Int): Boolean
}

/** Sends remote input through whichever of the system services, or the TV's own screen, can deliver it. Main thread only. */
class InputEngine {
    val accessibilityReady: Boolean get() = CathodeAccessibilityService.instance != null

    val keyboardReady: Boolean get() = CathodeIme.instance != null

    /** The TV's own web screen, while it is in front. */
    var page: KeyTaker? = null

    /** The field [page] says it is showing, such as its search box. */
    val pageField = MutableStateFlow<Event.TextField?>(null)

    fun press(key: RemoteKey, displayId: Int): Boolean = CathodeAccessibilityService.instance?.press(key, displayId) ?: false

    fun type(text: String): Boolean =
        CathodeIme.instance?.commit(text) == true ||
            CathodeAccessibilityService.instance?.replaceText { it + text } == true ||
            page?.type(text) == true

    fun edit(action: EditAction): Boolean {
        if (CathodeIme.instance?.edit(action) == true) return true
        val service = CathodeAccessibilityService.instance
        val replaced = when (action) {
            EditAction.BACKSPACE -> service?.replaceText { it.dropLast(1) }
            EditAction.CLEAR -> service?.replaceText { "" }
            EditAction.ENTER -> null
        }
        if (replaced == true) return true
        return when (action) {
            EditAction.BACKSPACE -> page?.press(KeyEvent.KEYCODE_DEL)
            EditAction.ENTER -> page?.press(KeyEvent.KEYCODE_ENTER)
            EditAction.CLEAR -> null
        } ?: false
    }

    fun lockScreen(): Boolean = CathodeAccessibilityService.instance?.lockScreen() ?: false
}
