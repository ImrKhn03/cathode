@file:OptIn(ExperimentalFoundationApi::class)

package io.github.imrkhn03.cathode.tv.panel

import android.app.ActivityManager
import android.graphics.BitmapFactory
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.FocusCard
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.focusWhenReady
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.recents.RecentApp
import io.github.imrkhn03.cathode.tv.RowPivot
import io.github.imrkhn03.cathode.tv.art.TilePicture
import io.github.imrkhn03.cathode.tv.art.rememberTileFace
import io.github.imrkhn03.cathode.tv.home.EmptyState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Double-press Home: the apps used lately, each as it looked when it was left. */
@Composable
internal fun Switcher(stick: StickRuntime, onClose: () -> Unit) {
    val recent by stick.recents.recent.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val first = remember { FocusRequester() }

    if (recent.isEmpty()) {
        EmptyState("Nothing open yet", "Apps you open show up here, newest first.", TvGlyph.GRID)
        return
    }
    LaunchedEffect(recent.first().packageName) { first.focusWhenReady() }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 50.dp, end = 50.dp), verticalAlignment = Alignment.Bottom) {
            Label("Recent", style = CathodeType.Title)
            Spacer(Modifier.width(12.dp))
            Label("OK to switch  ·  Up to close the app", style = CathodeType.Caption, color = CathodeColors.IvoryDim)
        }
        Spacer(Modifier.height(16.dp))
        CompositionLocalProvider(LocalBringIntoViewSpec provides RowPivot) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 50.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                itemsIndexed(recent, key = { _, app -> app.packageName }) { index, app ->
                    RecentCard(
                        stick,
                        app,
                        modifier = (if (index == 0) Modifier.focusRequester(first) else Modifier).onPreviewKeyEvent { event ->
                            val closing = event.type == KeyEventType.KeyDown && (event.key == Key.DirectionUp || event.key == Key.Menu)
                            if (closing) {
                                context.getSystemService(ActivityManager::class.java).killBackgroundProcesses(app.packageName)
                                stick.recents.forget(app.packageName)
                            }
                            closing
                        },
                    ) {
                        scope.launch {
                            onClose()
                            stick.device.launch(app.packageName)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentCard(stick: StickRuntime, app: RecentApp, modifier: Modifier, onClick: () -> Unit) {
    val shot by produceState<ImageBitmap?>(null, app.shotFile, app.atMs) { value = decoded(app.shotFile) }
    val face by rememberTileFace(stick, app.packageName)
    Column(Modifier.width(300.dp)) {
        FocusCard(onClick = onClick, modifier = modifier.fillMaxWidth().aspectRatio(16f / 9f), corner = 16.dp, focusedScale = 1.06f) {
            val picture = shot
            if (picture != null) {
                Image(picture, app.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                TilePicture(face, description = app.label)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            face?.takeIf { !it.banner }?.let {
                Image(it.picture, null, Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
            }
            Label(app.label, style = CathodeType.Strong, maxLines = 1)
        }
    }
}

private suspend fun decoded(file: File?): ImageBitmap? = file?.let {
    withContext(Dispatchers.IO) { BitmapFactory.decodeFile(it.path)?.asImageBitmap() }
}
