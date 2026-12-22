package io.github.imrkhn03.cathode.tv.settings.system

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.formatBytes
import io.github.imrkhn03.cathode.stick.system.PrivacyState
import io.github.imrkhn03.cathode.stick.system.StoredFile
import io.github.imrkhn03.cathode.tv.settings.Fact
import io.github.imrkhn03.cathode.tv.settings.Heading
import io.github.imrkhn03.cathode.tv.settings.Notice
import io.github.imrkhn03.cathode.tv.settings.ToggleRow

@Composable
internal fun PrivacyPage(stick: StickRuntime) {
    val privacy = stick.system.privacy
    var changes by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    val state by polled(PrivacyState(cameraOff = false, microphoneOff = false), changes) { privacy.state() }
    val remotes by stick.registry.devices.collectAsStateWithLifecycle()
    val stored by produceState<List<StoredFile>?>(null) { value = privacy.stored() }
    val temporary by produceState(0L) { value = privacy.temporaryBytes() }

    Heading("Master switches")
    ToggleRow("Camera", !state.cameraOff, detail = "Off blocks the camera for every app on this phone") { allowed ->
        message = privacy.setCameraOff(!allowed)
        changes++
    }
    ToggleRow("Microphone", !state.microphoneOff, detail = "Off mutes the microphone for every app, voice search included") { allowed ->
        message = privacy.setMicrophoneOff(!allowed)
        changes++
    }
    Problem(message)

    Heading("What Cathode keeps on this phone")
    Fact("Paired remotes", "${remotes.size}", note = "Their keys are sealed with a key that never leaves this phone")
    val files = stored
    if (files == null) Notice("Looking…")
    for (file in files.orEmpty()) Fact(file.holds, formatBytes(file.bytes), note = file.path)
    Fact("Temporary files", formatBytes(temporary))
    Notice("Wi-Fi passwords, accounts and each app's own data are kept by Android, not by Cathode.")
}
