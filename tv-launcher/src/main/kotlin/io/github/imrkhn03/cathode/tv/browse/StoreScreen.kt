package io.github.imrkhn03.cathode.tv.browse

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import android.net.Uri
import io.github.imrkhn03.cathode.automation.Toast
import androidx.core.graphics.toColorInt
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.adapters.AppPage
import io.github.imrkhn03.cathode.adapters.AppSummary
import io.github.imrkhn03.cathode.adapters.AppUpdate
import io.github.imrkhn03.cathode.adapters.CollectionView
import io.github.imrkhn03.cathode.adapters.CompatibilityBadge
import io.github.imrkhn03.cathode.adapters.InstallRoute
import io.github.imrkhn03.cathode.adapters.StoreSearch
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.FocusCard
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.glass
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.tv.LocalCalm
import io.github.imrkhn03.cathode.tv.LocalStage
import io.github.imrkhn03.cathode.tv.ShelfPivot
import io.github.imrkhn03.cathode.tv.art.BrandPicture
import io.github.imrkhn03.cathode.tv.art.TilePicture
import io.github.imrkhn03.cathode.tv.art.colourFor
import io.github.imrkhn03.cathode.tv.art.rememberStoreFace
import io.github.imrkhn03.cathode.tv.fadeTop
import io.github.imrkhn03.cathode.tv.glowOf
import io.github.imrkhn03.cathode.tv.home.DoorTile
import io.github.imrkhn03.cathode.tv.home.Shelf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Apps known to work on a TV, in the catalogue's collections, with what each needs to drive it. OK on one
 * opens its page; installing goes through the Play Store, or for an app that is not there, its own release.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StoreScreen(stick: StickRuntime, entry: FocusRequester) {
    val apps by stick.apps.apps.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var collections by remember { mutableStateOf<List<CollectionView>?>(null) }
    var updates by remember { mutableStateOf<List<AppUpdate>>(emptyList()) }
    var results by remember { mutableStateOf<StoreSearch?>(null) }
    var opened by remember { mutableStateOf<AppPage?>(null) }
    var refresh by remember { mutableIntStateOf(0) }

    LaunchedEffect(apps, refresh) {
        collections = stick.features.storeCollections()
        updates = stick.features.storeUpdates()
    }
    LaunchedEffect(query, apps) {
        val asked = query.trim()
        if (asked.isEmpty()) {
            results = null
            return@LaunchedEffect
        }
        delay(TYPING_PAUSE_MS)
        results = stick.features.storeSearch(asked)
    }
    var returnTo by remember { mutableStateOf<FocusRequester?>(null) }
    fun open(packageName: String, from: FocusRequester?) {
        returnTo = from
        stick.scope.launch { stick.features.storePage(packageName)?.let { opened = it } }
    }
    LaunchedEffect(opened == null) {
        if (opened != null) return@LaunchedEffect
        val back = returnTo ?: return@LaunchedEffect
        returnTo = null
        repeat(FOCUS_TRIES) {
            withFrameNanos { }
            if (runCatching { back.requestFocus() }.isSuccess) return@LaunchedEffect
        }
        entry.requestFocus()
    }

    val tile: @Composable (AppSummary, Modifier) -> Unit = { app, modifier ->
        val here = remember { FocusRequester() }
        StoreTile(stick, app, modifier.focusRequester(here)) { open(app.packageName, here) }
    }
    Box(Modifier.fillMaxSize()) {
        StoreList(stick, query, { query = it }, results, updates, collections, entry, { open(it, null) }, tile)
        opened?.let { page -> AppDetail(stick, page, onClose = { opened = null }, onChanged = { refresh++ }) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StoreList(
    stick: StickRuntime,
    query: String,
    onQuery: (String) -> Unit,
    results: StoreSearch?,
    updates: List<AppUpdate>,
    collections: List<CollectionView>?,
    entry: FocusRequester,
    open: (String) -> Unit,
    tile: @Composable (AppSummary, Modifier) -> Unit,
) {
    CompositionLocalProvider(LocalBringIntoViewSpec provides ShelfPivot) {
        val list = rememberLazyListState()
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().fadeTop(list.canScrollBackward).focusRestorer(entry),
            contentPadding = PaddingValues(top = 10.dp, bottom = 90.dp),
        ) {
            item(key = "field") {
                SearchField(
                    value = query,
                    onValueChange = onQuery,
                    placeholder = "Search the Store",
                    modifier = Modifier.padding(horizontal = 48.dp).padding(bottom = 6.dp).focusRequester(entry),
                )
            }
            val found = results
            if (found != null) {
                val notYet = found.results.filterNot { it.installed }
                if (notYet.isNotEmpty()) {
                    item(key = "results") { Shelf("In the Store", notYet, { it.packageName }, tile = tile) }
                } else {
                    item(key = "none") { Hint("Nothing new in the Store matches “${query.trim()}”.") }
                }
                item(key = "play") {
                    Shelf("Google Play", listOf(query.trim()), { it }, note = "Everything else on Google Play") { words, modifier ->
                        DoorTile("Search Google Play for “$words”", TvGlyph.SEARCH, modifier.width(360.dp)) { openPlay(stick, PLAY_SEARCH + Uri.encode(words)) }
                    }
                }
            } else {
                if (updates.isNotEmpty()) {
                    item(key = "updates") {
                        Shelf("Updates", updates, { it.packageName }, note = "New releases of apps installed from the Store") { update, modifier ->
                            TextTile(update.name, TvGlyph.GRID, modifier, detail = update.versionName?.let { "Version $it" }, badge = "UPDATE") { open(update.packageName) }
                        }
                    }
                }
                val shown = collections
                if (shown == null) {
                    item(key = "loading") { Hint("Opening the Store…") }
                } else {
                    val notYet = shown.map { it.copy(apps = it.apps.filterNot(AppSummary::installed)) }.filter { it.apps.isNotEmpty() }
                    if (notYet.isEmpty()) item(key = "all") { Hint("Everything in the Store is on this TV already.") }
                    notYet.forEach { collection ->
                        item(key = "collection:${collection.id}") {
                            Shelf(collection.title, collection.apps, { it.packageName }, tile = tile)
                        }
                    }
                }
                item(key = "play") {
                    Shelf("Google Play", listOf(PLAY_HOME), { it }, note = "Any other app, from Google's own store") { _, modifier ->
                        DoorTile("Open Google Play", TvGlyph.GRID, modifier) { openPlay(stick, null) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StoreTile(stick: StickRuntime, app: AppSummary, modifier: Modifier, onClick: () -> Unit) {
    val stage = LocalStage.current
    val brand = remember(app.brandColor) { app.brandColor?.let { runCatching { Color(it.toColorInt()) }.getOrNull() } }
    val face by rememberStoreFace(stick, app.packageName, brand)
    val tint = face?.tint ?: brand ?: colourFor(app.name)
    FocusCard(
        onClick = onClick,
        modifier = modifier.aspectRatio(16f / 9f),
        corner = 14.dp,
        glow = glowOf(tint),
        calm = LocalCalm.current,
        onFocus = { if (it) stage.tint = tint },
    ) {
        Crossfade(face, animationSpec = tween(320), label = "logo") { loaded ->
            if (loaded != null) TilePicture(loaded, description = app.name) else BrandPicture(app.name, tint)
        }
        Badge(if (app.installed) "INSTALLED" else "GET", Modifier.align(Alignment.TopEnd).padding(8.dp), tone = if (app.installed) CathodeColors.Phosphor else CathodeColors.Ivory)
    }
}

/** An app's page: what it is, what it needs on a TV, and the one thing to do with it. Back returns to the Store. */
@Composable
private fun AppDetail(stick: StickRuntime, page: AppPage, onClose: () -> Unit, onChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val app = page.summary
    val brand = remember(app.brandColor) { app.brandColor?.let { runCatching { Color(it.toColorInt()) }.getOrNull() } }
    val face by rememberStoreFace(stick, app.packageName, brand)
    BackHandler(onBack = onClose)
    LaunchedEffect(page) { first.requestFocus() }
    val stage = LocalStage.current
    LaunchedEffect(page) { stage.tint = brand ?: colourFor(app.name) }

    fun install() {
        if (working) return
        working = true
        problem = null
        scope.launch {
            val started = stick.features.install(page)
            working = false
            if (!started) problem = "That did not work. Check the connection and try again."
            if (started && (page.update?.install ?: page.install) is InstallRoute.DirectApk) onChanged()
        }
    }

    Row(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(CathodeColors.TubeBlack.copy(alpha = 0.94f), CathodeColors.TubeBlack)))
            .focusProperties { onExit = { cancelFocusChange() } }
            .focusGroup()
            .padding(horizontal = 48.dp)
            .padding(top = 10.dp, bottom = 60.dp),
        horizontalArrangement = Arrangement.spacedBy(36.dp),
    ) {
        Box(Modifier.width(420.dp).aspectRatio(16f / 9f).glass(corner = 18.dp)) {
            if (face != null) TilePicture(face, description = app.name) else BrandPicture(app.name, brand ?: colourFor(app.name))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Label(app.name, style = CathodeType.Hero)
            Label(badgeText(app.badge), style = CathodeType.Strong, color = if (app.badge == CompatibilityBadge.DPAD_READY) CathodeColors.Phosphor else CathodeColors.Amber)
            Label(page.description, color = CathodeColors.IvoryDim, maxLines = 6)
            page.update?.let { update ->
                Label(
                    "Version ${update.versionName ?: update.availableVersionCode} is out" + (update.changes?.let { ": $it" } ?: ""),
                    color = CathodeColors.Ivory,
                    maxLines = 3,
                )
            }
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                val buttonWidth = Modifier.width(200.dp)
                when {
                    page.update != null -> DoorTile(if (working) "Updating…" else "Update", TvGlyph.GRID, buttonWidth.focusRequester(first)) { install() }
                    !app.installed -> DoorTile(if (working) "Installing…" else installLabel(page.install), TvGlyph.GRID, buttonWidth.focusRequester(first)) { install() }
                    else -> DoorTile("Open", TvGlyph.PLAY, buttonWidth.focusRequester(first)) {
                        stick.scope.launch { stick.device.launch(app.packageName) }
                    }
                }
                DoorTile("Back", TvGlyph.CLOSE, buttonWidth, onClick = onClose)
            }
            problem?.let { Label(it, color = CathodeColors.Amber) }
            if (!app.installed && page.install is InstallRoute.DirectApk) {
                Label(
                    "Not on Google Play. It downloads from its maker's own release and installs only if it really is ${app.name}.",
                    style = CathodeType.Caption,
                    color = CathodeColors.IvoryDim,
                )
            }
        }
    }
}

/** Google Play on the TV: its search for [uri], or its front page. Says so when this phone has no Play Store. */
private fun openPlay(stick: StickRuntime, uri: String?) {
    val opened = if (uri != null) {
        stick.displays.launchOnTv(Intent(Intent.ACTION_VIEW, uri.toUri()).setPackage(PLAY_PACKAGE))
    } else {
        stick.apps.launchIntent(PLAY_PACKAGE)?.let(stick.displays::launchOnTv) ?: false
    }
    if (!opened) stick.features.toasts.post(Toast(id = "store", title = "Google Play is not on this phone", body = "Apps from the Cathode Store still install"))
}

private fun badgeText(badge: CompatibilityBadge): String = when (badge) {
    CompatibilityBadge.DPAD_READY -> "Works with the remote's arrows"
    CompatibilityBadge.WORKS_WITH_CURSOR -> "Needs the touchpad cursor in places"
    CompatibilityBadge.NEEDS_CONTROLLER -> "Best with a game controller"
}

private fun installLabel(route: InstallRoute): String = when (route) {
    is InstallRoute.PlayStore -> "Get on Google Play"
    is InstallRoute.DirectApk -> "Install"
}

private const val TYPING_PAUSE_MS = 300L
private const val PLAY_PACKAGE = "com.android.vending"
private const val PLAY_SEARCH = "market://search?c=apps&q="
private const val PLAY_HOME = "play"
private const val FOCUS_TRIES = 12
