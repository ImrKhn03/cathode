package io.github.imrkhn03.cathode.tv.settings.system

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.protocol.DEFAULT_PORT
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.DEFAULT_SPEED_TEST_URL
import io.github.imrkhn03.cathode.stick.core.PrivateDns
import io.github.imrkhn03.cathode.stick.core.WifiChoice
import io.github.imrkhn03.cathode.stick.core.formatBytes
import io.github.imrkhn03.cathode.stick.core.formatSpeed
import io.github.imrkhn03.cathode.stick.core.needsWifiPassword
import io.github.imrkhn03.cathode.stick.core.signalWords
import io.github.imrkhn03.cathode.stick.core.speedWords
import io.github.imrkhn03.cathode.stick.core.wifiChoices
import io.github.imrkhn03.cathode.stick.core.wifiPasswordProblem
import io.github.imrkhn03.cathode.stick.core.wifiSecurityWords
import io.github.imrkhn03.cathode.stick.system.NOT_OWNER
import io.github.imrkhn03.cathode.stick.system.NetworkFacts
import io.github.imrkhn03.cathode.stick.system.PrivateDnsState
import io.github.imrkhn03.cathode.stick.system.SavedNetwork
import io.github.imrkhn03.cathode.stick.system.ScanBlock
import io.github.imrkhn03.cathode.stick.system.SpeedReading
import io.github.imrkhn03.cathode.stick.system.WifiLink
import io.github.imrkhn03.cathode.tv.settings.ActionRow
import io.github.imrkhn03.cathode.tv.settings.Fact
import io.github.imrkhn03.cathode.tv.settings.Heading
import io.github.imrkhn03.cathode.tv.settings.Notice
import io.github.imrkhn03.cathode.tv.settings.TextEntryRow
import io.github.imrkhn03.cathode.tv.settings.ToggleRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private data class NetworkView(
    val facts: NetworkFacts,
    val wifiOn: Boolean,
    val link: WifiLink?,
    val saved: List<SavedNetwork>,
    val block: ScanBlock?,
    val dns: PrivateDnsState,
)

@Composable
internal fun NetworkPage(stick: StickRuntime) {
    val system = stick.system
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var joining by remember { mutableStateOf<WifiChoice?>(null) }
    var returns by remember { mutableIntStateOf(0) }
    val access = rememberAccess(stick, system.wifi.scanPermissions)
    val view by polled<NetworkView?>(null, refresh, access.granted) {
        NetworkView(
            facts = system.network.facts(),
            wifiOn = system.wifi.enabled,
            link = system.wifi.link(),
            saved = system.wifi.saved(),
            block = system.wifi.scanBlock(),
            dns = system.network.privateDns(),
        )
    }
    val current = view
    if (current == null) {
        Notice("Checking the network…")
        return
    }
    val target = joining
    if (target != null) {
        val leave: () -> Unit = {
            joining = null
            returns++
        }
        BackHandler(onBack = leave)
        JoinPanel(target, onCancel = leave) { password ->
            leave()
            message = "Joining ${target.ssid}…"
            scope.launch {
                message = system.wifi.join(target.ssid, target.security, password) ?: "Joined ${target.ssid}."
                refresh++
            }
        }
        return
    }

    Fact(
        "Connection",
        when {
            !current.facts.online -> "No internet"
            current.facts.wifi -> current.link?.ssid?.let { "Wi-Fi, $it" } ?: "Wi-Fi"
            else -> "Connected"
        },
        tone = if (current.facts.online) CathodeColors.Ivory else CathodeColors.Amber,
    )
    current.facts.rssi?.let { Fact("Signal", "${signalWords(it)} ($it dBm)") }
    Fact("IP address", current.facts.address ?: "Not on a network")
    Fact(
        "Address for remotes",
        current.facts.address?.let { "$it:$DEFAULT_PORT" } ?: "Not on a network",
        note = "Remotes on the same Wi-Fi find this TV by themselves. Type this only if they do not.",
    )
    Problem(message)

    Heading("Wi-Fi")
    ToggleRow("Wi-Fi", current.wifiOn, modifier = Modifier.focusRequester(rememberReturnLanding(returns))) { on ->
        message = system.wifi.setEnabled(on)
        refresh++
    }
    if (!system.wifi.canManage) Notice(NOT_OWNER)
    when (current.block) {
        ScanBlock.WIFI_OFF -> Notice("Switch Wi-Fi on to see networks.")
        ScanBlock.PERMISSION -> ActionRow("Allow location access", detail = "Android only lists Wi-Fi networks for apps that have it") {
            access.ask()
        }
        ScanBlock.LOCATION_OFF -> ActionRow("Turn Location on", detail = "Android only lists Wi-Fi networks while Location is on") {
            message = stick.openOnTv(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
        null -> NetworksInRange(stick, current) { choice ->
            val known = current.saved.firstOrNull { it.ssid == choice.ssid }
            when {
                choice.connected -> message = "Already on ${choice.ssid}."
                known != null -> {
                    message = "Joining ${choice.ssid}…"
                    scope.launch {
                        message = system.wifi.connect(known) ?: "Joined ${choice.ssid}."
                        refresh++
                    }
                }
                needsWifiPassword(choice.security) -> joining = choice
                else -> {
                    val refusal = wifiPasswordProblem(choice.security, "")
                    message = refusal ?: "Joining ${choice.ssid}…"
                    if (refusal == null) {
                        scope.launch {
                            message = system.wifi.join(choice.ssid, choice.security, "") ?: "Joined ${choice.ssid}."
                            refresh++
                        }
                    }
                }
            }
        }
    }

    SavedNetworks(current.saved, current.link?.ssid) { network ->
        message = system.wifi.forget(network) ?: "Forgot ${network.ssid}."
        refresh++
    }
    SpeedTest(stick) { message = it }
    PrivateDnsChoice(current.dns) { mode, host ->
        message = "Changing private DNS…"
        scope.launch {
            message = system.network.setPrivateDns(mode, host)
            refresh++
        }
    }

    Heading("Android")
    ActionRow("Android's Wi-Fi screen", detail = "For work networks, hidden networks and anything this page cannot join") {
        message = stick.openOnTv(Intent(Settings.ACTION_WIFI_SETTINGS))
    }
}

@Composable
private fun NetworksInRange(stick: StickRuntime, view: NetworkView, onPick: (WifiChoice) -> Unit) {
    val sightings by remember { stick.system.wifi.scans() }.collectAsStateWithLifecycle(emptyList())
    val choices = wifiChoices(sightings, view.link?.ssid, view.saved.map { it.ssid }.toSet()).take(MAX_NETWORKS)
    Heading("Networks in range")
    if (choices.isEmpty()) Notice("Looking for networks…")
    for (choice in choices) {
        val state = when {
            choice.connected -> "Connected"
            choice.saved -> "Saved"
            else -> wifiSecurityWords(choice.security)
        }
        ActionRow(choice.ssid, detail = "${signalWords(choice.rssi)} signal · $state", selected = choice.connected) { onPick(choice) }
    }
}

@Composable
private fun JoinPanel(choice: WifiChoice, onCancel: () -> Unit, onJoin: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val submit = {
        problem = wifiPasswordProblem(choice.security, password)
        if (problem == null) onJoin(password)
    }
    Heading("Join ${choice.ssid}")
    Fact("Signal", signalWords(choice.rssi))
    Fact("Security", wifiSecurityWords(choice.security))
    TextEntryRow(password, { password = it }, "Password", modifier = Modifier.focusRequester(rememberLanding(choice.ssid)), secret = true, onDone = submit)
    Notice("Type the password on the remote, then press Done.")
    Problem(problem)
    ActionRow("Join", onClick = submit)
    ActionRow("Cancel", onClick = onCancel)
}

@Composable
private fun SavedNetworks(saved: List<SavedNetwork>, connected: String?, onForget: (SavedNetwork) -> Unit) {
    var forgetting by remember { mutableStateOf<Int?>(null) }
    Heading("Saved networks")
    if (saved.isEmpty()) Notice("None that Android will show to Cathode.")
    for (network in saved) {
        ActionRow(
            title = if (forgetting == network.id) "Press again to forget ${network.ssid}" else network.ssid,
            detail = if (network.ssid == connected) "Connected · press to forget" else "Press to forget",
            selected = network.ssid == connected,
        ) {
            if (forgetting == network.id) {
                forgetting = null
                onForget(network)
            } else {
                forgetting = network.id
            }
        }
    }
}

@Composable
private fun SpeedTest(stick: StickRuntime, onMessage: (String?) -> Unit) {
    val network = stick.system.network
    val scope = rememberCoroutineScope()
    val stored by network.speedTestUrl.collectAsStateWithLifecycle(DEFAULT_SPEED_TEST_URL)
    var url by remember { mutableStateOf(DEFAULT_SPEED_TEST_URL) }
    var run by remember { mutableIntStateOf(0) }
    var reading by remember { mutableStateOf<SpeedReading?>(null) }
    LaunchedEffect(stored) { url = stored }
    LaunchedEffect(run) {
        if (run > 0) network.speedTest(stored).collect { reading = it }
    }
    Heading("Speed test")
    val result = reading
    when {
        result == null -> Notice("Downloads from the address below for a few seconds and times it.")
        result.problem != null -> Fact("Result", "Did not finish", tone = CathodeColors.Amber, note = result.problem)
        !result.finished -> Fact("Measuring", formatSpeed(result.mbps))
        else -> Fact(
            "Download speed",
            formatSpeed(result.mbps),
            tone = CathodeColors.Phosphor,
            note = "${speedWords(result.mbps)} · ${formatBytes(result.bytes)} fetched",
        )
    }
    ActionRow(if (result != null && !result.finished) "Measuring…" else "Run the speed test") {
        if (reading?.finished != false) {
            reading = SpeedReading(0.0, 0, finished = false)
            run++
        }
    }
    TextEntryRow(url, { url = it }, "https://", keyboard = KeyboardType.Uri) {
        scope.launch(Dispatchers.IO) { onMessage(network.setSpeedTestUrl(url)) }
    }
    Notice("The file the test downloads. Change it to test against your own server.")
}

@Composable
private fun PrivateDnsChoice(dns: PrivateDnsState, onChoose: (PrivateDns, String) -> Unit) {
    var host by remember(dns.host) { mutableStateOf(dns.host.orEmpty()) }
    Heading("Private DNS")
    ActionRow("Off", detail = "Look names up the ordinary way", selected = dns.mode == PrivateDns.OFF) { onChoose(PrivateDns.OFF, "") }
    ActionRow("Automatic", detail = "Encrypted whenever the network offers it", selected = dns.mode == PrivateDns.AUTOMATIC) {
        onChoose(PrivateDns.AUTOMATIC, "")
    }
    ActionRow("A provider you name", detail = "Always encrypted, through the provider typed below", selected = dns.mode == PrivateDns.HOSTNAME) {
        onChoose(PrivateDns.HOSTNAME, host.trim())
    }
    TextEntryRow(host, { host = it }, "dns.example.com", keyboard = KeyboardType.Uri) { onChoose(PrivateDns.HOSTNAME, host.trim()) }
}

private const val MAX_NETWORKS = 20
