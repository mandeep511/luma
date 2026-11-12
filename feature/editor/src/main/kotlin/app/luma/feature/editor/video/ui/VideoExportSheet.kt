package app.luma.feature.editor.video.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaLinearProgress
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaProgressRing
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.VideoExportUi
import app.luma.feature.editor.video.VideoExportMath
import app.luma.feature.editor.video.VideoSourceInfo
import app.luma.feature.editor.video.VideoTrimPlan
import kotlin.math.roundToInt

/**
 * Export copy for a trim. The plan is measured, not guessed: it shows the real keyframe start,
 * container, whether sound is copied and an estimated size. No success is reported until the
 * exporter has re-opened and validated the published copy.
 */
@Composable
internal fun VideoExportSheet(
    visible: Boolean,
    info: VideoSourceInfo,
    plan: VideoTrimPlan?,
    planLoading: Boolean,
    planError: String?,
    state: () -> VideoExportUi,
    onRequestPlan: () -> Unit,
    onExport: () -> Unit,
    onCancelExport: () -> Unit,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(visible) { if (visible) onRequestPlan() }
    LumaBottomSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title = "Export trimmed copy",
    ) {
        LumaText(
            "Makes a new video other apps can play. Your original and its file are unchanged.",
            color = LumaTheme.colors.contentSecondary,
        )
        Spacer(Modifier.height(12.dp))
        when {
            planLoading ->
                Row(Modifier.fillMaxWidth().padding(vertical = 20.dp)) {
                    LumaProgressRing(progress = null, size = 22.dp, strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    LumaText(
                        "Checking the clip's keyframes…",
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.contentSecondary,
                    )
                }
            plan == null -> {
                LumaText(
                    planError ?: "The clip couldn't be checked.",
                    color = LumaTheme.colors.error,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                LumaButton(
                    "Try again",
                    onClick = onRequestPlan,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            else -> {
                val p = plan!!
                LumaListRow(
                    title = "Keeps ${VideoTimelineMath.precise(p.durationMs)}",
                    supporting =
                        "${VideoTimelineMath.precise(p.actualStartMs)}–" +
                            "${VideoTimelineMath.precise(p.endMs)} · " +
                            p.container.name.uppercase(),
                    leading = { LumaIcon(VideoGlyphs.Trim, null) },
                )
                LumaListRow(
                    title = "Sound",
                    supporting =
                        when {
                            !p.hasAudio -> "This clip has no audio track"
                            p.audioIncluded -> "The original sound is copied"
                            else -> "The copy has no sound"
                        },
                    leading = {
                        LumaIcon(
                            if (p.audioIncluded) VideoGlyphs.Sound else VideoGlyphs.Muted,
                            null,
                        )
                    },
                )
                LumaListRow(
                    title = "Saved to ${VideoExportMath.relativePath(info.relativePath).trimEnd('/')}",
                    supporting =
                        p.estimatedBytes?.let { "About ${formatBytes(it)}" }
                            ?: "Next to the original when that folder allows it",
                    leading = { LumaIcon(LumaIcons.Folder, null) },
                )
                if (p.keyframeShiftMs >= 50L) {
                    LumaListRow(
                        title = "Starts at the nearest keyframe",
                        supporting =
                            "The copy begins ${VideoTimelineMath.precise(p.keyframeShiftMs)} " +
                                "earlier so it plays without re-encoding.",
                        leading = { LumaIcon(LumaIcons.Info, null) },
                    )
                }
                LumaText(
                    "No re-encode: the picture and sound are copied exactly. The cut snaps to " +
                        "the nearest keyframe.",
                    style = LumaTheme.typography.caption,
                    color = LumaTheme.colors.contentSecondary,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Spacer(Modifier.height(16.dp))
                val exportState = state()
                when (exportState) {
                    is VideoExportUi.Running -> {
                        LumaText(
                            "${exportState.stage}…",
                            style = LumaTheme.typography.body,
                            color = LumaTheme.colors.contentSecondary,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        LumaLinearProgress(
                            progress = { exportState.fraction },
                            contentDescription =
                                "Exporting, ${(exportState.fraction * 100).roundToInt()} percent",
                        )
                        Spacer(Modifier.height(12.dp))
                        Row {
                            LumaButton(
                                "Cancel",
                                onClick = onCancelExport,
                                style = LumaButtonStyle.Secondary,
                            )
                            Spacer(Modifier.width(12.dp))
                            LumaButton(
                                "Exporting",
                                onClick = {},
                                loading = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    is VideoExportUi.Failed -> {
                        LumaText(
                            exportState.reason,
                            color = LumaTheme.colors.error,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        LumaButton(
                            "Try again",
                            onClick = onExport,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    is VideoExportUi.Done -> {
                        LumaText(
                            "Saved · ${exportState.displayName}",
                            style = LumaTheme.typography.body,
                            color = LumaTheme.colors.success,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        LumaButton("Close", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
                    }
                    VideoExportUi.Idle ->
                        LumaButton(
                            "Export copy",
                            onClick = onExport,
                            leadingIcon = LumaIcons.Download,
                            modifier = Modifier.fillMaxWidth(),
                        )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

internal fun formatBytes(bytes: Long): String {
    val kb = bytes / 1_024.0
    return when {
        kb < 1_024 -> "${kb.roundToInt().coerceAtLeast(1)} KB"
        kb < 1_024 * 1_024 -> "${(kb / 1_024).roundToInt()} MB"
        else -> "${(kb / 1_024 / 1_024 * 10).roundToInt() / 10.0} GB"
    }
}
