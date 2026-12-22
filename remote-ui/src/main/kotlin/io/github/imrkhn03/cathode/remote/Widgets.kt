package io.github.imrkhn03.cathode.remote

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.imrkhn03.cathode.design.CathodeColors
import io.github.imrkhn03.cathode.design.CathodeType
import io.github.imrkhn03.cathode.design.TvGlyph
import io.github.imrkhn03.cathode.design.TvIcon
import io.github.imrkhn03.cathode.protocol.ErrorCode
import io.github.imrkhn03.cathode.remote.client.CallResult
import io.github.imrkhn03.cathode.remote.client.RemoteController
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The connected TV as a screen uses it: feature calls that answer with data, or tell the person why not. */
internal class Tv(val controller: RemoteController, val deviceId: String, private val tell: (String) -> Unit) {
    /** The answer, or null after telling the person why there is none. */
    suspend fun call(feature: String, action: String, vararg args: Pair<String, Any?>, timeoutMs: Long = CALL_TIMEOUT_MS): JsonElement? =
        when (val result = controller.call(feature, action, json(*args), timeoutMs)) {
            is CallResult.Ok -> result.data
            is CallResult.Refused -> {
                tell(if (result.code == ErrorCode.FORBIDDEN) "This phone is not allowed to do that on this TV" else result.message)
                null
            }
            CallResult.Unreachable -> {
                tell("The TV did not answer")
                null
            }
        }

    /** As [call], but says nothing when the TV refuses: for reading state a screen can do without. */
    suspend fun read(feature: String, action: String, vararg args: Pair<String, Any?>): JsonElement? =
        (controller.call(feature, action, json(*args)) as? CallResult.Ok)?.data

    fun say(message: String) = tell(message)

    private companion object {
        const val CALL_TIMEOUT_MS = 8_000L
    }
}

internal fun json(vararg args: Pair<String, Any?>): JsonObject = JsonObject(
    args.mapNotNull { (key, value) ->
        when (value) {
            null -> null
            is JsonElement -> key to value
            is String -> key to JsonPrimitive(value)
            is Number -> key to JsonPrimitive(value)
            is Boolean -> key to JsonPrimitive(value)
            else -> error("A feature argument must be text, a number, a switch or JSON")
        }
    }.toMap(),
)

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        modifier = modifier.padding(top = 12.dp),
        style = CathodeType.Overline,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
internal fun Notice(text: String, tone: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Surface(color = CathodeColors.Glass, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text(text, modifier = Modifier.padding(16.dp), color = tone)
    }
}

/** A row that opens something: an icon, a title, a line under it and whatever sits at the end. */
@Composable
internal fun EntryRow(
    title: String,
    detail: String? = null,
    glyph: TvGlyph? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Surface(
        color = CathodeColors.Glass,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f).clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (glyph != null) {
                TvIcon(glyph, Modifier.size(22.dp), color = CathodeColors.Phosphor)
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (detail != null) {
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            trailing()
        }
    }
}

@Composable
internal fun SwitchRow(title: String, checked: Boolean, detail: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    EntryRow(title, detail, enabled = enabled, onClick = { onChange(!checked) }) {
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}
