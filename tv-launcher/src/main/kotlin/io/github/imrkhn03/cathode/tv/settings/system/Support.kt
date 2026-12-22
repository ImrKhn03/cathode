package io.github.imrkhn03.cathode.tv.settings.system

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.tv.settings.Notice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun <T> polled(initial: T, vararg keys: Any?, everyMs: Long = REFRESH_MS, read: suspend () -> T): State<T> {
    val owner = LocalLifecycleOwner.current
    return produceState(initial, owner, *keys) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = withContext(Dispatchers.IO) { read() }
                delay(everyMs)
            }
        }
    }
}

/** Compose drops focus when the focused row leaves the page, so a page that swaps its content names the row to land on. */
@Composable
internal fun rememberLanding(key: Any? = Unit, wanted: Boolean = true): FocusRequester {
    val requester = remember { FocusRequester() }
    LaunchedEffect(key, wanted) {
        if (!wanted) return@LaunchedEffect
        try {
            requester.requestFocus()
        } catch (_: IllegalStateException) {
        }
    }
    return requester
}

@Composable
internal fun rememberReturnLanding(returns: Int): FocusRequester = rememberLanding(returns, wanted = returns > 0)

internal class Access(val granted: Boolean, val ask: () -> Unit)

@Composable
internal fun rememberAccess(stick: StickRuntime, permissions: List<String>): Access {
    val owner = stick.system.owner
    var granted by remember { mutableStateOf(owner.granted(permissions)) }
    val dialog = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = owner.granted(permissions)
    }
    LaunchedEffect(Unit) {
        if (!granted) granted = withContext(Dispatchers.IO) { owner.grantSelf(permissions) }
    }
    return Access(granted) { dialog.launch(permissions.toTypedArray()) }
}

@Composable
internal fun Problem(text: String?) {
    if (text != null) Notice(text, CathodeColors.Amber)
}

internal fun StickRuntime.openOnTv(intent: Intent, failure: String = "This Android build has no such screen."): String? =
    if (displays.launchOnTv(intent)) null else failure

internal const val REFRESH_MS = 3_000L
