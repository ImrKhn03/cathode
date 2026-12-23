package io.github.imrkhn03.cathode.stick.display

import android.app.Activity
import android.os.Bundle

/** Opens on the TV's display and closes at once, which is enough to make that display the one keys go to. */
class TvFocusActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }
}
