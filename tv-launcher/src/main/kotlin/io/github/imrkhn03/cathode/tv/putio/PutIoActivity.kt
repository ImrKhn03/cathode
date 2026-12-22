package io.github.imrkhn03.cathode.tv.putio

import io.github.imrkhn03.cathode.stick.core.PUTIO_PACKAGE
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import io.github.imrkhn03.cathode.stick.stick

/** put.io on the TV: each folder as a grid of tiles, and OK to play. Back climbs out a folder at a time. */
class PutIoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        val stick = stick
        val start = Place(intent.getLongExtra(EXTRA_FOLDER, ROOT), intent.getStringExtra(EXTRA_FOLDER_NAME) ?: HOME_NAME)
        setContent { PutIoBrowser(stick, start, close = ::finish) }
    }

    override fun onResume() {
        super.onResume()
        stick.recents.ownScreen = PUTIO_PACKAGE
    }

    override fun onPause() {
        if (stick.recents.ownScreen == PUTIO_PACKAGE) stick.recents.ownScreen = null
        super.onPause()
    }

    companion object {
        private const val EXTRA_FOLDER = "io.github.imrkhn03.cathode.extra.PUTIO_FOLDER"
        private const val EXTRA_FOLDER_NAME = "io.github.imrkhn03.cathode.extra.PUTIO_FOLDER_NAME"
        internal const val ROOT = 0L
        internal const val HOME_NAME = "Your files"

        fun intent(context: Context, folder: Long = ROOT, name: String? = null): Intent =
            Intent(context, PutIoActivity::class.java).putExtra(EXTRA_FOLDER, folder).putExtra(EXTRA_FOLDER_NAME, name)
    }
}

internal data class Place(val id: Long, val name: String)
