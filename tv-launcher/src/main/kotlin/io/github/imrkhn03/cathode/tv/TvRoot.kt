@file:OptIn(ExperimentalFoundationApi::class)

package io.github.imrkhn03.cathode.tv

import androidx.compose.runtime.withFrameNanos
import io.github.imrkhn03.cathode.tv.browse.LiveScreen
import io.github.imrkhn03.cathode.tv.browse.SearchScreen
import io.github.imrkhn03.cathode.tv.browse.StoreScreen
import androidx.compose.runtime.mutableIntStateOf
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.Aurora
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.protocol.AppCategory
import io.github.imrkhn03.cathode.protocol.AppEntry
import io.github.imrkhn03.cathode.stick.LauncherEvent
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.shownApps
import io.github.imrkhn03.cathode.tv.home.AppGridScreen
import io.github.imrkhn03.cathode.tv.home.EmptyState
import io.github.imrkhn03.cathode.tv.home.HomeScreen
import io.github.imrkhn03.cathode.tv.home.TileMenu
import io.github.imrkhn03.cathode.tv.settings.SettingsScreen

@Composable
fun CathodeTv(stick: StickRuntime) {
    val apps by stick.apps.apps.collectAsStateWithLifecycle()
    val prefs by stick.shelf.prefs.collectAsStateWithLifecycle()
    val pairing by stick.pairing.request.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(TvTab.HOME) }
    var menuFor by remember { mutableStateOf<AppEntry?>(null) }
    var focusTabs by remember { mutableStateOf(false) }
    var homePresses by remember { mutableIntStateOf(0) }
    var settingsPage by remember { mutableStateOf<String?>(null) }
    var focusEntry by remember { mutableStateOf(false) }
    val stage = remember { Stage() }
    val selectedTab = remember { FocusRequester() }
    val entry = remember { FocusRequester() }
    var somethingFocused by remember { mutableStateOf(false) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused

    LaunchedEffect(windowFocused) {
        if (windowFocused && !somethingFocused) selectedTab.requestFocus()
    }
    LaunchedEffect(tab, focusTabs) {
        if (focusTabs) {
            selectedTab.requestFocus()
            focusTabs = false
        }
    }
    LaunchedEffect(stick) {
        stick.launcher.events.collect { event ->
            when (event) {
                LauncherEvent.MENU -> menuFor = stage.app
                LauncherEvent.SEARCH, LauncherEvent.VOICE -> {
                    menuFor = null
                    parkFocus(selectedTab)
                    tab = TvTab.SEARCH
                    focusEntry = true
                }
                LauncherEvent.SETTINGS -> {
                    menuFor = null
                    parkFocus(selectedTab)
                    tab = TvTab.SETTINGS
                    focusEntry = true
                }
                LauncherEvent.HOME -> {
                    menuFor = null
                    tab = TvTab.HOME
                    homePresses++
                    focusTabs = true
                }
            }
        }
    }
    LaunchedEffect(tab) { if (tab != TvTab.SETTINGS) settingsPage = null }
    LaunchedEffect(tab, focusEntry) {
        if (!focusEntry) return@LaunchedEffect
        focusEntry = false
        repeat(ENTRY_TRIES) {
            withFrameNanos { }
            if (runCatching { entry.requestFocus() }.isSuccess) return@LaunchedEffect
        }
        selectedTab.requestFocus()
    }
    BackHandler(enabled = tab != TvTab.HOME) {
        tab = TvTab.HOME
        focusTabs = true
    }

    CompositionLocalProvider(LocalStage provides stage) {
        Box(
            Modifier
                .fillMaxSize()
                .background(CathodeColors.TubeBlack)
                .onFocusChanged { somethingFocused = it.hasFocus }
                .onPreviewKeyEvent {
                    if (it.key != Key.Menu || it.type != KeyEventType.KeyUp || stage.app == null) return@onPreviewKeyEvent false
                    menuFor = stage.app
                    true
                },
        ) {
            Aurora(stage.tint, Modifier.fillMaxSize(), still = LocalCalm.current)
            Column(Modifier.fillMaxSize()) {
                TopBar(stick, selected = tab, onSelect = { tab = it }, selectedTab = selectedTab)
                AnimatedContent(
                    targetState = tab,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    transitionSpec = {
                        (fadeIn(tween(260)) + slideInVertically(tween(260)) { it / 28 }) togetherWith fadeOut(tween(120))
                    },
                    label = "tab",
                ) { shown ->
                    TabContent(
                        stick = stick,
                        tab = shown,
                        apps = apps,
                        prefs = prefs,
                        entry = entry,
                        homePresses = homePresses,
                        settingsPage = settingsPage,
                        onOpenSettings = { page ->
                            parkFocus(selectedTab)
                            settingsPage = page
                            tab = TvTab.SETTINGS
                            focusTabs = true
                        },
                    ) {
                        tab = it
                        focusTabs = true
                    }
                }
            }
            menuFor?.let { app -> TileMenu(stick, app, prefs) { menuFor = null } }
            pairing?.let { PairingOverlay(it) }
            WakeCurtain()
        }
    }
}

@Composable
private fun TabContent(
    stick: StickRuntime,
    tab: TvTab,
    apps: List<AppEntry>,
    prefs: io.github.imrkhn03.cathode.stick.core.ShelfPrefs,
    entry: FocusRequester,
    homePresses: Int,
    settingsPage: String?,
    onOpenSettings: (String) -> Unit,
    onOpenTab: (TvTab) -> Unit,
) {
    val shown = remember(apps, prefs) { shownApps(apps, prefs) }
    when (tab) {
        TvTab.HOME -> HomeScreen(stick, apps, prefs, entry, onOpenTab, homePresses)
        TvTab.STREAMING -> AppGridScreen(
            stick = stick,
            title = "Streaming",
            apps = shown.filter { it.category == AppCategory.STREAMING },
            entry = entry,
            emptyTitle = "No streaming apps yet",
            emptyLine = "Install one from the Store tab and it shows up here.",
        )
        TvTab.MUSIC -> AppGridScreen(
            stick = stick,
            title = "Music",
            apps = shown.filter { it.category == AppCategory.MUSIC },
            entry = entry,
            emptyTitle = "No music apps yet",
            emptyLine = "Install one from the Store tab and it shows up here.",
        )
        TvTab.GAMES -> AppGridScreen(
            stick = stick,
            title = "Games",
            apps = shown.filter { it.category == AppCategory.GAMES },
            entry = entry,
            emptyTitle = "No games on this phone yet",
            emptyLine = "Anything Android marks as a game lands here on its own.",
        )
        TvTab.ALL_APPS -> AppGridScreen(
            stick = stick,
            title = "All apps",
            apps = shown,
            entry = entry,
            emptyTitle = "No apps found",
            emptyLine = "Nothing on this phone can be opened from a launcher.",
            hidden = apps.filter { it.packageName in prefs.hidden },
        )
        TvTab.LIVE -> LiveScreen(stick, entry, onOpenSettings)
        TvTab.STORE -> StoreScreen(stick, entry)
        TvTab.SEARCH -> SearchScreen(stick, entry, onOpenSettings)
        TvTab.SETTINGS -> Box(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, bottom = 28.dp)) {
            SettingsScreen(stick, settingsPage, entry)
        }
    }
}

/**
 * Holds focus on the selected tab while the screen under it is swapped. Otherwise the focused tile goes with
 * the old screen, focus drops onto the first tab, and a tab chip that takes focus also takes the screen.
 */
private fun parkFocus(selectedTab: FocusRequester) {
    runCatching { selectedTab.requestFocus() }
}

/** The picture comes on the way a tube does: one line across the middle, then the screen behind it. */
@Composable
private fun WakeCurtain() {
    val line = remember { Animatable(0f) }
    val curtain = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        line.animateTo(1f, tween(LINE_MS))
        curtain.animateTo(0f, tween(FADE_MS))
    }
    if (curtain.value == 0f) return
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = curtain.value }.background(CathodeColors.TubeBlack),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .fillMaxWidth(line.value)
                .height(2.dp)
                .background(CathodeColors.Phosphor),
        )
    }
}

private const val LINE_MS = 320
private const val ENTRY_TRIES = 12
private const val FADE_MS = 420
