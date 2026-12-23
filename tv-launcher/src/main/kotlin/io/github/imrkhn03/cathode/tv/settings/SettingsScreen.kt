package io.github.imrkhn03.cathode.tv.settings

import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.FocusSurface
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.tv.settings.system.systemPages

/** One entry in the settings list. [content] draws the page beside it. */
class SettingsPage(val title: String, val content: @Composable (StickRuntime) -> Unit)

private val pages: List<SettingsPage> = systemPages + featurePages

/** A page's name in links and search results; it follows the title, which never repeats. */
internal val SettingsPage.id: String get() = title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

/** The pages as search knows them, so typing "wifi" on the remote finds the Network page. */
fun settingsDirectory(): List<io.github.imrkhn03.cathode.library.SettingsPage> =
    pages.map { io.github.imrkhn03.cathode.library.SettingsPage(it.id, it.title) }

private val LEAVING_KEYS = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.Back)

@Composable
fun SettingsScreen(stick: StickRuntime, openPage: String? = null, entry: FocusRequester = remember { FocusRequester() }) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(openPage) {
        val wanted = pages.indexOfFirst { it.id == openPage }
        if (wanted >= 0) selected = wanted
    }
    val page = pages[selected.coerceIn(pages.indices)]
    val entries = remember { List(pages.size) { FocusRequester() } }
    val enterList: () -> Unit = { entries[selected.coerceIn(pages.indices)].requestFocus() }
    Row(Modifier.fillMaxSize().focusRequester(entry).focusProperties { onEnter = { enterList() } }.focusGroup()) {
        Column(
            Modifier.width(230.dp).fillMaxHeight().padding(top = 8.dp)
                .focusProperties { onEnter = { enterList() } }
                .focusGroup()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            pages.forEachIndexed { index, entry ->
                FocusSurface(
                    onClick = { selected = index },
                    modifier = Modifier.fillMaxWidth().focusRequester(entries[index]),
                    shape = RoundedCornerShape(10.dp),
                    color = if (index == selected) CathodeColors.GlassRaised else Color.Transparent,
                    focusedColor = CathodeColors.GlassRaised,
                    focusedScale = 1.03f,
                    onFocus = { if (it) selected = index },
                ) { focused ->
                    Label(
                        entry.title,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                        color = if (focused || index == selected) CathodeColors.Ivory else CathodeColors.IvoryDim,
                    )
                }
            }
        }
        Spacer(Modifier.width(24.dp))
        val pane = remember { FocusRequester() }
        var steering by remember { mutableStateOf(false) }
        var held by remember { mutableStateOf(false) }
        var dropped by remember { mutableIntStateOf(0) }
        LaunchedEffect(dropped) { if (dropped > 0) runCatching { pane.requestFocus() } }
        Column(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(top = 8.dp)
                .onPreviewKeyEvent { event ->
                    steering = event.key in LEAVING_KEYS
                    false
                }
                // A pressed row that goes away drops the focus, which would land on the tabs above.
                .onFocusChanged { state ->
                    if (held && !state.hasFocus && !steering) dropped++
                    held = state.hasFocus
                }
                .focusRequester(pane)
                .focusGroup()
                .background(CathodeColors.Glass.copy(alpha = 0.82f), RoundedCornerShape(16.dp))
                .padding(horizontal = 28.dp, vertical = 22.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Label(page.title, style = CathodeType.Title)
            page.content(stick)
        }
    }
}
