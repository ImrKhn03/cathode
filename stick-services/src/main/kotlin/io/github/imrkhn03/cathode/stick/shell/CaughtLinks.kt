package io.github.imrkhn03.cathode.stick.shell

import android.util.Log
import io.github.imrkhn03.cathode.stick.core.ShellRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Brings a YouTube link that another app, such as the phone's assistant, sent to the phone's YouTube app
 * to the TV instead. The privileged shell stops that start and hands the link over, and does so only while
 * this keeps asking. It asks on a connection of its own, as each ask waits.
 */
class CaughtLinks internal constructor(private val wanted: Flow<Boolean>, private val open: suspend (String) -> Unit) {
    private val shell = ShellClient()

    suspend fun run() = wanted.distinctUntilChanged().collectLatest { on ->
        while (on) {
            val reply = shell.send(ShellRequest.YouTubeLink)
            val link = reply?.detail
            when {
                reply?.ok != true -> delay(NO_SHELL_RETRY_MS)
                link != null -> {
                    Log.i(TAG, "Links: opening a YouTube link on the TV page")
                    open(link)
                }
            }
        }
    }

    private companion object {
        const val TAG = "Cathode"
        const val NO_SHELL_RETRY_MS = 30_000L
    }
}
