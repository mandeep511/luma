package app.luma.feature.editor.video.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.video.SavedFrame
import kotlinx.coroutines.delay

/**
 * Export one frame as a photo. The playhead is the address: pause where the frame is right, then
 * save it. The button reports the exact time it will write, so there is no mystery about which
 * frame leaves the editor.
 *
 * Success is a receipt, not a toast: Google Photos' frame exporter names the photo as created and
 * offers "View photo" (photos_varenyky_export_frame_photo_created_*). A toast would let the result
 * disappear before the person can check it, and this is the one action in the editor that leaves a
 * new item in the library.
 */
@Composable
internal fun VideoFramePanel(
    positionMs: () -> Long,
    saving: Boolean,
    saved: SavedFrame?,
    error: String?,
    onSave: () -> Unit,
    onViewPhoto: (SavedFrame) -> Unit,
    onDismissReceipt: () -> Unit,
) {
    val time by
        produceState(initialValue = 0L) {
            while (true) {
                value = positionMs()
                delay(250)
            }
        }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        when {
            saved != null -> {
                LumaText("Photo created", style = LumaTheme.typography.headline)
                LumaText(
                    saved.displayName,
                    style = LumaTheme.typography.body,
                    modifier = Modifier.padding(top = 4.dp),
                )
                LumaText(
                    "Saved to Pictures/Gallery · ${saved.widthPx} × ${saved.heightPx}",
                    style = LumaTheme.typography.caption,
                    color = LumaTheme.colors.contentSecondary,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LumaButton(
                        "View photo",
                        onClick = { onViewPhoto(saved) },
                        modifier = Modifier.weight(1f),
                    )
                    LumaButton(
                        "Done",
                        onClick = onDismissReceipt,
                        style = LumaButtonStyle.Secondary,
                    )
                }
            }
            else -> {
                LumaText("Save this frame", style = LumaTheme.typography.headline)
                LumaText(
                    "At ${VideoTimelineMath.timecode(time)} · Saved to Pictures/Gallery",
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (error != null) {
                    LumaText(
                        error,
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Spacer(Modifier.height(14.dp))
                LumaButton(
                    text =
                        when {
                            saving -> "Saving frame"
                            error != null -> "Try saving again"
                            else -> "Save frame as photo"
                        },
                    onClick = onSave,
                    enabled = !saving,
                    loading = saving,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
