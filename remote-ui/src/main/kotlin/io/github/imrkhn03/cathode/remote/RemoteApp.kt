package io.github.imrkhn03.cathode.remote

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeMark
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.pairing.PAIRING_CODE_LENGTH
import io.github.imrkhn03.cathode.protocol.DEFAULT_PORT
import io.github.imrkhn03.cathode.remote.client.Connection
import io.github.imrkhn03.cathode.remote.client.FailureReason
import io.github.imrkhn03.cathode.remote.client.SavedTv

@Composable
fun RemoteApp(runtime: RemoteRuntime, onUseAsTv: (() -> Unit)?) {
    val connection by runtime.controller.connection.collectAsStateWithLifecycle()
    RemoteTheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            when (val state = connection) {
                is Connection.Connected -> {
                    LaunchedEffect(state.tv.deviceId) { runtime.lastTv = state.tv }
                    ControlScreen(runtime, state.tv)
                }
                is Connection.Connecting -> Waiting(state.name) { runtime.leave() }
                is Connection.NeedsCode -> CodeEntry(
                    tvName = state.name,
                    onCode = runtime.controller::submitCode,
                    onCancel = runtime.controller::disconnect,
                )
                is Connection.Failed -> Picker(runtime, state, onUseAsTv)
                Connection.Idle -> Picker(runtime, null, onUseAsTv)
            }
        }
    }
}

@Composable
private fun Picker(runtime: RemoteRuntime, failure: Connection.Failed?, onUseAsTv: (() -> Unit)?) {
    val saved by runtime.store.tvs.collectAsStateWithLifecycle()
    val found by runtime.discovery.found.collectAsStateWithLifecycle()
    var address by rememberSaveable { mutableStateOf("") }

    fun connectTo(tv: SavedTv) {
        val seen = found.firstOrNull { it.stickId.isNotEmpty() && it.stickId == tv.stickId }
        val current = if (seen != null && (seen.host != tv.host || seen.port != tv.port)) {
            runtime.store.save(tv.copy(host = seen.host, port = seen.port))
        } else {
            tv
        }
        runtime.lastTv = current
        runtime.controller.connect(current)
    }

    fun pairByAddress() {
        val host = address.substringBefore(':').trim()
        if (host.isEmpty()) return
        val port = address.substringAfter(':', "").trim().toIntOrNull() ?: DEFAULT_PORT
        runtime.controller.pair(host, host, port)
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CathodeMark(Modifier.size(width = 40.dp, height = 32.dp))
            Spacer(Modifier.width(12.dp))
            Text("CATHODE", style = CathodeType.Wordmark)
        }
        Spacer(Modifier.height(8.dp))
        failure?.let {
            Notice(failureText(it), tone = MaterialTheme.colorScheme.error)
        }

        if (saved.isNotEmpty()) {
            SectionTitle("Your TVs")
            for (tv in saved) {
                TvRow(
                    title = tv.name,
                    detail = if (found.any { it.stickId.isNotEmpty() && it.stickId == tv.stickId }) "On this Wi-Fi" else tv.host,
                    action = "Forget",
                    onAction = {
                        if (runtime.lastTv?.deviceId == tv.deviceId) runtime.lastTv = null
                        runtime.controller.forget(tv)
                    },
                    onClick = { connectTo(tv) },
                )
            }
        }

        val fresh = found.filter { tv -> saved.none { it.stickId.isNotEmpty() && it.stickId == tv.stickId } }
        SectionTitle("On this Wi-Fi")
        if (fresh.isEmpty()) {
            Text(
                if (saved.isEmpty()) "Looking for a Cathode TV…" else "No other TVs found.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        for (tv in fresh) {
            TvRow(title = tv.name, detail = "Tap to pair", onClick = { runtime.controller.pair(tv.name, tv.host, tv.port) })
        }

        SectionTitle("Add by address")
        OutlinedTextField(
            value = address,
            onValueChange = { address = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("192.168.1.20") },
            supportingText = { Text("Shown on the TV under Settings, Network") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { pairByAddress() }),
        )
        Button(onClick = ::pairByAddress, enabled = address.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text("Pair")
        }

        if (onUseAsTv != null) {
            Spacer(Modifier.height(16.dp))
            TextButton(onClick = onUseAsTv, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Use this phone as the TV instead")
            }
        }
    }
}

private fun failureText(failure: Connection.Failed): String = when (failure.reason) {
    FailureReason.UNREACHABLE -> "${failure.name} is not answering. Check that it is on and on the same Wi-Fi."
    FailureReason.WRONG_CODE -> "That code did not match. Pair again and type the new code."
    FailureReason.PAIRING_LOCKED -> "Too many wrong codes. ${failure.name} will accept pairing again in 10 minutes."
    FailureReason.PAIRING_BUSY -> "${failure.name} is pairing with another phone. Try again in a moment."
    FailureReason.NOT_PAIRED -> "${failure.name} no longer knows this phone. Forget it and pair again."
    FailureReason.REFUSED -> "${failure.name} refused the connection. Both phones may need the same Cathode version."
}

@Composable
private fun TvRow(
    title: String,
    detail: String,
    onClick: () -> Unit,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Surface(
        color = CathodeColors.Glass,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (action != null) TextButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun Waiting(name: String, onCancel: () -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(24.dp))
        Text("Connecting to $name", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(24.dp))
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
}

@Composable
private fun CodeEntry(tvName: String, onCode: (String) -> Unit, onCancel: () -> Unit) {
    var code by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Type the code shown on $tvName", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(
            value = code,
            onValueChange = { typed ->
                code = typed.filter(Char::isDigit).take(PAIRING_CODE_LENGTH)
                if (code.length == PAIRING_CODE_LENGTH) onCode(code)
            },
            modifier = Modifier.width(240.dp).focusRequester(focus),
            singleLine = true,
            textStyle = CathodeType.Code.copy(fontSize = 32.sp, letterSpacing = 8.sp, textAlign = TextAlign.Center),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        )
        Spacer(Modifier.height(24.dp))
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
}
