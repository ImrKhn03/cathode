package io.github.imrkhn03.cathode.tv.overlay

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.TvIcon
import io.github.imrkhn03.cathode.smarthome.DoorbellEvent
import io.github.imrkhn03.cathode.stick.StickRuntime
import kotlinx.coroutines.delay

/** Who is at the door, from the doorbell camera, refreshed every second until someone presses OK. */
@Composable
internal fun DoorbellPopup(stick: StickRuntime, event: DoorbellEvent) {
    val picture by produceState<ImageBitmap?>(null, event.id) {
        while (true) {
            stick.features.doorbellPicture(event)?.let { value = it.asImageBitmap() }
            delay(REFRESH_MS)
        }
    }
    Column(Modifier.width(400.dp).floating(corner = 20.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(CathodeColors.Glass),
            contentAlignment = Alignment.Center,
        ) {
            picture?.let { Image(it, event.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                ?: TvIcon(TvGlyph.BELL, Modifier.size(40.dp), color = CathodeColors.IvoryDim)
            Row(
                Modifier.align(Alignment.TopStart).padding(12.dp)
                    .background(CathodeColors.TubeBlack.copy(alpha = 0.66f), RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(7.dp).background(CathodeColors.Red, CircleShape))
                Label("LIVE", style = CathodeType.Overline, color = CathodeColors.Ivory, maxLines = 1)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TvIcon(TvGlyph.BELL, color = CathodeColors.Phosphor)
            Label(event.title, style = CathodeType.Strong, maxLines = 1, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(4.dp))
            Label("OK to dismiss", style = CathodeType.Caption, color = CathodeColors.IvoryDim, maxLines = 1)
        }
    }
}

private const val REFRESH_MS = 1_000L
