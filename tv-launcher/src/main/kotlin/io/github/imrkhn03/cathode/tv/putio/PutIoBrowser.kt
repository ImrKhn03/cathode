package io.github.imrkhn03.cathode.tv.putio

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.Aurora
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.FocusSurface
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.TvIcon
import io.github.imrkhn03.cathode.design.focusWhenReady
import io.github.imrkhn03.cathode.design.glass
import io.github.imrkhn03.cathode.putio.PutIoException
import io.github.imrkhn03.cathode.putio.PutIoFile
import io.github.imrkhn03.cathode.putio.PutIoKind
import io.github.imrkhn03.cathode.putio.PutIoLink
import io.github.imrkhn03.cathode.putio.putIoTitle
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.tv.LocalStage
import io.github.imrkhn03.cathode.tv.Stage
import kotlinx.coroutines.launch

private sealed interface Shelf {
    data object Loading : Shelf

    data class Ready(val files: List<PutIoFile>, val more: Boolean) : Shelf

    data class Failed(val message: String) : Shelf
}

@Composable
internal fun PutIoBrowser(stick: StickRuntime, start: Place, close: () -> Unit) {
    val link by stick.features.putIo.link.collectAsStateWithLifecycle()
    val stage = remember { Stage() }
    CompositionLocalProvider(LocalStage provides stage) {
        Box(Modifier.fillMaxSize().background(CathodeColors.TubeBlack)) {
            Aurora(stage.tint, Modifier.fillMaxSize())
            when (val current = link) {
                is PutIoLink.Linked -> Folders(stick, start, current.username, close)
                else -> LinkCard(stick, current, Modifier.align(Alignment.Center), close)
            }
        }
    }
}

@Composable
private fun Folders(stick: StickRuntime, start: Place, username: String?, close: () -> Unit) {
    val trail = remember { mutableStateListOf(start) }
    val here = trail.last()
    var reload by remember { mutableIntStateOf(0) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    BackHandler { if (trail.size > 1) trail.removeAt(trail.lastIndex) else close() }

    fun open(file: PutIoFile) {
        problem = null
        if (file.kind == PutIoKind.FOLDER) {
            trail += Place(file.id, putIoTitle(file.name, file.kind))
            return
        }
        scope.launch {
            try {
                stick.features.putIo.play(file.id)
            } catch (e: PutIoException) {
                problem = e.message
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 52.dp, end = 52.dp, top = 30.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Label("PUT.IO", style = CathodeType.Overline, color = CathodeColors.Phosphor)
                Label(here.name, style = CathodeType.Display.copy(fontSize = 30.sp), maxLines = 1)
                if (trail.size > 1) {
                    Label(trail.dropLast(1).joinToString("  ›  ") { it.name }, style = CathodeType.Caption, color = CathodeColors.IvoryDim, maxLines = 1)
                }
            }
            username?.let { Label(it, style = CathodeType.Caption, color = CathodeColors.IvoryDim) }
        }
        problem?.let { Label(it, Modifier.padding(start = 52.dp, top = 8.dp), color = CathodeColors.Amber) }
        AnimatedContent(
            targetState = here to reload,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) },
            label = "folder",
        ) { (place, attempt) ->
            FolderGrid(stick, place, attempt, onOpen = ::open, onRetry = { reload++ })
        }
    }
}

@Composable
private fun FolderGrid(stick: StickRuntime, place: Place, attempt: Int, onOpen: (PutIoFile) -> Unit, onRetry: () -> Unit) {
    val shelf by produceState<Shelf>(Shelf.Loading, place.id, attempt) {
        value = try {
            val folder = stick.features.putIo.list(place.id)
            Shelf.Ready(folder.files.filter(::watchable).sortedBy { it.kind != PutIoKind.FOLDER }, folder.more)
        } catch (e: PutIoException) {
            Shelf.Failed(e.message ?: "put.io cannot be reached")
        }
    }
    val first = remember { FocusRequester() }
    when (val current = shelf) {
        Shelf.Loading -> Message("Opening ${place.name}…", null)
        is Shelf.Failed -> Message(current.message, "Try again", onRetry)
        is Shelf.Ready -> if (current.files.isEmpty()) {
            Message("Nothing to watch or hear in here", null)
        } else {
            LaunchedEffect(place.id) { first.focusWhenReady() }
            LazyVerticalGrid(
                columns = GridCells.Fixed(COLUMNS),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 48.dp, vertical = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                itemsIndexed(current.files, key = { _, file -> file.id }) { index, file ->
                    PutIoTile(stick, file, if (index == 0) Modifier.focusRequester(first) else Modifier, onOpen)
                }
                if (current.more) {
                    item(span = { GridItemSpan(COLUMNS) }) {
                        Label("This folder holds more than the TV lists. Search from the remote to find the rest.", style = CathodeType.Caption, color = CathodeColors.IvoryDim)
                    }
                }
            }
        }
    }
}

@Composable
private fun Message(text: String, action: String?, onAction: () -> Unit = {}) {
    val button = remember { FocusRequester() }
    if (action != null) LaunchedEffect(text) { button.focusWhenReady() }
    Column(Modifier.fillMaxSize().padding(bottom = 80.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Label(text, color = CathodeColors.IvoryDim, align = TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(18.dp))
            Button(action, Modifier.focusRequester(button), onAction)
        }
    }
}

/** Not linked yet: the code to type in at put.io/link, with put.io's own QR code for it. */
@Composable
private fun LinkCard(stick: StickRuntime, link: PutIoLink, modifier: Modifier, close: () -> Unit) {
    val putIo = stick.features.putIo
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    val action = remember { FocusRequester() }
    LaunchedEffect(link) { action.focusWhenReady() }
    BackHandler {
        putIo.cancelLinking()
        close()
    }
    Column(
        modifier.width(560.dp).glass(corner = 26.dp).padding(horizontal = 40.dp, vertical = 34.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Label("PUT.IO", style = CathodeType.Overline, color = CathodeColors.Phosphor)
        Spacer(Modifier.height(10.dp))
        when (link) {
            is PutIoLink.Waiting -> {
                val qr by produceState<ImageBitmap?>(null, link.qrCodeUrl) {
                    value = link.qrCodeUrl?.let { stick.pictures.load(it, QR_PX)?.asImageBitmap() }
                }
                Label("On your phone, go to put.io/link and enter", color = CathodeColors.IvoryDim, align = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Label(link.code, style = CathodeType.Display.copy(fontSize = 44.sp, letterSpacing = 6.sp))
                qr?.let {
                    Spacer(Modifier.height(14.dp))
                    Image(it, "QR code for linking put.io", Modifier.size(150.dp).background(CathodeColors.Ivory, RoundedCornerShape(12.dp)).padding(8.dp))
                }
                Spacer(Modifier.height(14.dp))
                Label("This screen moves on by itself once you have.", style = CathodeType.Caption, color = CathodeColors.IvoryDim)
                Spacer(Modifier.height(18.dp))
                Button("Cancel", Modifier.focusRequester(action)) { putIo.cancelLinking() }
            }
            else -> {
                Label(
                    if (link == PutIoLink.Rejected) "put.io no longer accepts this TV" else "Watch your put.io files on the TV",
                    style = CathodeType.Title,
                    align = TextAlign.Center,
                )
                Spacer(Modifier.height(10.dp))
                Label(
                    if (putIo.canLinkByCode) {
                        "Link it once with a short code. Nothing is typed on the TV."
                    } else {
                        "First add a put.io app ID or token in Settings › put.io. Create an app under OAuth apps in your put.io settings to get both."
                    },
                    color = CathodeColors.IvoryDim,
                    align = TextAlign.Center,
                )
                problem?.let {
                    Spacer(Modifier.height(10.dp))
                    Label(it, color = CathodeColors.Amber, align = TextAlign.Center)
                }
                Spacer(Modifier.height(20.dp))
                if (putIo.canLinkByCode) {
                    Button("Show a link code", Modifier.focusRequester(action)) {
                        problem = null
                        scope.launch {
                            try {
                                putIo.startLinking()
                            } catch (e: PutIoException) {
                                problem = e.message
                            }
                        }
                    }
                } else {
                    Button("Back", Modifier.focusRequester(action), close)
                }
            }
        }
    }
}

@Composable
private fun Button(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.height(46.dp),
        shape = RoundedCornerShape(23.dp),
        color = CathodeColors.GlassRaised,
        focusedColor = CathodeColors.Ivory,
    ) { focused ->
        Row(Modifier.align(Alignment.Center).padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(text, style = CathodeType.Strong, color = if (focused) CathodeColors.TubeBlack else CathodeColors.Ivory)
        }
    }
}

private const val COLUMNS = 4
private const val QR_PX = 360
