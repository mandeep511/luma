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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaProgressRing
import app.luma.designsystem.component.LumaSwitchRow
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.video.VideoEditSession
import app.luma.feature.editor.video.VideoMomentResult
import app.luma.feature.editor.video.VideoSourceInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate

/** Precise range controls; playback stays on the canvas, next to the result. */
@Composable
internal fun VideoControls(
    session: VideoEditSession,
    loopSelection: Boolean,
    onLoopChange: (Boolean) -> Unit,
    onRequestIn: () -> Unit,
    onRequestOut: () -> Unit,
    suggestion: VideoMomentResult?,
    suggestionLoading: Boolean,
    onRequestSuggestion: () -> Unit,
    onUseSuggestion: (Long, Long) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (LocalDensity.current.fontScale >= 1.4f) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TrimPoint("Start", { session.edit.startMs }, onRequestIn, Modifier.fillMaxWidth())
                TrimPoint("End", { session.edit.endMs }, onRequestOut, Modifier.fillMaxWidth())
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TrimPoint("Start", { session.edit.startMs }, onRequestIn, Modifier.weight(1f))
                TrimPoint("End", { session.edit.endMs }, onRequestOut, Modifier.weight(1f))
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (suggestion == null && !suggestionLoading) {
                LumaButton(
                    "Find moment",
                    onClick = onRequestSuggestion,
                    leadingIcon = VideoGlyphs.Motion,
                    style = LumaButtonStyle.Text,
                    size = LumaButtonSize.Compact,
                    modifier = Modifier.weight(3f, fill = false),
                )
            }
            Spacer(Modifier.weight(1f))
            if (!session.history.present.isFullClip) {
                LumaIconButton(
                    icon = LumaIcons.Reset,
                    contentDescription = "Reset trim",
                    onClick = session::resetTrim,
                )
            }
            LumaIconButton(
                icon = VideoGlyphs.Loop,
                contentDescription =
                    if (loopSelection) "Stop looping selection" else "Loop selection",
                onClick = { onLoopChange(!loopSelection) },
                tint = if (loopSelection) LumaTheme.colors.accent else LumaTheme.colors.content,
            )
        }
        val committed = session.history.present
        val treatment = committed.treatment
        val required = committed.outputTreatment.needsProcessing
        if (!committed.isFullClip)
            LumaSwitchRow(
                title = "Precise cut",
                checked = treatment.precise || required,
                enabled = !required,
                onCheckedChange = { session.setTreatment(treatment.copy(precise = it)) },
                supporting =
                    when {
                        required -> "Your edits already require rendering."
                        treatment.precise -> "Cut at the selection. Saving takes longer."
                        else -> "Fast copy may start at an earlier keyframe."
                    },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        if (suggestionLoading || suggestion != null) {
            VideoSuggestionRow(suggestion, suggestionLoading, onRequestSuggestion, onUseSuggestion)
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun TrimPoint(
    label: String,
    readValue: () -> Long,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Never read the live range during composition; that would recompose the row per drag frame.
    val shown by
        produceState(initialValue = 0L) {
            snapshotFlow { readValue() }
                .conflate()
                .collect {
                    value = it
                    delay(250)
                }
        }
    LumaButton(
        onClick = onClick,
        modifier = modifier,
        style = LumaButtonStyle.Secondary,
        size = LumaButtonSize.Compact,
    ) {
        // One line reads faster than a label stacked over a number, and keeps this a chip rather
        // than a second form under the strip.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LumaText(label, style = LumaTheme.typography.caption)
            // Tenths are enough to read a cut; the dialog behind this chip carries milliseconds.
            LumaText(VideoTimelineMath.precise(shown), style = LumaTheme.typography.bodyNumeric)
        }
    }
}

/** Sound is its own small tool: one decision, stated in terms of what the copy keeps. */
@Composable
internal fun VideoSoundPanel(info: VideoSourceInfo, session: VideoEditSession) {
    val hasClipAudio =
        info.hasAudio || session.history.present.treatment.reel.clips.any { it.hasAudio }
    val treatment = session.history.present.treatment
    val muted by remember(session) { derivedStateOf { session.edit.muted } }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        LumaSwitchRow(
            title = "Mute sound",
            checked = muted,
            enabled = hasClipAudio,
            supporting =
                when {
                    !hasClipAudio -> "This clip has no audio track"
                    muted ->
                        if (treatment.reel.music == null) "The copy has no sound" else "Music only"
                    treatment.level != 100 -> "Original sound at ${treatment.level}%"
                    else -> "The copy keeps the original sound"
                },
            icon = if (muted) VideoGlyphs.Muted else VideoGlyphs.Sound,
            onCheckedChange = session::setMuted,
        )
        if (hasClipAudio && !muted) VideoLevelPanel(session)
        LumaText(
            if (hasClipAudio) "Your original keeps its sound." else "There is no audio to keep.",
            style = LumaTheme.typography.caption,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

/**
 * Orientation is a container hint, not a pixel operation: the exported copy keeps the source
 * resolution and quality, and players that honour the hint (including this one) show it upright.
 * That is how phone cameras store rotation in the first place. The source clip is never changed.
 */
@Composable
internal fun VideoOrientPanel(info: VideoSourceInfo, session: VideoEditSession) {
    val rotation by remember(session) { derivedStateOf { session.edit.rotationDelta } }
    val width = VideoPreviewMath.displayWidth(info.widthPx, info.heightPx, rotation)
    val height = VideoPreviewMath.displayHeight(info.widthPx, info.heightPx, rotation)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        LumaText(
            "Rotation · ${orientationLabel(rotation)}",
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.padding(top = 4.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LumaButton(
                "Rotate left",
                onClick = { session.rotateBy(-90) },
                modifier = Modifier.weight(1f),
                style = LumaButtonStyle.Secondary,
            )
            LumaButton(
                "Rotate right",
                onClick = { session.rotateBy(90) },
                modifier = Modifier.weight(1f),
                style = LumaButtonStyle.Secondary,
            )
        }
        if (rotation != 0) {
            LumaButton(
                "Reset orientation",
                onClick = { session.rotateBy(-rotation) },
                style = LumaButtonStyle.Text,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        LumaText(
            if (session.history.present.outputTreatment.requiresRender)
                "The copy will be rendered with your edits."
            else "Saved size: $width × $height. Original quality is preserved.",
            style = LumaTheme.typography.caption,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

private fun orientationLabel(degrees: Int): String =
    when (((degrees % 360) + 360) % 360) {
        0 -> "Upright"
        90 -> "90° clockwise"
        180 -> "Upside down"
        270 -> "90° anticlockwise"
        else -> "$degrees°"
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
                leading = { LumaProgressRing(progress = null, size = 22.dp, strokeWidth = 2.dp) },
            )
        suggestion is VideoMomentResult.Found ->
            LumaListRow(
                title = "Suggested moment",
                supporting =
                    "${VideoTimelineMath.precise(suggestion.suggestion.startMs)}–" +
                        "${VideoTimelineMath.precise(suggestion.suggestion.endMs)} · " +
                        "${suggestion.suggestion.sampledFrames} frames",
                leading = { LumaIconWell(VideoGlyphs.Motion, size = 32.dp) },
                trailing = {
                    LumaButton(
                        "Use",
                        onClick = {
                            onUse(suggestion.suggestion.startMs, suggestion.suggestion.endMs)
                        },
                        style = LumaButtonStyle.Text,
                        size = LumaButtonSize.Compact,
                    )
                },
                onClick = { onUse(suggestion.suggestion.startMs, suggestion.suggestion.endMs) },
            )
        suggestion is VideoMomentResult.None ->
            LumaListRow(
                title = "No clear moment",
                supporting = "No sustained motion to suggest",
                leading = { LumaIconWell(VideoGlyphs.Motion, size = 32.dp) },
            )
        suggestion is VideoMomentResult.Failed ->
            LumaListRow(
                title = "Couldn't read the frames",
                supporting = suggestion.reason,
                leading = { LumaIconWell(LumaIcons.Alert, size = 32.dp, tint = colors.error) },
                trailing = {
                    LumaButton(
                        "Try again",
                        onClick = onRequest,
                        style = LumaButtonStyle.Text,
                        size = LumaButtonSize.Compact,
                    )
                },
            )
        else -> Unit
    }
}
