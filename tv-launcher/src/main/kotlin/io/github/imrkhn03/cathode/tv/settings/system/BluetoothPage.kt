package io.github.imrkhn03.cathode.tv.settings.system

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.system.Accessory
import io.github.imrkhn03.cathode.stick.system.BluetoothState
import io.github.imrkhn03.cathode.tv.settings.ActionRow
import io.github.imrkhn03.cathode.tv.settings.Fact
import io.github.imrkhn03.cathode.tv.settings.Heading
import io.github.imrkhn03.cathode.tv.settings.Notice
import io.github.imrkhn03.cathode.tv.settings.ToggleRow

@Composable
internal fun BluetoothPage(stick: StickRuntime) {
    val bluetooth = stick.system.bluetooth
    var message by remember { mutableStateOf<String?>(null) }
    val androidScreen = @Composable {
        ActionRow("Android's Bluetooth screen", detail = "For anything this page cannot do") {
            message = stick.openOnTv(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
    }
    if (!bluetooth.supported) {
        Fact("Bluetooth", "This phone has none", tone = CathodeColors.Amber)
        return
    }
    val access = rememberAccess(stick, bluetooth.permissions)
    if (!access.granted) {
        Notice("Android only shows nearby and paired accessories to apps allowed to use Bluetooth.")
        ActionRow("Allow Bluetooth access", detail = "Needed to find, pair and list accessories", onClick = access.ask)
        Problem(message)
        androidScreen()
        return
    }
    val state by remember { bluetooth.watch() }.collectAsStateWithLifecycle(BluetoothState())
    var opened by remember { mutableStateOf<String?>(null) }
    var returns by remember { mutableIntStateOf(0) }
    val accessory = state.paired.firstOrNull { it.address == opened }
    if (accessory != null) {
        val leave: () -> Unit = {
            opened = null
            returns++
        }
        BackHandler(onBack = leave)
        AccessoryPanel(
            accessory = accessory,
            message = message,
            onConnect = { message = bluetooth.connect(accessory.address) ?: "Asked ${accessory.name} to connect." },
            onForget = {
                message = bluetooth.forget(accessory.address) ?: "Forgot ${accessory.name}."
                leave()
            },
            onBack = leave,
        )
        return
    }

    ToggleRow("Bluetooth", state.on, modifier = Modifier.focusRequester(rememberReturnLanding(returns))) { on -> message = bluetooth.setEnabled(on) }
    Problem(message)

    Heading("Paired")
    if (state.paired.isEmpty()) Notice(if (state.on) "Nothing paired yet." else "Switch Bluetooth on to see paired accessories.")
    for (paired in state.paired) {
        ActionRow(
            title = paired.name,
            detail = "${paired.kind.words} · ${if (paired.connected) "Connected" else "Paired"}",
            selected = paired.connected,
        ) { opened = paired.address }
    }

    Heading("Nearby")
    ActionRow(
        title = if (state.scanning) "Looking for accessories…" else "Look for accessories",
        detail = "Put the headphones, speaker, controller or keyboard in pairing mode first",
    ) { message = bluetooth.scan() }
    for (found in state.nearby) {
        ActionRow(found.name, detail = if (found.pairing) "Pairing…" else "${found.kind.words} · press to pair") {
            message = bluetooth.pair(found.address) ?: "Pairing with ${found.name}. Android may ask to confirm."
        }
    }

    Heading("Android")
    androidScreen()
}

@Composable
private fun AccessoryPanel(
    accessory: Accessory,
    message: String?,
    onConnect: () -> Unit,
    onForget: () -> Unit,
    onBack: () -> Unit,
) {
    var forgetting by remember { mutableStateOf(false) }
    Heading(accessory.name)
    Fact("Kind", accessory.kind.words)
    Fact("Status", if (accessory.connected) "Connected" else "Paired, not connected")
    Fact("Address", accessory.address)
    Problem(message)
    ActionRow("Back to all accessories", modifier = Modifier.focusRequester(rememberLanding(accessory.address)), onClick = onBack)
    if (!accessory.connected) ActionRow("Connect", detail = "Switch the accessory on first", onClick = onConnect)
    ActionRow(if (forgetting) "Press again to forget ${accessory.name}" else "Forget", detail = "It will have to be paired again") {
        if (forgetting) onForget() else forgetting = true
    }
}
