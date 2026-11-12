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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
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
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * The preview stage. The player is bound once; trim edits only move the range, so a handle drag
 * never restarts the decoder. The moving playhead is read in draw by the timeline and sampled at 4
 * Hz for the elapsed text.
 *
 * The stage is whatever space the layout gives it; the clip is letterboxed inside it at its own
 * aspect ratio ([VideoPreviewMath]) instead of being stretched to fill it. The poster uses the same
 * rect, so the hand-off from poster to first frame has nothing to jump between.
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
        snapshotFlow { session.edit }
            .collect { e ->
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
        modifier.fillMaxSize().semantics { contentDescription = "Video preview" },
        contentAlignment = Alignment.Center,
    ) {
        // The media rect: the largest centred box with the clip's aspect. Everything visual lives
        // inside it, so the matte belongs to the editor's canvas rather than to a grey slab.
        Box(
            Modifier.fillMaxSize()
                .mediaFit(info.widthPx, info.heightPx)
                .background(colors.surfacePlaceholder)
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
            if (player.isBuffering && !player.hasError) {
                LumaProgressRing(
                    progress = null,
                    size = 28.dp,
                    strokeWidth = 2.dp,
                    modifier = Modifier.align(Alignment.Center),
                )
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
        if (player.hasError) {
            LumaText(
                "Preview unavailable. The trim and export still work from the measured frames.",
                style = LumaTheme.typography.body,
                color = colors.contentSecondary,
                modifier = Modifier.padding(24.dp),
            )
        }
    }
}

/**
 * Sizes the media box to the clip's aspect inside the available space and centres it. One measure
 * per layout; nothing here runs per frame.
 */
private fun Modifier.mediaFit(widthPx: Int, heightPx: Int): Modifier =
    layout { measurable, constraints ->
        val rect =
            VideoPreviewMath.fitRect(
                constraints.maxWidth.toFloat(),
                constraints.maxHeight.toFloat(),
                widthPx,
                heightPx,
            )
        val w = rect.width.roundToInt().coerceAtLeast(1)
        val h = rect.height.roundToInt().coerceAtLeast(1)
        val placeable = measurable.measure(Constraints.fixed(w, h))
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.place(rect.left.roundToInt(), rect.top.roundToInt())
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
