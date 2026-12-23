package io.github.imrkhn03.cathode.tv.settings

import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.tv.web.QrCode
import java.text.DateFormat
import java.util.Date

/** Guest passes with their QR code, and where the web remote and admin page live on the home network. */
@Composable
internal fun GuestsAndWeb(stick: StickRuntime) {
    val web = stick.features.web
    val invite by web.guestInvite.collectAsStateWithLifecycle()
    var refresh by remember { mutableIntStateOf(0) }
    var problem by remember { mutableStateOf<String?>(null) }
    val active = remember(refresh, invite) { web.passes.active() }
    val address = remember(refresh) { web.homeAddress() }

    Heading("Guests")
    Notice("A guest scans the code with their phone's camera and gets a remote in their browser, with no app. Guests can move, play and pause for 12 hours.")
    val shown = invite
    val code = remember { BringIntoViewRequester() }
    LaunchedEffect(shown?.pass?.id) { if (shown != null) code.bringIntoView() }
    Column(Modifier.bringIntoViewRequester(code), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (shown != null) {
            Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                QrCode(shown.url, 220.dp)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label("Scan to get a remote", style = CathodeType.Strong)
                    Label("Works on this Wi-Fi until ${time(shown.pass.expiresAtMs)}", color = CathodeColors.IvoryDim)
                }
            }
        }
        // One row for both states: a focused row that leaves the screen takes the focus with it.
        ActionRow(
            if (shown == null) "Show a guest code" else "Hide the code",
            detail = when {
                shown != null -> "The pass keeps working until it expires or you revoke it"
                address == null -> "Connect the TV to Wi-Fi first"
                else -> "Makes a new pass and shows it here"
            },
        ) {
            if (shown != null) {
                web.hideInvite()
            } else {
                problem = when {
                    web.showInvite() != null -> null
                    address == null -> "The TV is not on Wi-Fi"
                    else -> "Every guest pass is in use. Revoke one below"
                }
                refresh++
            }
        }
    }
    problem?.let { Notice(it, CathodeColors.Amber) }
    val focus = LocalFocusManager.current
    for (pass in active) {
        ActionRow("Revoke ${pass.label}", detail = "Works until ${time(pass.expiresAtMs)}", tone = CathodeColors.Amber) {
            focus.moveFocus(FocusDirection.Up)
            web.passes.revoke(pass.id)
            if (web.guestInvite.value?.pass?.id == pass.id) web.hideInvite()
            refresh++
        }
    }

    Heading("On the web")
    if (address == null) {
        Notice("Connect the TV to Wi-Fi to reach it from a browser.")
    } else {
        Fact("Admin page", "http://$address:47127/admin", note = "Open it on a computer on this Wi-Fi. The TV shows a code to type.")
        Fact("Guest remote", "http://$address:47127/", note = "Needs a pass from a guest code.")
    }
}

private fun time(ms: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))
