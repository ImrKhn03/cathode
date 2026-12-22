package io.github.imrkhn03.cathode.tv.home

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.FocusSurface
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.glass
import io.github.imrkhn03.cathode.protocol.AppEntry
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.ShelfPrefs
import io.github.imrkhn03.cathode.tv.art.TilePicture
import io.github.imrkhn03.cathode.tv.art.rememberTileFace
import kotlinx.coroutines.launch

private class MenuAction(val title: String, val danger: Boolean = false, val run: () -> Unit)

/** What press-and-hold on a tile offers. It closes after any choice. */
@Composable
internal fun TileMenu(stick: StickRuntime, app: AppEntry, prefs: ShelfPrefs, onDismiss: () -> Unit) {
    val face by rememberTileFace(stick, app.packageName)
    val first = remember { FocusRequester() }
    val name = app.packageName
    fun change(edit: (ShelfPrefs) -> ShelfPrefs): () -> Unit = { stick.scope.launch { stick.shelf.update(edit) } }
    fun open(intent: Intent): () -> Unit = { stick.displays.launchOnTv(intent) }
    val pinned = name in prefs.pinned
    val hidden = name in prefs.hidden
    val actions = listOfNotNull(
        MenuAction("Open") { stick.scope.launch { stick.device.launch(name) } },
        MenuAction(if (pinned) "Remove from Favourites" else "Add to Favourites", run = change { it.pinToggled(name) }).takeUnless { hidden },
        MenuAction("Move left", run = change { it.moved(name, -1) }).takeIf { pinned && prefs.pinned.first() != name },
        MenuAction("Move right", run = change { it.moved(name, 1) }).takeIf { pinned && prefs.pinned.last() != name },
        MenuAction(if (hidden) "Show on Home again" else "Hide from Home", run = change { it.hiddenToggled(name) }),
        MenuAction("App info", run = open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", name, null)))),
        MenuAction("Uninstall", danger = true, run = open(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", name, null)))),
    )
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        LaunchedEffect(Unit) { first.requestFocus() }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Row(
                Modifier.width(520.dp).glass(corner = 24.dp, opacity = 0.9f).padding(26.dp),
                horizontalArrangement = Arrangement.spacedBy(26.dp),
            ) {
                Column(Modifier.width(190.dp)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp))) {
                        TilePicture(face, name = app.label)
                    }
                    Spacer(Modifier.height(14.dp))
                    Label(app.label, style = CathodeType.Title, maxLines = 2)
                    Spacer(Modifier.height(4.dp))
                    Label(name, style = CathodeType.Caption, color = CathodeColors.IvoryDim, maxLines = 2)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    actions.forEachIndexed { index, action ->
                        FocusSurface(
                            onClick = {
                                action.run()
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth().then(if (index == 0) Modifier.focusRequester(first) else Modifier),
                            shape = RoundedCornerShape(10.dp),
                            color = Color.White.copy(alpha = 0.05f),
                            focusedScale = 1.03f,
                        ) {
                            Label(
                                action.title,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                                color = if (action.danger) CathodeColors.Red else CathodeColors.Ivory,
                            )
                        }
                    }
                }
            }
        }
    }
}
