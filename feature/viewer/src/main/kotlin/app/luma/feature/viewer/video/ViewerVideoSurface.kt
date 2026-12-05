package app.luma.feature.viewer.video

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import app.luma.core.model.MediaItem
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.R
import app.luma.feature.viewer.image.ViewerImageLoader
import kotlin.math.roundToInt

/**
 * One video page. The caller sizes it to the clip's fit rect and applies the dismiss transforms
 * with `graphicsLayer`; this fills its bounds.
 *
 * - Every page draws its poster (cached grid thumbnail at once, then a screen-size preview), in the
 *   draw phase: a decode arriving invalidates draw only, never composition.
 * - Only the [active] page binds [player] and owns the video surface. Neighbours inside the pager's
 *   bounded window are poster plus a play badge, so there is one decoder however fast you swipe.
 * - The poster stays over the surface until the first frame renders, then fades out over the moving
 *   clip (180 ms). The clip's first frame rarely matches the thumbnail's exposure or crop exactly;
 *   the fade turns that difference into a develop instead of a one-frame cut. The poster is drawn
 *   throughout, so the canvas never shows.
 */
@Composable
fun ViewerVideoSurface(
    item: MediaItem,
    player: ViewerPlaybackState,
    loader: ViewerImageLoader,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val poster = rememberPoster(item, loader)
    val motion = LumaTheme.motion
    // Autoplay on the active, settled page, except under reduced motion (motion.md section 6):
    // then the clip waits for an explicit Play.
    val autoplay = !motion.reduced
    if (active) {
        DisposableEffect(player, item.id, item.revision) {
            player.bind(item, autoplay)
            onDispose { player.unbind(item) }
        }
    }
    val firstFrame = active && player.firstFrameItemId == item.id
    val posterAlpha = remember(item.id) { Animatable(1f) }
    LaunchedEffect(firstFrame) {
        if (firstFrame) {
            posterAlpha.animateTo(
                0f,
                tween(
                    durationMillis =
                        if (motion.reduced) LumaDurations.FADE_REDUCED
                        else LumaDurations.CROSSFADE,
                    easing = LumaEasing.Standard,
                ),
            )
        } else {
            posterAlpha.snapTo(1f)
        }
    }
    val placeholder = LumaTheme.colors.surfacePlaceholder
    Box(modifier) {
        if (active) ActiveSurface(item, player)
        Spacer(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = posterAlpha.value }
                .drawBehind {
                    // State reads here invalidate draw only (poster arrival, fade progress). At zero
                    // the video owns the frame; drawing the poster would only cost an opaque copy.
                    if (posterAlpha.value <= 0.001f) return@drawBehind
                    val image = poster.value
                    if (image == null) drawRect(placeholder) else drawCropped(image)
                }
        )
        PlayBadge(item, player, active)
    }
}

/**
 * The video surface for the bound page. TextureView, not SurfaceView: a SurfaceView composites in
 * its own window layer, so the caller's `graphicsLayer` scale and alpha (drag-to-dismiss, the
 * shared-element return) would not apply to the video and it would sit unscaled behind a shrinking
 * frame. TextureView draws in the view hierarchy and follows every transform; the cost (one extra
 * GPU copy per frame) is fine for a single visible clip.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun ActiveSurface(item: MediaItem, player: ViewerPlaybackState) {
    val exo = (player as? ViewerPlayer)?.surfacePlayer ?: return
    if (player.boundItemId != item.id) return
    PlayerSurface(
        player = exo,
        modifier = Modifier.fillMaxSize(),
        surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
    )
}

/** Centered play glyph: decorative on neighbours, a Play button on the paused active page. */
@Composable
private fun BoxScope.PlayBadge(item: MediaItem, player: ViewerPlaybackState, active: Boolean) {
    val bound = active && player.boundItemId == item.id
    if (bound && player.isPlaying) return
    val colors = LumaTheme.colors
    val label = stringResource(R.string.viewer_video_play_badge)
    val interaction =
        if (bound) {
            Modifier.lumaClickable(shape = LumaTheme.shapes.circle, onClickLabel = label) {
                player.play()
            }
        } else {
            Modifier.semantics { contentDescription = label }
        }
    Box(
        Modifier.align(Alignment.Center)
            .size(BADGE_SIZE)
            .background(colors.mediaBadgeScrim, LumaTheme.shapes.circle)
            .then(interaction),
        contentAlignment = Alignment.Center,
    ) {
        // The triangle's visual centre sits left of its box; nudge it so it looks centred.
        LumaIcon(
            imageVector = LumaIcons.Play,
            contentDescription = null,
            tint = colors.onMedia,
            size = 30.dp,
            modifier = Modifier.offset(x = 1.dp),
        )
    }
}

private val BADGE_SIZE = 60.dp

/** Poster pixels as state that only the draw lambda reads. */
@Composable
private fun rememberPoster(item: MediaItem, loader: ViewerImageLoader): MutableState<ImageBitmap?> {
    val state =
        remember(item.id, item.revision, loader) {
            // Memory-cache peek only, never blocks.
            mutableStateOf(loader.peekThumbnail(item)?.asImageBitmap())
        }
    val window = LocalWindowInfo.current.containerSize
    val maxSide = maxOf(window.width, window.height).takeIf { it > 0 } ?: FALLBACK_POSTER_SIDE
    LaunchedEffect(state, maxSide) {
        // Decodes off the main thread inside the loader.
        loader.preview(item, maxSide)?.let { state.value = it.asImageBitmap() }
    }
    return state
}

private const val FALLBACK_POSTER_SIDE = 2048

/** Centre-crops [image] to the bounds (the square grid thumbnail into a 16:9 rect, say). */
private fun DrawScope.drawCropped(image: ImageBitmap) {
    val dstW = size.width
    val dstH = size.height
    if (dstW <= 0f || dstH <= 0f) return
    val srcW = image.width
    val srcH = image.height
    val scale = maxOf(dstW / srcW, dstH / srcH)
    val cropW = (dstW / scale).roundToInt().coerceIn(1, srcW)
    val cropH = (dstH / scale).roundToInt().coerceIn(1, srcH)
    drawImage(
        image = image,
        srcOffset = IntOffset((srcW - cropW) / 2, (srcH - cropH) / 2),
        srcSize = IntSize(cropW, cropH),
        dstOffset = IntOffset.Zero,
        dstSize = IntSize(dstW.roundToInt(), dstH.roundToInt()),
        filterQuality = FilterQuality.Low,
    )
}
