package app.luma.feature.editor.video.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaAdjustmentSlider
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.video.MaxMotionKeys
import app.luma.feature.editor.video.MotionKey
import app.luma.feature.editor.video.VideoEditSession
import app.luma.feature.editor.video.keyAt
import kotlin.math.roundToInt

@Composable
internal fun VideoMotionPanel(session: VideoEditSession, positionMs: () -> Long, seek: (Long) -> Unit) {
    val edit = session.history.present
    val treatment = edit.treatment
    val keys = treatment.motion
    var draft by remember(edit) { mutableStateOf<MotionKey?>(null) }

    fun open(ms: Long) {
        seek(ms.coerceIn(edit.startMs, edit.endMs - 1))
        draft = keyAt(keys, ms)
    }

    Column(Modifier.padding(16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LumaText(
            when {
                keys.size >= MaxMotionKeys -> "Keyframe limit reached. Tap a time to edit or remove."
                keys.size < 2 -> "Set two keyframes to pan or zoom between them."
                else -> "Tap a time to edit its framing."
            },
            style = LumaTheme.typography.caption,
            color = LumaTheme.colors.contentSecondary,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (keys.size < MaxMotionKeys) {
                LumaButton("Set keyframe", onClick = {
                    open(positionMs().coerceIn(edit.startMs, edit.endMs - 1))
                })
            }
            keys.forEach { key ->
                val time = VideoTimelineMath.timecode(key.sourceMs)
                val outside = key.sourceMs !in edit.startMs until edit.endMs
                LumaFilterChip(
                    if (outside) "$time · trimmed" else time,
                    draft?.sourceMs == key.sourceMs,
                    { open(key.sourceMs) },
                )
            }
        }
    }
    draft?.let { key ->
        val others = keys.filterNot { it.sourceMs == key.sourceMs }
        fun applyKeys(updated: List<MotionKey>) {
            session.setTreatment(treatment.copy(motion = updated))
            draft = null
        }
        LumaDialog(
            title = "Keyframe · ${VideoTimelineMath.timecode(key.sourceMs)}",
            confirmLabel = "Done",
            onDismissRequest = { draft = null },
            onConfirm = { applyKeys((others + key).sortedBy { it.sourceMs }) },
            details = {
                Column {
                    LumaAdjustmentSlider(
                        value = { key.zoom },
                        onValueChange = { draft = key.copy(zoom = it) },
                        label = "Zoom",
                        valueRange = 1f..4f,
                        neutral = 1f,
                        detentEnabled = false,
                        valueText = { "${(it * 100).roundToInt()}%" },
                    )
                    LumaAdjustmentSlider(
                        value = { key.x },
                        onValueChange = { draft = key.copy(x = it) },
                        label = "Left to right",
                        valueRange = -1f..1f,
                        enabled = key.zoom > 1f,
                        valueText = { "${(it * 100).roundToInt()}%" },
                    )
                    LumaAdjustmentSlider(
                        value = { key.y },
                        onValueChange = { draft = key.copy(y = it) },
                        label = "Up to down",
                        valueRange = -1f..1f,
                        enabled = key.zoom > 1f,
                        valueText = { "${(it * 100).roundToInt()}%" },
                    )
                    if (others.size < keys.size) {
                        LumaButton("Remove keyframe", onClick = { applyKeys(others) }, style = LumaButtonStyle.Text)
                    }
                }
            },
        )
    }
}
