package app.luma.feature.editor.video.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import app.luma.designsystem.component.LumaSavedActions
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

/** The measured output, its save state and its receipt share one surface. */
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
    onViewCopy: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // Re-ask whenever the plan was invalidated by a committed edit, not only on first open. A
    // sheet that keeps showing a stale copy size after the trim moved is a quiet lie.
    LaunchedEffect(visible, plan, planLoading, planError) {
        if (!visible) return@LaunchedEffect
        val s = state()
        if (s is VideoExportUi.Done || s is VideoExportUi.Running) return@LaunchedEffect
        if (plan == null && !planLoading && planError == null) onRequestPlan()
    }
    val exportState = state()
    LumaBottomSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        title = if (exportState is VideoExportUi.Done) "Video saved" else "Save a copy",
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            when {
                exportState is VideoExportUi.Done -> {
                    LumaText(exportState.displayName, style = LumaTheme.typography.body)
                    LumaText(
                        "Your original is unchanged.",
                        color = LumaTheme.colors.contentSecondary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Spacer(Modifier.height(20.dp))
                    if (exportState.uri.isNotEmpty()) {
                        LumaSavedActions(android.net.Uri.parse(exportState.uri), "video/mp4", "View copy") {
                            onViewCopy(exportState.uri)
                        }
                    }
                    LumaButton(
                        "Keep editing",
                        onClick = onDismiss,
                        style = LumaButtonStyle.Text,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                exportState is VideoExportUi.Running -> {
                    LumaText(exportState.stage, color = LumaTheme.colors.contentSecondary)
                    Spacer(Modifier.height(16.dp))
                    LumaLinearProgress(
                        progress = { exportState.fraction },
                        contentDescription =
                            "Saving, ${(exportState.fraction * 100).roundToInt()} percent",
                    )
                    Spacer(Modifier.height(8.dp))
                    LumaText(
                        "Keep Gallery open until the copy is saved.",
                        style = LumaTheme.typography.caption,
                        color = LumaTheme.colors.contentSecondary,
                    )
                    Spacer(Modifier.height(12.dp))
                    LumaButton(
                        "Cancel saving",
                        onClick = onCancelExport,
                        style = LumaButtonStyle.Secondary,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                planLoading -> {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        LumaProgressRing(progress = null, size = 22.dp, strokeWidth = 2.dp)
                        LumaText(
                            "Checking the selected clip…",
                            color = LumaTheme.colors.contentSecondary,
                        )
                    }
                }
                plan == null -> {
                    LumaText(
                        planError ?: "The clip couldn't be checked.",
                        color = LumaTheme.colors.error,
                    )
                    Spacer(Modifier.height(16.dp))
                    LumaButton("Try again", onClick = onRequestPlan, modifier = Modifier.fillMaxWidth())
                }
                else -> {
                    LumaText("Your original is unchanged.", color = LumaTheme.colors.contentSecondary)
                    Spacer(Modifier.height(8.dp))
                    LumaListRow(
                        title = "${VideoTimelineMath.precise(plan.durationMs)} video",
                        supporting =
                            "${plan.widthPx} × ${plan.heightPx} · " +
                                when {
                                    plan.treatment.reel.music != null -> "Music mix"
                                    plan.treatment.reel.active && plan.audioIncluded -> "Clip audio"
                                    !plan.hasAudio -> "No audio track"
                                    plan.audioIncluded && plan.treatment.level != 100 ->
                                        "Sound at ${plan.treatment.level}%"
                                    plan.audioIncluded ->
                                        if (plan.treatment.speed == 1f) "Original sound"
                                        else "Sound at ${plan.treatment.speed}×"
                                    else -> "Muted"
                                },
                        leading = { LumaIcon(VideoGlyphs.Trim, null) },
                    )
                    LumaListRow(
                        title = VideoExportMath.relativePath(info.relativePath).trimEnd('/'),
                        supporting =
                            if (plan.treatment.requiresRender) "MP4 · Re-encoded for your edits"
                            else
                                plan.estimatedBytes?.let {
                                    "About ${formatBytes(it)} · Original quality"
                                } ?: "Original quality",
                        leading = { LumaIcon(LumaIcons.Folder, null) },
                    )
                    if (plan.keyframeShiftMs >= 50L) {
                        LumaText(
                            "Starts ${VideoTimelineMath.precise(plan.keyframeShiftMs)} earlier to preserve original quality.",
                            style = LumaTheme.typography.caption,
                            color = LumaTheme.colors.contentSecondary,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                    // Google Photos warns before a video save when the destination volume is tight
                    // (photos_videoeditor_lowstoragedialog_impl_*). The estimate can be conservative,
                    // so the copy stays possible; the warning names both sides of the comparison.
                    val shortfall = plan.storageShortfallBytes
                    if (shortfall != null) {
                        LumaText(
                            "Only ${formatBytes(plan.availableBytes ?: 0L)} free here. " +
                                "This copy needs about ${formatBytes(plan.estimatedBytes ?: 0L)} — " +
                                "free up ${formatBytes(shortfall)} if the save fails.",
                            style = LumaTheme.typography.caption,
                            color = LumaTheme.colors.error,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                    if (exportState is VideoExportUi.Failed) {
                        LumaText(
                            exportState.reason,
                            color = LumaTheme.colors.error,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    LumaButton(
                        if (exportState is VideoExportUi.Failed) "Try saving again" else "Save copy",
                        onClick = onExport,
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
