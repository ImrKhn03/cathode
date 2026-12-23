package io.github.imrkhn03.cathode.tv.settings

import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.pairing.DeviceRole
import io.github.imrkhn03.cathode.stick.StickRuntime

@Composable
internal fun RemotesPane(stick: StickRuntime) {
    val devices by stick.registry.devices.collectAsStateWithLifecycle()
    val connected by stick.server.connected.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<String?>(null) }
    Label(
        "To add a remote, open Cathode on another phone on this Wi-Fi. A code will appear here.",
        color = CathodeColors.IvoryDim,
    )
    val focus = LocalFocusManager.current
    for (device in devices) {
        val online = connected.any { it.deviceId == device.id }
        Heading(device.name + if (online) " · connected" else "")
        for (role in DeviceRole.entries) {
            ActionRow(
                title = role.name.lowercase().replaceFirstChar(Char::uppercase),
                detail = when (role) {
                    DeviceRole.OWNER -> "Everything, including settings"
                    DeviceRole.HOUSEHOLD -> "Everything a remote can do"
                    DeviceRole.GUEST -> "Move, play and pause only"
                },
                selected = device.role == role,
            ) { stick.registry.setRole(device.id, role) }
        }
        ActionRow(if (removing == device.id) "Press again to remove ${device.name}" else "Remove this remote") {
            if (removing == device.id) {
                focus.moveFocus(FocusDirection.Down)
                stick.registry.remove(device.id)
            } else {
                removing = device.id
            }
        }
    }
    GuestsAndWeb(stick)
}
