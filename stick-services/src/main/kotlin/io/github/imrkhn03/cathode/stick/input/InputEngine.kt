package io.github.imrkhn03.cathode.stick.input

import io.github.imrkhn03.cathode.protocol.EditAction
import io.github.imrkhn03.cathode.protocol.RemoteKey

/** Sends remote input through whichever of the two system services can deliver it. Main thread only. */
class InputEngine {
    val accessibilityReady: Boolean get() = CathodeAccessibilityService.instance != null

    val keyboardReady: Boolean get() = CathodeIme.instance != null

    fun press(key: RemoteKey): Boolean = CathodeAccessibilityService.instance?.press(key) ?: false

    fun type(text: String): Boolean =
        CathodeIme.instance?.commit(text) == true ||
            CathodeAccessibilityService.instance?.replaceText { it + text } == true

    fun edit(action: EditAction): Boolean {
        if (CathodeIme.instance?.edit(action) == true) return true
        val service = CathodeAccessibilityService.instance ?: return false
        return when (action) {
            EditAction.BACKSPACE -> service.replaceText { it.dropLast(1) }
            EditAction.CLEAR -> service.replaceText { "" }
            EditAction.ENTER -> false
        }
    }

    fun lockScreen(): Boolean = CathodeAccessibilityService.instance?.lockScreen() ?: false
}
