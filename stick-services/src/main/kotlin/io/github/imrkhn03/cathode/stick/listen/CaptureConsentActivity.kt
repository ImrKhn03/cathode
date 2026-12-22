package io.github.imrkhn03.cathode.stick.listen

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import io.github.imrkhn03.cathode.stick.stick

/** Asks Android for the TV's sound and hands the answer back. It has no screen of its own. */
class CaptureConsentActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            startActivityForResult(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(), REQUEST)
        }
    }

    @Deprecated("Activity results through the platform API, as this activity has no AndroidX parts")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST) {
            stick.capture.answered(resultCode, data)
            finish()
        }
    }

    private companion object {
        const val REQUEST = 1
    }
}
