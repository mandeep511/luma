package app.luma.feature.editor.video.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme

/**
 * Accessible alternative to dragging a handle: type a time or step by the measured frame duration.
 * The editor clamps the result against the other edge, so an out-of-range entry cannot invert the
 * selection.
 */
@Composable
internal fun VideoTrimPointDialog(
    isIn: Boolean,
    currentMs: Long,
    frameStepMs: Long,
    onApply: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by
        rememberSaveable(currentMs) {
            mutableStateOf(VideoTimelineMath.timecode(currentMs))
        }
    val parsed = VideoTimelineMath.parseTimecode(text)
    val valid = parsed != null
    fun step(steps: Int) {
        val base = VideoTimelineMath.parseTimecode(text) ?: currentMs
        text = VideoTimelineMath.timecode((base + steps * frameStepMs).coerceAtLeast(0L))
    }
    LumaDialog(
        title = if (isIn) "Start time" else "End time",
        confirmLabel = "Apply",
        onConfirm = { if (parsed != null) onApply(parsed) },
        onDismissRequest = onDismiss,
        body =
            if (isIn) "The copy starts here. The in point stays before the out point."
            else "The copy stops here. The out point stays after the in point.",
        details = {
            LumaTextField(
                value = text,
                onValueChange = { s ->
                    text = s.filter { it.isDigit() || it == ':' || it == '.' || it == ',' }.take(16)
                },
                label = "Time",
                helper = "Seconds or minutes:seconds, with up to three decimal places.",
                error = if (!valid && text.isNotEmpty()) "Enter a time such as 12.4" else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LumaButton(
                    "−1 step",
                    onClick = { step(-1) },
                    style = LumaButtonStyle.Secondary,
                    modifier = Modifier.weight(1f),
                )
                LumaButton(
                    "+1 step",
                    onClick = { step(1) },
                    style = LumaButtonStyle.Secondary,
                    modifier = Modifier.weight(1f),
                )
            }
            LumaText(
                "One step is ${frameStepMs} ms, measured from this clip's frame rate.",
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
            )
        },
    )
}
