package io.github.imrkhn03.cathode.tv.settings.system

import io.github.imrkhn03.cathode.tv.settings.SettingsPage

internal val systemPages: List<SettingsPage> = listOf(
    SettingsPage("Network") { NetworkPage(it) },
    SettingsPage("Bluetooth and accessories") { BluetoothPage(it) },
    SettingsPage("Display") { DisplayPage(it) },
    SettingsPage("Sound") { SoundPage(it) },
    SettingsPage("Apps") { AppsPage(it) },
    SettingsPage("Accounts") { AccountsPage(it) },
    SettingsPage("Date, time and language") { ClockPage(it) },
    SettingsPage("Accessibility") { AccessibilityPage(it) },
    SettingsPage("Privacy") { PrivacyPage(it) },
    SettingsPage("System") { SystemPage(it) },
)
