package io.github.imrkhn03.cathode.tv.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.putio.PutIoException
import io.github.imrkhn03.cathode.putio.PutIoLink
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.KeyName
import io.github.imrkhn03.cathode.tv.putio.PutIoActivity
import kotlinx.coroutines.launch

@Composable
internal fun PutIoPage(stick: StickRuntime) {
    val putIo = stick.features.putIo
    val keys = stick.features.keys
    val link by putIo.link.collectAsState()
    val stored by keys.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    var appId by remember(stored) { mutableStateOf(stored[KeyName.PUTIO_APP_ID].orEmpty()) }
    var token by remember { mutableStateOf("") }

    Heading("Account")
    when (val current = link) {
        is PutIoLink.Linked -> {
            Fact("Status", current.username?.let { "Linked to $it" } ?: "Linked")
            ActionRow("Browse put.io", detail = "Folders, films and music, ready to play") {
                stick.displays.launchOnTv(PutIoActivity.intent(context))
            }
            ActionRow("Unlink", detail = "Forgets the link on this TV", tone = CathodeColors.Amber) { putIo.unlink() }
        }
        is PutIoLink.Waiting -> {
            Fact("Code", current.code, note = "Enter it at put.io/link on your phone. This page moves on by itself.")
            ActionRow("Cancel") { putIo.cancelLinking() }
        }
        PutIoLink.Rejected, PutIoLink.Unlinked -> {
            Fact(
                "Status",
                if (current == PutIoLink.Rejected) "put.io no longer accepts this TV" else "Not linked",
                tone = if (current == PutIoLink.Rejected) CathodeColors.Amber else CathodeColors.Ivory,
            )
            if (putIo.canLinkByCode) {
                ActionRow("Link with a code", detail = "Shows a short code to enter at put.io/link") {
                    problem = null
                    scope.launch {
                        try {
                            putIo.startLinking()
                        } catch (e: PutIoException) {
                            problem = e.message
                        }
                    }
                }
            }
        }
    }
    problem?.let { Notice(it, CathodeColors.Amber) }

    Heading("App ID")
    Notice("Linking with a code needs a put.io app. Create one under OAuth apps in your put.io settings, then type its ID here.")
    TextEntryRow(appId, { appId = it.filter(Char::isDigit) }, "put.io app ID", keyboard = KeyboardType.Number) {
        problem = if (appId.isBlank()) {
            keys.clear(KeyName.PUTIO_APP_ID).let { null }
        } else {
            keys.set(KeyName.PUTIO_APP_ID, appId)
        }
    }

    if (link !is PutIoLink.Linked) {
        Heading("Or paste a token")
        Notice("The same OAuth apps page shows a token for your own app. It is checked with put.io and kept sealed on this phone.")
        TextEntryRow(token, { token = it }, "put.io token", secret = true) {
            val typed = token
            token = ""
            problem = null
            scope.launch {
                try {
                    putIo.linkWithToken(typed)
                } catch (e: PutIoException) {
                    problem = e.message
                }
            }
        }
    }

    Heading("Playing")
    Notice("Videos stream as HLS, which plays any format with its subtitles. Where you stop is saved at put.io too, so its own apps carry on from the same place, and the next episode starts when one ends.")
}
