package io.github.imrkhn03.cathode.stick.input

import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import io.github.imrkhn03.cathode.protocol.EditAction
import io.github.imrkhn03.cathode.protocol.Event
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A keyboard with no keys. The remote is the keyboard, so this only carries its text into whichever
 * field has focus and tells remotes when there is a field to type into.
 */
class CathodeIme : InputMethodService() {
    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onDestroy() {
        instance = null
        field.value = NO_FIELD
        super.onDestroy()
    }

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return false
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        val type = attribute.inputType
        field.value = when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_NULL -> NO_FIELD
            else -> Event.TextField(focused = true, hint = attribute.hintText?.toString(), secret = isPassword(type))
        }
    }

    override fun onFinishInput() {
        super.onFinishInput()
        field.value = NO_FIELD
    }

    fun commit(text: String): Boolean {
        if (!field.value.focused) return false
        return currentInputConnection?.commitText(text, 1) ?: false
    }

    fun edit(action: EditAction): Boolean {
        if (!field.value.focused) return false
        val connection = currentInputConnection ?: return false
        return when (action) {
            EditAction.BACKSPACE -> {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                true
            }
            EditAction.ENTER -> {
                val options = currentInputEditorInfo.imeOptions
                val editorAction = options and EditorInfo.IME_MASK_ACTION
                val plainEnter = options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0 ||
                    editorAction == EditorInfo.IME_ACTION_NONE || editorAction == EditorInfo.IME_ACTION_UNSPECIFIED
                if (plainEnter) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER) else connection.performEditorAction(editorAction)
                true
            }
            EditAction.CLEAR -> {
                connection.performContextMenuAction(android.R.id.selectAll)
                connection.commitText("", 1)
            }
        }
    }

    private fun isPassword(type: Int): Boolean {
        val variation = type and InputType.TYPE_MASK_VARIATION
        return when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    companion object {
        private val NO_FIELD = Event.TextField(focused = false)

        @Volatile
        var instance: CathodeIme? = null
            private set

        val field = MutableStateFlow(NO_FIELD)
    }
}
