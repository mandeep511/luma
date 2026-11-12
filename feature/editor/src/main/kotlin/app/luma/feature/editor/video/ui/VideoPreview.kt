package app.luma.feature.editor.video.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaIconButtonStyle
import app.luma.designsystem.component.LumaProgressRing
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.video.VideoEditSession
import app.luma.feature.editor.video.VideoSourceInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * The preview surface. The player is bound once; trim edits only move the range, so a handle drag
 * never restarts the decoder. The moving playhead is read in draw by the timeline and sampled at
 * 4 Hz for the elapsed text.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun VideoPreview(
    info: VideoSourceInfo,
    session: VideoEditSession,
    player: VideoPlayerController,
    poster: ImageBitmap?,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(player, info.id) {
        val initial = session.edit
        player.bind(info, initial.muted, initial.startMs, initial.endMs)
        snapshotFlow { session.edit }.collect { e ->
            player.setRange(e.startMs, e.endMs)
            player.isMuted = e.muted
        }
    }
    LaunchedEffect(player, player.isPlaying) {
        if (!player.isPlaying) return@LaunchedEffect
        while (isActive) {
            withFrameNanos { player.updatePosition() }
        }
    }
    val colors = LumaTheme.colors
    Box(
        modifier
            .fillMaxSize()
            .background(colors.surfacePlaceholder)
            .semantics { contentDescription = "Video preview" },
        contentAlignment = Alignment.Center,
    ) {
        val surface = player.surfacePlayer
        if (surface != null && !player.hasError) {
            PlayerSurface(
                player = surface,
                modifier = Modifier.fillMaxSize(),
                surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
            )
        }
        if (poster != null && !player.hasFirstFrame && !player.hasError) {
            Image(
                bitmap = poster,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                filterQuality = FilterQuality.Low,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (player.hasError) {
            LumaText(
                "Preview unavailable. The trim and export still work from the measured frames.",
                style = LumaTheme.typography.body,
                color = colors.contentSecondary,
                modifier = Modifier.padding(24.dp),
            )
        }
        if (player.isBuffering && !player.hasError) {
            LumaProgressRing(progress = null, size = 28.dp, strokeWidth = 2.dp)
        }
        if (!player.isPlaying && !player.hasError) {
            LumaIconButton(
                icon = LumaIcons.Play,
                contentDescription = "Play selection",
                onClick = player::play,
                style = LumaIconButtonStyle.OnMedia,
                visualSize = 64.dp,
                iconSize = 30.dp,
                modifier = Modifier.align(Alignment.Center),
            )
        } else if (player.isPlaying) {
            LumaIconButton(
                icon = LumaIcons.Pause,
                contentDescription = "Pause",
                onClick = player::pause,
                style = LumaIconButtonStyle.OnMedia,
                visualSize = 56.dp,
                iconSize = 24.dp,
                modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
            )
        }
        VideoTimeReadout(
            player = player,
            durationMs = info.durationMs,
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
        )
    }
}

/** Isolated 4 Hz elapsed-time readout so playback never recomposes the preview surface. */
@Composable
private fun VideoTimeReadout(
    player: VideoPlayerController,
    durationMs: Long,
    modifier: Modifier = Modifier,
) {
    var shownPosition by remember(player) { mutableLongStateOf(player.positionMs) }
    LaunchedEffect(player) {
        while (isActive) {
            shownPosition = player.positionMs
            delay(250)
        }
    }
    Row(
        modifier
            .background(LumaTheme.colors.mediaBadgeScrim, LumaTheme.shapes.pill)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        LumaText(
            VideoTimelineMath.clock(shownPosition),
            style = LumaTheme.typography.bodyNumeric,
            color = LumaTheme.colors.onMedia,
        )
        LumaText(
            "/",
            style = LumaTheme.typography.bodyNumeric,
            color = LumaTheme.colors.onMedia,
        )
        LumaText(
            VideoTimelineMath.clock(durationMs),
            style = LumaTheme.typography.bodyNumeric,
            color = LumaTheme.colors.onMedia,
        )
    }
}
