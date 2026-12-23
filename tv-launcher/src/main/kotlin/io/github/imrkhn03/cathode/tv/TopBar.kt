package io.github.imrkhn03.cathode.tv

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.automation.Toast
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeMark
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.TvIcon
import io.github.imrkhn03.cathode.design.glass
import io.github.imrkhn03.cathode.stick.StickRuntime
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class TvTab(val title: String, val inBar: Boolean = true) {
    HOME("Home"),
    STREAMING("Streaming"),
    LIVE("Live"),
    MUSIC("Music"),
    GAMES("Games"),
    ALL_APPS("All apps"),
    STORE("Store"),
    SEARCH("Search", inBar = false),
    SETTINGS("Settings", inBar = false),
}

@Composable
internal fun TopBar(stick: StickRuntime, selected: TvTab, onSelect: (TvTab) -> Unit, selectedTab: FocusRequester) {
    Row(
        Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = 22.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CathodeMark(Modifier.size(width = 30.dp, height = 24.dp))
        Spacer(Modifier.width(16.dp))
        Row(
            Modifier
                .focusProperties {
                    onEnter = {
                        val sideways = requestedFocusDirection == FocusDirection.Left || requestedFocusDirection == FocusDirection.Right
                        if (!sideways) selectedTab.requestFocus()
                    }
                }
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (tab in TvTab.entries.filter { it.inBar }) {
                TabChip(
                    title = tab.title,
                    selected = tab == selected,
                    modifier = if (tab == selected) Modifier.focusRequester(selectedTab) else Modifier,
                    onSelect = { onSelect(tab) },
                )
            }
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.glass(corner = 50.dp, opacity = 0.5f).padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            IconChip(
                glyph = TvGlyph.SEARCH,
                selected = selected == TvTab.SEARCH,
                modifier = if (selected == TvTab.SEARCH) Modifier.focusRequester(selectedTab) else Modifier,
                onClick = { onSelect(TvTab.SEARCH) },
            )
            val assistant by stick.assistant.name.collectAsStateWithLifecycle()
            if (assistant != null) {
                val scope = rememberCoroutineScope()
                IconChip(
                    glyph = TvGlyph.SPARK,
                    selected = false,
                    modifier = Modifier,
                    onClick = {
                        scope.launch {
                            stick.assistant.open()?.let { stick.features.toasts.post(Toast(id = "assistant", title = "$assistant did not open", body = it)) }
                        }
                    },
                )
            }
            IconChip(
                glyph = TvGlyph.GEAR,
                selected = selected == TvTab.SETTINGS,
                modifier = if (selected == TvTab.SETTINGS) Modifier.focusRequester(selectedTab) else Modifier,
                onClick = { onSelect(TvTab.SETTINGS) },
            )
            Spacer(Modifier.width(6.dp))
            Signals(stick)
            Spacer(Modifier.width(10.dp))
        }
        Spacer(Modifier.width(14.dp))
        Clock()
    }
}

@Composable
private fun TabChip(title: String, selected: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val self = remember { FocusRequester() }
    Box(
        modifier
            .focusRequester(self)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onSelect()
            }
            .clip(RoundedCornerShape(50))
            .background(if (focused) CathodeColors.Ivory else Color.Transparent)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                self.requestFocus()
                onSelect()
            }
            .drawBehind {
                if (!selected || focused) return@drawBehind
                val width = 18.dp.toPx()
                val top = size.height - 4.dp.toPx()
                drawRoundRect(
                    Brush.horizontalGradient(listOf(CathodeColors.Phosphor, CathodeColors.Phosphor.copy(alpha = 0.5f))),
                    topLeft = Offset((size.width - width) / 2f, top),
                    size = Size(width, 2.dp.toPx()),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
            }
            .padding(horizontal = 13.dp, vertical = 8.dp),
    ) {
        Label(
            title,
            style = if (selected || focused) CathodeType.Strong else CathodeType.Body,
            color = when {
                focused -> CathodeColors.TubeBlack
                selected -> CathodeColors.Ivory
                else -> CathodeColors.IvoryDim
            },
        )
    }
}

@Composable
private fun IconChip(glyph: TvGlyph, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .onFocusChanged { focused = it.isFocused }
            .size(32.dp)
            .clip(CircleShape)
            .background(
                when {
                    focused -> CathodeColors.Ivory
                    selected -> Color.White.copy(alpha = 0.14f)
                    else -> Color.Transparent
                },
            )
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        TvIcon(glyph, Modifier.size(17.dp), color = if (focused) CathodeColors.TubeBlack else CathodeColors.Ivory)
    }
}

@Composable
private fun Signals(stick: StickRuntime) {
    val remotes by stick.server.connected.collectAsStateWithLifecycle()
    val online by rememberOnline()
    val camera by stick.features.camera.status.collectAsStateWithLifecycle()
    val wake by stick.features.voice.wake.wake.collectAsStateWithLifecycle()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (camera.running || wake.micOpen) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(6.dp).background(CathodeColors.Amber, CircleShape))
                if (camera.running) TvIcon(TvGlyph.CAMERA, Modifier.size(15.dp), color = CathodeColors.Ivory)
                if (wake.micOpen) TvIcon(TvGlyph.MIC, Modifier.size(15.dp), color = CathodeColors.Ivory)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TvIcon(
                TvGlyph.REMOTE,
                Modifier.size(16.dp),
                color = if (remotes.isEmpty()) CathodeColors.IvoryDim else CathodeColors.Phosphor,
            )
            if (remotes.size > 1) {
                Label("${remotes.size}", style = CathodeType.Caption, color = CathodeColors.Phosphor)
            }
        }
        TvIcon(
            if (online) TvGlyph.WIFI else TvGlyph.WIFI_OFF,
            Modifier.size(16.dp),
            color = if (online) CathodeColors.Ivory else CathodeColors.Amber,
        )
    }
}

@Composable
private fun rememberOnline(): State<Boolean> {
    val context = LocalContext.current
    return produceState(false, context) {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                value = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }

            override fun onLost(network: Network) {
                value = false
            }
        }
        manager.registerDefaultNetworkCallback(callback)
        awaitDispose { manager.unregisterNetworkCallback(callback) }
    }
}

@Composable
private fun Clock() {
    val context = LocalContext.current
    val now by produceState(LocalDateTime.now()) {
        while (true) {
            value = LocalDateTime.now()
            delay(MINUTE_MS - System.currentTimeMillis() % MINUTE_MS)
        }
    }
    val time = remember(context) {
        DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm")
    }
    val date = remember { DateTimeFormatter.ofPattern("EEE d MMM") }
    Column(Modifier.width(IntrinsicSize.Max), horizontalAlignment = Alignment.End) {
        Label(now.format(time), style = CathodeType.Title.copy(fontSize = CathodeType.Hero.fontSize * 0.55f))
        Spacer(Modifier.height(1.dp))
        Label(now.format(date).uppercase(), maxLines = 1, style = CathodeType.Overline.copy(fontSize = CathodeType.Overline.fontSize * 0.9f), color = CathodeColors.IvoryDim)
    }
}

private const val MINUTE_MS = 60_000L
