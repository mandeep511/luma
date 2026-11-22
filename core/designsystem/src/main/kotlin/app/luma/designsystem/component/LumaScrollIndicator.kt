package app.luma.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * A quiet vertical position indicator: one 3dp pill, no track, no arrows, no touch target.
 *
 * The photos are the loudest element on screen, so this is chrome in the strict sense. It appears
 * only while a scroll or fling is moving, lingers [LumaDurations.SCROLLBAR_LINGER] after the motion
 * stops, then fades. Content that fits draws nothing. Reduced motion keeps the linger but shows and
 * hides instantly instead of fading.
 *
 * Drawn with [drawWithContent] on the scroller itself, so callers do not wrap a list in a Box and
 * the indicator can never interrupt a drag. Geometry is in a pure, allocation-free holder
 * ([LumaScrollIndicatorGeometry]) so the maths is unit-testable without Compose.
 *
 * The thumb uses the theme's content colour with a local one-hairline contact edge in the canvas
 * colour. On the app surface the edge is the ground itself and disappears; over a photo it is the
 * opposite polarity, so the pill reads on a bright sky and a night sky alike without a glow, a
 * full-width scrim or a second palette.
 */
@Composable
fun Modifier.lumaScrollIndicator(
    state: LazyListState,
    insetStart: Dp = ScrollIndicatorDefaults.Inset,
    insetEnd: Dp = ScrollIndicatorDefaults.Inset,
    edgeInset: Dp = ScrollIndicatorDefaults.EdgeInset,
    thumbWidth: Dp = ScrollIndicatorDefaults.ThumbWidth,
    minThumbLength: Dp = ScrollIndicatorDefaults.MinThumbLength,
): Modifier =
    lumaScrollIndicator(
        reader = remember(state) { LazyListMetricsReader(state) },
        insetStart = insetStart,
        insetEnd = insetEnd,
        edgeInset = edgeInset,
        thumbWidth = thumbWidth,
        minThumbLength = minThumbLength,
    )

/** [lumaScrollIndicator] for a lazy grid: All, Folders, Search, People, Wardrobe and pickers. */
@Composable
fun Modifier.lumaScrollIndicator(
    state: LazyGridState,
    insetStart: Dp = ScrollIndicatorDefaults.Inset,
    insetEnd: Dp = ScrollIndicatorDefaults.Inset,
    edgeInset: Dp = ScrollIndicatorDefaults.EdgeInset,
    thumbWidth: Dp = ScrollIndicatorDefaults.ThumbWidth,
    minThumbLength: Dp = ScrollIndicatorDefaults.MinThumbLength,
): Modifier =
    lumaScrollIndicator(
        reader = remember(state) { LazyGridMetricsReader(state) },
        insetStart = insetStart,
        insetEnd = insetEnd,
        edgeInset = edgeInset,
        thumbWidth = thumbWidth,
        minThumbLength = minThumbLength,
    )

/** [lumaScrollIndicator] for a plain [ScrollState] (`verticalScroll`, sheet bodies, documents). */
@Composable
fun Modifier.lumaScrollIndicator(
    state: ScrollState,
    insetStart: Dp = ScrollIndicatorDefaults.Inset,
    insetEnd: Dp = ScrollIndicatorDefaults.Inset,
    edgeInset: Dp = ScrollIndicatorDefaults.EdgeInset,
    thumbWidth: Dp = ScrollIndicatorDefaults.ThumbWidth,
    minThumbLength: Dp = ScrollIndicatorDefaults.MinThumbLength,
): Modifier =
    lumaScrollIndicator(
        reader = remember(state) { ScrollStateMetricsReader(state) },
        insetStart = insetStart,
        insetEnd = insetEnd,
        edgeInset = edgeInset,
        thumbWidth = thumbWidth,
        minThumbLength = minThumbLength,
    )

private object ScrollIndicatorDefaults {
    val Inset = 12.dp
    val EdgeInset = 2.dp
    val ThumbWidth = 3.dp
    val MinThumbLength = 44.dp
    /** The contact edge is one hairline: enough to define the pill on an arbitrary photo. */
    val ContactEdge = 1.dp
}

/** Thumb alphas, before the reveal alpha is multiplied in. Theme-authored, not palette hues. */
private const val THUMB_ALPHA_LIGHT = 0.70f
private const val THUMB_ALPHA_DARK = 0.66f
private const val CONTACT_EDGE_ALPHA = 0.50f
private const val REVEAL_EPSILON = 0.001f

/**
 * Pixel geometry of the indicator. A mutable holder reused in the draw phase: one instance per
 * scroll surface, no allocation per frame. Tests create a fresh holder and call
 * [computeScrollIndicatorGeometry] directly.
 */
class LumaScrollIndicatorGeometry() {
    /** False when the content fits the viewport (or the track is empty): draw nothing. */
    var hasRange: Boolean = false
        private set

    /** Position in the scroll range, 0 at the start and 1 at the end. */
    var fraction: Float = 0f
        private set

    /** Length of the thumb, in pixels. */
    var thumbLength: Float = 0f
        private set

    /** Distance from the viewport start to the thumb start, in pixels. */
    var thumbOffset: Float = 0f
        private set

    internal fun set(
        hasRange: Boolean,
        fraction: Float,
        thumbLength: Float,
        thumbOffset: Float,
    ) {
        this.hasRange = hasRange
        this.fraction = fraction
        this.thumbLength = thumbLength
        this.thumbOffset = thumbOffset
    }
}

/**
 * Pure geometry for the indicator, in pixels.
 *
 * [startInset] and [endInset] shorten the track so the thumb clears top chrome and the bottom
 * gesture area. The thumb keeps [minThumbLength] even in a 23 000-photo library, then maps the
 * remaining track linearly to the scroll range. Returns the same [out] holder, never a new object.
 *
 * @param viewportLength visible length of the scroller, in pixels.
 * @param contentLength total scrollable content, in pixels.
 * @param scrollOffset pixels scrolled from the start.
 * @param minThumbLength never drawn shorter than this, unless the track itself is shorter.
 */
fun computeScrollIndicatorGeometry(
    viewportLength: Float,
    contentLength: Float,
    scrollOffset: Float,
    startInset: Float,
    endInset: Float,
    minThumbLength: Float,
    out: LumaScrollIndicatorGeometry = LumaScrollIndicatorGeometry(),
): LumaScrollIndicatorGeometry {
    out.set(hasRange = false, fraction = 0f, thumbLength = 0f, thumbOffset = 0f)
    if (viewportLength <= 0f || contentLength <= viewportLength) return out

    val trackStart = startInset.coerceIn(0f, viewportLength)
    val trackEnd = (viewportLength - endInset).coerceAtLeast(trackStart)
    val track = trackEnd - trackStart
    if (track <= 0f) return out

    val range = contentLength - viewportLength
    val fraction = (scrollOffset / range).coerceIn(0f, 1f)
    val visibleShare = (viewportLength / contentLength).coerceIn(0f, 1f)
    val minThumb = minThumbLength.coerceIn(0f, track)
    val thumbLength = (track * visibleShare).coerceIn(minThumb, track)
    val thumbOffset = trackStart + fraction * (track - thumbLength)

    out.set(
        hasRange = true,
        fraction = fraction,
        thumbLength = thumbLength,
        thumbOffset = thumbOffset,
    )
    return out
}

/**
 * Horizontal position of the thumb. It sits on the trailing edge of the layout direction, so it
 * mirrors from the right in LTR to the left in RTL.
 */
fun scrollIndicatorLeft(
    viewportWidth: Float,
    edgeInset: Float,
    thumbWidth: Float,
    rtl: Boolean,
): Float = if (rtl) edgeInset else viewportWidth - edgeInset - thumbWidth

/**
 * The visibility rule: a real scroll range and a non-zero reveal. They are separate because the
 * scroller can be touched with nothing to scroll (overscroll gesture), which must not paint.
 */
fun isScrollIndicatorVisible(hasScrollRange: Boolean, revealAlpha: Float): Boolean =
    hasScrollRange && revealAlpha > REVEAL_EPSILON

/** Pixels of one scroll surface, reused by the draw phase. */
private class ScrollMetrics {
    var viewport: Float = 0f
    var content: Float = 0f
    var offset: Float = 0f

    fun set(viewport: Float, content: Float, offset: Float) {
        this.viewport = viewport
        this.content = content
        this.offset = offset
    }

    fun reset() {
        viewport = 0f
        content = 0f
        offset = 0f
    }
}

/** Reads a scroller into [ScrollMetrics] in draw, so no state read recomposes the screen. */
private interface ScrollMetricsReader {
    fun read(drawHeight: Float, out: ScrollMetrics)

    fun isScrolling(): Boolean
}

/**
 * Lazy lists have item-sized layout facts, not a content pixel length. The visible span gives the
 * local pitch; index × pitch is the position. Monotonic and smooth on the uniform rows and photo
 * grids this app scrolls, and honest about its approximation in the doc.
 */
private class LazyListMetricsReader(private val state: LazyListState) : ScrollMetricsReader {
    override fun read(drawHeight: Float, out: ScrollMetrics) {
        val info = state.layoutInfo
        val items = info.visibleItemsInfo
        if (items.isEmpty() || info.totalItemsCount == 0) {
            out.reset()
            return
        }
        val first = items[0]
        val last = items[items.size - 1]
        val viewport = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
        val span = (last.offset + last.size - first.offset).toFloat()
        if (viewport <= 0f || span <= 0f) {
            out.reset()
            return
        }
        val pitch = span / items.size
        val hasRange = state.canScrollBackward || state.canScrollForward
        val content =
            if (hasRange) (info.totalItemsCount * pitch).coerceAtLeast(viewport + 1f) else viewport
        val offset =
            when {
                !state.canScrollBackward -> 0f
                !state.canScrollForward -> content
                else -> first.index * pitch - first.offset
            }
        out.set(viewport, content, offset)
    }

    override fun isScrolling(): Boolean = state.isScrollInProgress
}

private class LazyGridMetricsReader(private val state: LazyGridState) : ScrollMetricsReader {
    override fun read(drawHeight: Float, out: ScrollMetrics) {
        val info = state.layoutInfo
        val items = info.visibleItemsInfo
        if (items.isEmpty() || info.totalItemsCount == 0) {
            out.reset()
            return
        }
        val first = items[0]
        val last = items[items.size - 1]
        val viewport = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
        val span = (last.offset.y + last.size.height - first.offset.y).toFloat()
        if (viewport <= 0f || span <= 0f) {
            out.reset()
            return
        }
        val pitch = span / items.size
        val hasRange = state.canScrollBackward || state.canScrollForward
        val content =
            if (hasRange) (info.totalItemsCount * pitch).coerceAtLeast(viewport + 1f) else viewport
        val offset =
            when {
                !state.canScrollBackward -> 0f
                !state.canScrollForward -> content
                else -> first.index * pitch - first.offset.y
            }
        out.set(viewport, content, offset)
    }

    override fun isScrolling(): Boolean = state.isScrollInProgress
}

/** A plain scroller reports its exact range; only the viewport must come from the draw size. */
private class ScrollStateMetricsReader(private val state: ScrollState) : ScrollMetricsReader {
    override fun read(drawHeight: Float, out: ScrollMetrics) {
        val viewport = drawHeight.coerceAtLeast(0f)
        val range = state.maxValue
        if (viewport <= 0f || range <= 0) {
            out.reset()
            return
        }
        out.set(viewport, viewport + range, state.value.toFloat())
    }

    override fun isScrolling(): Boolean = state.isScrollInProgress
}

@Composable
private fun Modifier.lumaScrollIndicator(
    reader: ScrollMetricsReader,
    insetStart: Dp,
    insetEnd: Dp,
    edgeInset: Dp,
    thumbWidth: Dp,
    minThumbLength: Dp,
): Modifier {
    val motion = LumaTheme.motion
    val colors = LumaTheme.colors
    val density = LocalDensity.current
    val reveal = remember { Animatable(0f) }
    val metrics = remember { ScrollMetrics() }
    val geometry = remember { LumaScrollIndicatorGeometry() }

    val fadeIn: AnimationSpec<Float> =
        remember(motion.reduced) {
            if (motion.reduced) snap()
            else tween(LumaDurations.SCROLLBAR_FADE_IN, easing = LumaEasing.Decelerate)
        }
    val fadeOut: AnimationSpec<Float> =
        remember(motion.reduced) {
            if (motion.reduced) snap()
            else tween(LumaDurations.SCROLLBAR_FADE_OUT, easing = LumaEasing.Accelerate)
        }

    // The linger is a duration, not a fade: reduced motion keeps it and only skips the ramp.
    LaunchedEffect(reader, fadeIn, fadeOut) {
        snapshotFlow { reader.isScrolling() }
            .distinctUntilChanged()
            .collectLatest { scrolling ->
                if (scrolling) {
                    reveal.animateTo(1f, fadeIn)
                } else if (reveal.value > REVEAL_EPSILON) {
                    delay(LumaDurations.SCROLLBAR_LINGER.toLong())
                    reveal.animateTo(0f, fadeOut)
                }
            }
    }

    val startInsetPx = with(density) { insetStart.toPx() }
    val endInsetPx = with(density) { insetEnd.toPx() }
    val edgeInsetPx = with(density) { edgeInset.toPx() }
    val thumbWidthPx = with(density) { thumbWidth.toPx() }
    val minThumbPx = with(density) { minThumbLength.toPx() }
    val contactEdgePx = with(density) { ScrollIndicatorDefaults.ContactEdge.toPx() }
    val fill = colors.content
    val contactEdge = colors.canvas
    val fillAlpha = if (colors.isDark) THUMB_ALPHA_DARK else THUMB_ALPHA_LIGHT

    return this.drawWithContent {
        drawContent()
        reader.read(size.height, metrics)
        computeScrollIndicatorGeometry(
            viewportLength = metrics.viewport,
            contentLength = metrics.content,
            scrollOffset = metrics.offset,
            startInset = startInsetPx,
            endInset = endInsetPx,
            minThumbLength = minThumbPx,
            out = geometry,
        )
        val alpha = reveal.value
        if (!isScrollIndicatorVisible(geometry.hasRange, alpha)) return@drawWithContent
        drawThumb(
            geometry = geometry,
            alpha = alpha,
            edgeInset = edgeInsetPx,
            thumbWidth = thumbWidthPx,
            contactEdge = contactEdgePx,
            fill = fill,
            fillAlpha = fillAlpha,
            edgeColor = contactEdge,
            layoutDirection = layoutDirection,
        )
    }
}

private fun DrawScope.drawThumb(
    geometry: LumaScrollIndicatorGeometry,
    alpha: Float,
    edgeInset: Float,
    thumbWidth: Float,
    contactEdge: Float,
    fill: Color,
    fillAlpha: Float,
    edgeColor: Color,
    layoutDirection: LayoutDirection,
) {
    val left =
        scrollIndicatorLeft(
            viewportWidth = size.width,
            edgeInset = edgeInset,
            thumbWidth = thumbWidth,
            rtl = layoutDirection == LayoutDirection.Rtl,
        )
    val top = geometry.thumbOffset
    val length = geometry.thumbLength

    // A local contact edge, not a glow: canvas-coloured in this theme, so it is invisible on the
    // app ground and becomes the opposite polarity over a photo of matching luminance.
    if (contactEdge > 0f) {
        drawRoundRect(
            color = edgeColor.copy(alpha = CONTACT_EDGE_ALPHA * alpha),
            topLeft = Offset(left - contactEdge, top - contactEdge),
            size = Size(thumbWidth + contactEdge * 2f, length + contactEdge * 2f),
            cornerRadius = CornerRadius((thumbWidth + contactEdge * 2f) / 2f),
        )
    }
    drawRoundRect(
        color = fill.copy(alpha = fillAlpha * alpha),
        topLeft = Offset(left, top),
        size = Size(thumbWidth, length),
        cornerRadius = CornerRadius(thumbWidth / 2f),
    )
}
