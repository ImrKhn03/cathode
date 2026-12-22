package io.github.imrkhn03.cathode.tv.settings.system

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.Label
import io.github.imrkhn03.cathode.stick.StickRuntime
import io.github.imrkhn03.cathode.stick.core.TextSize
import io.github.imrkhn03.cathode.tv.settings.ChoiceRow
import io.github.imrkhn03.cathode.tv.settings.Heading
import io.github.imrkhn03.cathode.tv.settings.Notice
import io.github.imrkhn03.cathode.tv.settings.ToggleRow
import kotlinx.coroutines.launch

@Composable
internal fun AccessibilityPage(stick: StickRuntime) {
    val system = stick.system
    val scope = rememberCoroutineScope()
    val choices by system.accessibility.collectAsStateWithLifecycle()
    ChoiceRow(
        title = "Text size",
        options = TextSize.entries.map { it.words },
        selected = choices.textSize.ordinal,
        detail = "Left and right change it",
    ) { scope.launch { system.setTextSize(TextSize.entries[it]) } }
    ToggleRow("High contrast focus ring", choices.highContrastFocus, detail = "A thick white outline on whatever the D-pad is on") { on ->
        scope.launch { system.setHighContrastFocus(on) }
    }
    ToggleRow("Reduced motion", choices.reducedMotion, detail = "Things appear in place instead of sliding and growing") { on ->
        scope.launch { system.setReducedMotion(on) }
    }

    Heading("How it will look")
    val body = CathodeType.Body
    Box(
        Modifier
            .padding(top = 4.dp)
            .border(
                width = if (choices.highContrastFocus) 4.dp else 2.dp,
                color = if (choices.highContrastFocus) Color.White else CathodeColors.Phosphor,
                shape = RoundedCornerShape(10.dp),
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Label(
            "The quick brown fox jumps over the lazy dog",
            style = body.copy(fontSize = body.fontSize * choices.textSize.scale, lineHeight = body.lineHeight * choices.textSize.scale),
        )
    }
    Notice("Saved on this TV for its own screens to follow.")
}
