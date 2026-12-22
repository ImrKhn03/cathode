package io.github.imrkhn03.cathode.tv.settings

internal val featurePages: List<SettingsPage> = listOf(
    SettingsPage("Remotes and guests") { RemotesPane(it) },
    SettingsPage("Voice and assistant") { VoicePage(it) },
    SettingsPage("Camera and microphones") { CameraPage(it) },
    SettingsPage("Ambient") { AmbientPage(it) },
    SettingsPage("Playback") { PlaybackPage(it) },
    SettingsPage("put.io") { PutIoPage(it) },
    SettingsPage("Live TV") { LiveTvPage(it) },
)
