package io.github.imrkhn03.cathode.tv.putio

import io.github.imrkhn03.cathode.stick.core.PUTIO_PACKAGE
import io.github.imrkhn03.cathode.tv.art.BrandPicture
import io.github.imrkhn03.cathode.tv.art.TilePicture
import io.github.imrkhn03.cathode.tv.art.rememberStoreFace
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.FocusCard
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.TvIcon
import io.github.imrkhn03.cathode.putio.PutIoFile
import io.github.imrkhn03.cathode.putio.PutIoKind
import io.github.imrkhn03.cathode.putio.putIoTitle
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.tv.LocalCalm
import io.github.imrkhn03.cathode.tv.LocalStage
import io.github.imrkhn03.cathode.tv.glowOf

/** put.io as an app among the others: its own logo, and OK opens put.io on the TV, linked or not. */
@Composable
internal fun PutIoAppTile(stick: StickRuntime, modifier: Modifier = Modifier) {
    val stage = LocalStage.current
    val context = LocalContext.current
    val face by rememberStoreFace(stick, PUTIO_PACKAGE, PUTIO_BRAND)
    val tint = face?.tint ?: PUTIO_BRAND
    FocusCard(
        onClick = { stick.displays.launchOnTv(PutIoActivity.intent(context)) },
        modifier = modifier.aspectRatio(16f / 9f),
        corner = 14.dp,
        glow = glowOf(tint),
        calm = LocalCalm.current,
        onFocus = { if (it) stage.tint = tint },
    ) {
        Crossfade(face, animationSpec = tween(320), label = "logo") { loaded ->
            if (loaded != null) TilePicture(loaded, description = "put.io") else BrandPicture("put.io", tint)
        }
    }
}

private val PUTIO_BRAND = Color(0xFFFDCE45)

/** Folders, films and music worth a tile on a TV. Documents and archives stay on put.io. */
internal fun watchable(file: PutIoFile): Boolean = file.kind in WATCHABLE

private val WATCHABLE = setOf(PutIoKind.FOLDER, PutIoKind.VIDEO, PutIoKind.AUDIO)

/** One put.io file. A video shows the frame put.io took from it; a folder and a song show their kind. */
@Composable
internal fun PutIoTile(stick: StickRuntime, file: PutIoFile, modifier: Modifier = Modifier, onOpen: (PutIoFile) -> Unit) {
    val stage = LocalStage.current
    val tint = when (file.kind) {
        PutIoKind.FOLDER -> CathodeColors.DeepPhosphor
        PutIoKind.AUDIO -> AUDIO_TINT
        else -> VIDEO_TINT
    }
    val title = putIoTitle(file.name, file.kind)
    val frame by produceState<ImageBitmap?>(null, file.screenshot) {
        value = file.screenshot?.let { stick.pictures.load(it, FRAME_WIDTH_PX)?.asImageBitmap() }
    }
    FocusCard(
        onClick = { onOpen(file) },
        modifier = modifier.aspectRatio(16f / 9f).semantics { contentDescription = title },
        corner = 14.dp,
        glow = glowOf(tint),
        calm = LocalCalm.current,
        onFocus = { if (it) stage.tint = tint },
    ) { focused ->
        Box(
            Modifier.fillMaxSize().drawBehind {
                drawRect(Brush.linearGradient(listOf(tint.copy(alpha = 0.55f), CathodeColors.Glass)))
            },
        )
        Crossfade(frame, animationSpec = tween(320), label = "frame") { picture ->
            if (picture != null) {
                Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TvIcon(
                        when (file.kind) {
                            PutIoKind.FOLDER -> TvGlyph.FOLDER
                            PutIoKind.AUDIO -> TvGlyph.NOTE
                            else -> TvGlyph.PLAY
                        },
                        Modifier.padding(bottom = 16.dp).size(34.dp),
                        color = if (focused) CathodeColors.Ivory else CathodeColors.IvoryDim,
                    )
                }
            }
        }
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))))
                .padding(horizontal = 12.dp).padding(top = 18.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.Bottom,
        ) {
            Label(title, style = CathodeType.Caption.copy(fontSize = 13.sp), color = CathodeColors.Ivory, maxLines = 2)
        }
        if (file.startFromSeconds != null && file.kind == PutIoKind.VIDEO) {
            Label(
                "RESUME",
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                style = CathodeType.Overline.copy(fontSize = 9.sp),
            )
        }
    }
}

private val VIDEO_TINT = Color(0xFF2F6FA8)
private val AUDIO_TINT = Color(0xFF8A4FB5)
private const val FRAME_WIDTH_PX = 560
