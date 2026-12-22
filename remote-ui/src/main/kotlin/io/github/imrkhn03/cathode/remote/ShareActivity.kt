package io.github.imrkhn03.cathode.remote

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import io.github.imrkhn03.cathode.protocol.Command
import io.github.imrkhn03.cathode.protocol.Reply
import io.github.imrkhn03.cathode.remote.client.Connection
import io.github.imrkhn03.cathode.remote.client.extractLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Takes a link shared from any app and plays or opens it on the TV this phone last used. Shows no screen. */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        send()
        finish()
    }

    private fun send() {
        val runtime = remote
        val app = applicationContext
        val link = extractLink(intent.getStringExtra(Intent.EXTRA_TEXT))
        val tv = runtime.lastTv ?: runtime.store.tvs.value.lastOrNull()
        if (link == null || tv == null) {
            Toast.makeText(app, if (link == null) "There is no link in that to send" else "Pair this phone with a TV first", Toast.LENGTH_LONG).show()
            return
        }
        val title = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf { it.isNotBlank() }
        runtime.scope.launch {
            val controller = runtime.controller
            val wasIdle = controller.connection.value !is Connection.Connected
            if (wasIdle) controller.connect(tv)
            val reached = withTimeoutOrNull(CONNECT_MS) { controller.connection.first { it is Connection.Connected || it is Connection.Failed } }
            val said = if (reached is Connection.Connected) {
                when (val reply = controller.ask(Command.Open(link, title = title))) {
                    is Reply.Error -> reply.message
                    null -> "${tv.name} did not answer"
                    else -> "Sent to ${tv.name}"
                }
            } else {
                "Could not reach ${tv.name}"
            }
            if (wasIdle && !runtime.visible.value && !(runtime.prefs.background && reached is Connection.Connected)) controller.disconnect()
            withContext(Dispatchers.Main) { Toast.makeText(app, said, Toast.LENGTH_LONG).show() }
        }
    }

    private companion object {
        const val CONNECT_MS = 8_000L
    }
}
