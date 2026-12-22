package io.github.imrkhn03.cathode.tv.settings.system

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.system.AccountGroup
import io.github.imrkhn03.cathode.tv.settings.ActionRow
import io.github.imrkhn03.cathode.tv.settings.Fact
import io.github.imrkhn03.cathode.tv.settings.Heading
import io.github.imrkhn03.cathode.tv.settings.Notice

@Composable
internal fun AccountsPage(stick: StickRuntime) {
    val accounts = stick.system.accounts
    var message by remember { mutableStateOf<String?>(null) }
    val groups by polled<List<AccountGroup>?>(null) { accounts.groups() }
    Notice("Signing in happens on Android's own screens. They work with the D-pad and the remote's keyboard.")
    ActionRow("Add a Google account", detail = "For the Play Store, YouTube and anything that signs in with Google") {
        message = stick.openOnTv(accounts.addGoogleIntent())
    }
    ActionRow("Add another kind of account") { message = stick.openOnTv(accounts.addAnyIntent()) }
    ActionRow("Manage or remove accounts", detail = "Android's own list") { message = stick.openOnTv(accounts.manageIntent()) }
    Problem(message)

    val found = groups
    when {
        found == null -> Notice("Looking for accounts…")
        found.isEmpty() && !stick.policy.isDeviceOwner -> {
            Heading("On this phone")
            Notice("Android only lists accounts for the app that owns the phone. Use the list above to see them.")
        }
        found.isEmpty() -> {
            Heading("On this phone")
            Notice("No accounts yet.")
        }
        else -> for (group in found) {
            Heading(group.label)
            for (name in group.names) Fact(name, "Signed in")
        }
    }
}
