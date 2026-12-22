package io.github.imrkhn03.cathode.tv.settings

import androidx.compose.ui.focus.FocusDirection
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.FocusSurface
import io.github.imrkhn03.cathode.design.Label

@Composable
internal fun Fact(name: String, value: String, tone: Color = CathodeColors.Ivory, note: String? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Label(name, modifier = Modifier.width(250.dp), color = CathodeColors.IvoryDim)
        Column(Modifier.weight(1f)) {
            Label(value, color = tone)
            note?.let { Label(it, style = CathodeType.Caption, color = CathodeColors.IvoryDim) }
        }
    }
}

@Composable
internal fun Heading(text: String) {
    Label(text.uppercase(), modifier = Modifier.padding(top = 10.dp), style = CathodeType.Overline, color = CathodeColors.Phosphor)
}

@Composable
internal fun Notice(text: String, tone: Color = CathodeColors.IvoryDim) {
    Label(text, modifier = Modifier.padding(vertical = 2.dp), color = tone)
}

@Composable
internal fun ActionRow(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    selected: Boolean = false,
    tone: Color = CathodeColors.Ivory,
    onClick: () -> Unit,
) {
    SettingRow(title, detail, modifier, tone, onClick, leading = {
        Box(
            Modifier
                .size(8.dp)
                .background(if (selected) CathodeColors.Phosphor else Color.Transparent, CircleShape),
        )
        Spacer(Modifier.width(12.dp))
    })
}

@Composable
internal fun ToggleRow(
    title: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    detail: String? = null,
    onChange: (Boolean) -> Unit,
) {
    SettingRow(title, detail, modifier, onClick = { onChange(!checked) }) {
        Box(
            Modifier
                .size(width = 38.dp, height = 20.dp)
                .background(if (checked) CathodeColors.DeepPhosphor else CathodeColors.IvoryFaint, CircleShape)
                .padding(3.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(Modifier.size(14.dp).background(if (checked) CathodeColors.Phosphor else CathodeColors.IvoryDim, CircleShape))
        }
    }
}

@Composable
internal fun ChoiceRow(
    title: String,
    options: List<String>,
    selected: Int,
    modifier: Modifier = Modifier,
    detail: String? = null,
    onSelect: (Int) -> Unit,
) {
    if (options.isEmpty()) return
    val current = selected.coerceIn(options.indices)
    SettingRow(
        title = title,
        detail = detail,
        modifier = modifier.onLeftRight(
            onLeft = { if (current > 0) onSelect(current - 1) },
            onRight = { if (current < options.lastIndex) onSelect(current + 1) },
        ),
        onClick = { onSelect((current + 1) % options.size) },
    ) { focused ->
        val arrows = if (focused) CathodeColors.Phosphor else CathodeColors.IvoryFaint
        Label("‹", color = if (current > 0) arrows else Color.Transparent)
        Label(options[current], modifier = Modifier.padding(horizontal = 10.dp))
        Label("›", color = if (current < options.lastIndex) arrows else Color.Transparent)
    }
}

@Composable
internal fun SliderRow(
    title: String,
    value: Int,
    range: IntRange,
    valueText: String,
    modifier: Modifier = Modifier,
    step: Int = 1,
    detail: String? = null,
    barWidth: Dp = 170.dp,
    onClick: () -> Unit = {},
    onChange: (Int) -> Unit,
) {
    val span = (range.last - range.first).coerceAtLeast(1)
    val filled = (value.coerceIn(range) - range.first).toFloat() / span
    SettingRow(
        title = title,
        detail = detail,
        modifier = modifier.onLeftRight(
            onLeft = { onChange((value - step).coerceIn(range)) },
            onRight = { onChange((value + step).coerceIn(range)) },
        ),
        onClick = onClick,
    ) { focused ->
        Box(Modifier.width(barWidth).height(6.dp).background(CathodeColors.IvoryFaint, CircleShape)) {
            Box(
                Modifier
                    .fillMaxWidth(filled)
                    .fillMaxHeight()
                    .background(if (focused) CathodeColors.Phosphor else CathodeColors.DeepPhosphor, CircleShape),
            )
        }
        Label(valueText, modifier = Modifier.padding(start = 12.dp).widthIn(min = 40.dp), maxLines = 1)
    }
}

/**
 * Landing on the field opens the remote's keyboard; Done there runs [onDone] and lets go of the field.
 * Up and down always leave it, as on any TV, so a field never traps the D-pad.
 */
@Composable
internal fun TextEntryRow(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
    keyboard: KeyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
    onDone: () -> Unit = {},
) {
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = CathodeType.Body,
        cursorBrush = SolidColor(CathodeColors.Phosphor),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = {
            onDone()
            focus.moveFocus(FocusDirection.Down)
        }),
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                val direction = when (event.key) {
                    Key.DirectionUp -> FocusDirection.Up
                    Key.DirectionDown -> FocusDirection.Down
                    else -> return@onPreviewKeyEvent false
                }
                event.type == KeyEventType.KeyDown && focus.moveFocus(direction)
            }
            .background(if (focused) CathodeColors.GlassRaised else CathodeColors.TubeBlack, RoundedCornerShape(10.dp))
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) CathodeColors.Phosphor else CathodeColors.IvoryFaint,
                shape = RoundedCornerShape(10.dp),
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        decorationBox = { field ->
            Box {
                if (value.isEmpty()) Label(placeholder, color = CathodeColors.IvoryDim)
                field()
            }
        },
    )
}

@Composable
private fun SettingRow(
    title: String,
    detail: String?,
    modifier: Modifier,
    tone: Color = CathodeColors.Ivory,
    onClick: () -> Unit,
    leading: @Composable RowScope.() -> Unit = {},
    trailing: @Composable RowScope.(focused: Boolean) -> Unit = {},
) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = CathodeColors.TubeBlack,
        focusedColor = CathodeColors.GlassRaised,
        focusedScale = 1.015f,
    ) { focused ->
        Row(Modifier.padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            leading()
            Column(Modifier.weight(1f)) {
                Label(title, color = tone)
                detail?.let { Label(it, style = CathodeType.Caption, color = CathodeColors.IvoryDim) }
            }
            trailing(focused)
        }
    }
}

private fun Modifier.onLeftRight(onLeft: () -> Unit, onRight: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    val move = when (event.key) {
        Key.DirectionLeft -> onLeft
        Key.DirectionRight -> onRight
        else -> return@onPreviewKeyEvent false
    }
    if (event.type == KeyEventType.KeyDown) move()
    true
}
