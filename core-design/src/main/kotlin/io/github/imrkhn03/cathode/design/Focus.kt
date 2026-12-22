package io.github.imrkhn03.cathode.design

import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester

/** Lazy rows attach their items during layout, so a request made right after composition can find nothing to focus. */
suspend fun FocusRequester.focusWhenReady(frames: Int = 30) {
    repeat(frames) {
        if (runCatching { requestFocus() }.isSuccess) return
        withFrameNanos { }
    }
}
