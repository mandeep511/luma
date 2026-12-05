package app.luma.feature.editor.video.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaIconButtonStyle
import app.luma.designsystem.component.LumaProgressRing
import app.luma.designsystem.foundation.LumaIcon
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
    val rotation by remember(session) { derivedStateOf { session.edit.rotationDelta } }
    val muted by remember(session) { derivedStateOf { session.edit.muted } }
    Box(
        modifier
            .fillMaxSize()
            .background(colors.mediaStage)
            .semantics { contentDescription = "Video preview" },
        contentAlignment = Alignment.Center,
    ) {
        // The media rect: the largest centred box with the clip's aspect. Everything visual lives
        // inside it, so the matte belongs to the editor's canvas rather than to a grey slab.
        Box(
            Modifier.fillMaxSize()
                .mediaFit(
                    VideoPreviewMath.displayWidth(info.widthPx, info.heightPx, rotation),
                    VideoPreviewMath.displayHeight(info.widthPx, info.heightPx, rotation),
                )
                .background(colors.mediaStage)
                // Video is a thing you tap. The transport controls stay visible, but the picture
                // itself is a play/pause target, matching every video player people already know.
                .semantics {
                    contentDescription = "Video preview"
                    onClick(label = if (player.isPlaying) "Pause" else "Play") {
                        player.togglePlayPause()
                        true
                    }
                }
                .pointerInput(info.id) {
                    detectTapGestures { player.togglePlayPause() }
                }
        ) {
            // The rotating content sits alone in its own clipped box; the play/pause, time and
            // error
            // overlays stay upright outside it.
            Box(Modifier.fillMaxSize().clipToBounds()) {
                Box(Modifier.fillMaxSize().mediaRotation(rotation)) {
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
                }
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
            // Mute is one tap on the picture, the same place Google Photos' video toolbar puts
            // it. The silent state says the word; the unmuted state is one quiet glyph.
            if (info.hasAudio) {
                if (muted) {
                    Row(
                        Modifier.align(Alignment.TopStart)
                            .padding(12.dp)
                            .background(colors.mediaBadgeScrim, LumaTheme.shapes.pill)
                            .clickable(role = Role.Button) { session.setMuted(false) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LumaIcon(VideoGlyphs.Muted, null, tint = colors.onMedia, size = 15.dp)
                        Spacer(Modifier.width(4.dp))
                        LumaText(
                            "Muted",
                            style = LumaTheme.typography.caption,
                            color = colors.onMedia,
                        )
                    }
                } else {
                    LumaIconButton(
                        icon = VideoGlyphs.Sound,
                        contentDescription = "Mute",
                        onClick = { session.setMuted(true) },
                        style = LumaIconButtonStyle.OnMedia,
                        visualSize = 40.dp,
                        iconSize = 18.dp,
                        modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                    )
                }
            }
            // The time lives on the picture, as in Google Photos' video editor; the strip below
            // stays a pure trim instrument and only states what the copy keeps.
            VideoStageTime(
                player = player,
                durationMs = info.durationMs,
                modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
            )
        }
        if (player.hasError) {
            LumaText(
                "Preview unavailable. The trim and export still work from the measured frames.",
                style = LumaTheme.typography.body,
                color = colors.onMedia,
                modifier = Modifier.padding(24.dp),
            )
        }
    }
}

/**
 * Playhead over clip duration, on the picture. The text samples at 4 Hz and the initial value does
 * not read the player, so playback never recomposes the surface. This is the only owner of the
 * playhead/duration pair in the editor.
 */
@Composable
private fun VideoStageTime(
    player: VideoPlayerController,
    durationMs: Long,
    modifier: Modifier = Modifier,
) {
    val shown by
        produceState(initialValue = 0L) {
            while (true) {
                value = player.positionMs
                delay(250)
            }
        }
    Row(
        modifier
            .background(LumaTheme.colors.mediaBadgeScrim, LumaTheme.shapes.pill)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaText(
            VideoTimelineMath.precise(shown),
            style = LumaTheme.typography.bodyNumeric,
            color = LumaTheme.colors.onMedia,
            maxLines = 1,
        )
        LumaText(
            " / ",
            style = LumaTheme.typography.bodyNumeric,
            color = LumaTheme.colors.onMedia,
            maxLines = 1,
        )
        LumaText(
            VideoTimelineMath.clock(durationMs),
            style = LumaTheme.typography.bodyNumeric,
            color = LumaTheme.colors.onMedia,
            maxLines = 1,
        )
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

/**
 * Rotates the media content inside the already-rotated display rect. A quarter turn measures the
 * content in the *source* aspect (swapped constraints) and rotates it about its centre; the parent
 * clips, so the rotated box lands exactly inside the portrait/landscape rect. Only the picture
 * rotates — the transport controls stay upright outside this modifier.
 */
private fun Modifier.mediaRotation(degrees: Int): Modifier {
    val normalized = ((degrees % 360) + 360) % 360
    return when (normalized) {
        0 -> this
        180 -> this.graphicsLayer { rotationZ = 180f }
        90,
        270 ->
            this.then(
                    Modifier.layout { measurable, constraints ->
                        val w = constraints.maxHeight
                        val h = constraints.maxWidth
                        val placeable = measurable.measure(Constraints.fixed(w, h))
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            placeable.place(
                                (constraints.maxWidth - w) / 2,
                                (constraints.maxHeight - h) / 2,
                            )
                        }
                    }
                )
                .graphicsLayer { rotationZ = normalized.toFloat() }
        else -> this
    }
}
