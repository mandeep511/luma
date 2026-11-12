package app.luma.feature.editor.video.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaProgressRing
import app.luma.designsystem.component.LumaSwitchRow
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.video.VideoEdit
import app.luma.feature.editor.video.VideoEditSession
import app.luma.feature.editor.video.VideoMomentResult
import app.luma.feature.editor.video.VideoSourceInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate

/** Trim controls below the rail. Reads live values in small leaf producers, never in the parent. */
@Composable
internal fun VideoControls(
    info: VideoSourceInfo,
    session: VideoEditSession,
    loopSelection: Boolean,
    onLoopChange: (Boolean) -> Unit,
    onPlaySelection: () -> Unit,
    onRequestIn: () -> Unit,
    onRequestOut: () -> Unit,
    suggestion: VideoMomentResult?,
    suggestionLoading: Boolean,
    onRequestSuggestion: () -> Unit,
    onUseSuggestion: (Long, Long) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VideoHistoryRow(session, loopSelection, onLoopChange)
        VideoSummary(session)
        LumaButton(
            "Play selection",
            onClick = onPlaySelection,
            leadingIcon = LumaIcons.Play,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        TrimRow(
            label = "In point",
            supporting = "The copy starts here",
            readValue = { session.edit.startMs },
            onClick = onRequestIn,
        )
        TrimRow(
            label = "Out point",
            supporting = "The copy stops here",
            readValue = { session.edit.endMs },
            onClick = onRequestOut,
        )
        val muted by remember(session) { derivedStateOf { session.edit.muted } }
        LumaSwitchRow(
            title = "Mute sound",
            checked = muted,
            enabled = info.hasAudio,
            supporting =
                when {
                    !info.hasAudio -> "This clip has no audio track"
                    muted -> "The copy has no sound"
                    else -> "The copy keeps the original sound"
                },
            icon = if (muted) VideoGlyphs.Muted else VideoGlyphs.Sound,
            onCheckedChange = session::setMuted,
        )
        VideoSuggestionRow(
            suggestion = suggestion,
            loading = suggestionLoading,
            onRequest = onRequestSuggestion,
            onUse = onUseSuggestion,
        )
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun VideoHistoryRow(
    session: VideoEditSession,
    loopSelection: Boolean,
    onLoopChange: (Boolean) -> Unit,
) {
    val canUndo = session.canUndo
    val canRedo = session.canRedo
    val hasChanges by remember(session) { derivedStateOf { session.edit.isEdited } }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        LumaIconButton(LumaIcons.Undo, "Undo trim", onClick = session::undo, enabled = canUndo)
        LumaIconButton(LumaIcons.Redo, "Redo trim", onClick = session::redo, enabled = canRedo)
        LumaButton(
            "Reset",
            onClick = session::reset,
            style = LumaButtonStyle.Text,
            enabled = hasChanges,
        )
        Spacer(Modifier.weight(1f))
        LumaIconButton(
            icon = VideoGlyphs.Loop,
            contentDescription = if (loopSelection) "Stop looping the selection" else "Loop the selection",
            onClick = { onLoopChange(!loopSelection) },
            tint = if (loopSelection) LumaTheme.colors.accent else LumaTheme.colors.content,
        )
    }
}

@Composable
private fun VideoSummary(session: VideoEditSession) {
    val summary by
        produceState(initialValue = "", session) {
            snapshotFlow { session.edit }.conflate().collect {
                value = summaryOf(it)
                delay(120)
            }
        }
    LumaText(
        summary,
        style = LumaTheme.typography.bodyNumeric,
        color = LumaTheme.colors.contentSecondary,
        maxLines = 1,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    )
}

private fun summaryOf(e: VideoEdit): String {
    val range =
        if (e.isFullClip) "Full clip · ${VideoTimelineMath.clock(e.durationMs)}"
        else
            "Keeps ${VideoTimelineMath.precise(e.selectionMs)} · " +
                "${VideoTimelineMath.precise(e.startMs)}–${VideoTimelineMath.precise(e.endMs)}"
    return if (e.muted) "$range · Sound removed" else "$range · Original sound"
}

@Composable
private fun TrimRow(
    label: String,
    supporting: String,
    readValue: () -> Long,
    onClick: () -> Unit,
) {
    val shown by
        produceState(initialValue = 0L) {
            snapshotFlow { readValue() }.conflate().collect {
                value = it
                delay(120)
            }
        }
    LumaListRow(
        title = label,
        supporting = supporting,
        leading = { LumaIcon(VideoGlyphs.Trim, contentDescription = null) },
        trailing = {
            LumaText(
                VideoTimelineMath.precise(shown),
                style = LumaTheme.typography.titleNumeric,
                color = LumaTheme.colors.content,
            )
        },
        onClick = onClick,
    )
}

@Composable
private fun VideoSuggestionRow(
    suggestion: VideoMomentResult?,
    loading: Boolean,
    onRequest: () -> Unit,
    onUse: (Long, Long) -> Unit,
) {
    val colors = LumaTheme.colors
    when {
        loading ->
            LumaListRow(
                title = "Looking for a moment",
                supporting = "Sampling this clip's own frames on the phone",
                leading = { LumaProgressRing(progress = null, size = 24.dp, strokeWidth = 2.dp) },
            )
        suggestion is VideoMomentResult.Found ->
            LumaListRow(
                title = "Suggested moment",
                supporting =
                    "${VideoTimelineMath.precise(suggestion.suggestion.startMs)}–" +
                        "${VideoTimelineMath.precise(suggestion.suggestion.endMs)} · " +
                        "measured from ${suggestion.suggestion.sampledFrames} frames",
                leading = { LumaIconWell(VideoGlyphs.Motion, size = 40.dp) },
                trailing = {
                    LumaButton(
                        "Use",
                        onClick = {
                            onUse(suggestion.suggestion.startMs, suggestion.suggestion.endMs)
                        },
                        style = LumaButtonStyle.Text,
                    )
                },
                onClick = { onUse(suggestion.suggestion.startMs, suggestion.suggestion.endMs) },
            )
        suggestion is VideoMomentResult.None ->
            LumaListRow(
                title = "No clear moment",
                supporting = "The clip has no sustained change of motion to suggest.",
                leading = { LumaIconWell(VideoGlyphs.Motion, size = 40.dp) },
            )
        suggestion is VideoMomentResult.Failed ->
            LumaListRow(
                title = "Couldn't read the frames",
                supporting = suggestion.reason,
                leading = { LumaIconWell(LumaIcons.Alert, size = 40.dp, tint = colors.error) },
                trailing = {
                    LumaButton("Try again", onClick = onRequest, style = LumaButtonStyle.Text)
                },
            )
        else ->
            LumaListRow(
                title = "Suggest a moment",
                supporting = "Find the strongest movement using this clip's own frames",
                leading = { LumaIconWell(VideoGlyphs.Motion, size = 40.dp) },
                onClick = onRequest,
                showChevron = true,
            )
    }
}
