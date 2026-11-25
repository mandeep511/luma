package app.luma.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LocalLumaTextMeasurer
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A quiet scroll position instrument: one thin thumb that can be **grabbed**.
 *
 * It is deliberately more than a scrollbar. While it is visible, the trailing 40dp strip is a
 * direct-manipulation surface: put a finger on it and the list follows index-for-index, with a
 * live pill naming the place you are passing ("March 2026", "Cameras", "412 / 2,000"). That is the
 * same grammar as the All timeline's date rail, reduced to what any list can honestly say.
 *
 * - It appears only while a scroll or fling is moving, lingers
 *   [LumaDurations.SCROLLBAR_LINGER] after motion stops, then fades. The strip is inert while
 *   hidden, so it never steals a photo tap.
 * - Content shorter than [minScreens] viewports never draws it: a thumb on a two-screen list is
 *   noise, not orientation.
 * - [labelAt] is optional and page-owned. Folders can name the folder, People the person, Search
 *   the result position. Without it the pill honestly says "412 / 2,000".
 * - Drawn with [drawWithContent] and handled with a strip-scoped [pointerInput] on the scroller
 *   itself; no wrapper Box, no layout shift, no full-screen transparent control.
 * - Reduced motion keeps the linger and skips only the fade.
 *
 * The thumb uses the theme's content colour with a one-hairline contact edge in the canvas colour;
 * over a photo that polarity flip keeps it readable without a glow or a full-width scrim.
 */
@Composable
fun Modifier.lumaScrollIndicator(
    state: LazyListState,
    insetStart: Dp = ScrollIndicatorDefaults.Inset,
    insetEnd: Dp = ScrollIndicatorDefaults.Inset,
    edgeInset: Dp = ScrollIndicatorDefaults.EdgeInset,
    thumbWidth: Dp = ScrollIndicatorDefaults.ThumbWidth,
    minThumbLength: Dp = ScrollIndicatorDefaults.MinThumbLength,
    labelAt: ((Int) -> String?)? = null,
    minScreens: Float = ScrollIndicatorDefaults.MinScreens,
): Modifier =
    lumaScrollIndicator(
        reader = remember(state) { LazyListMetricsReader(state) },
        insetStart = insetStart,
        insetEnd = insetEnd,
        edgeInset = edgeInset,
        thumbWidth = thumbWidth,
        minThumbLength = minThumbLength,
        labelAt = labelAt,
        minScreens = minScreens,
    )

/**
 * [lumaScrollIndicator] for a lazy grid: Folders, Search, People, Person detail, Wardrobe and
 * pickers.
 */
@Composable
fun Modifier.lumaScrollIndicator(
    state: LazyGridState,
    insetStart: Dp = ScrollIndicatorDefaults.Inset,
    insetEnd: Dp = ScrollIndicatorDefaults.Inset,
    edgeInset: Dp = ScrollIndicatorDefaults.EdgeInset,
    thumbWidth: Dp = ScrollIndicatorDefaults.ThumbWidth,
    minThumbLength: Dp = ScrollIndicatorDefaults.MinThumbLength,
    labelAt: ((Int) -> String?)? = null,
    minScreens: Float = ScrollIndicatorDefaults.MinScreens,
): Modifier =
    lumaScrollIndicator(
        reader = remember(state) { LazyGridMetricsReader(state) },
        insetStart = insetStart,
        insetEnd = insetEnd,
        edgeInset = edgeInset,
        thumbWidth = thumbWidth,
        minThumbLength = minThumbLength,
        labelAt = labelAt,
        minScreens = minScreens,
    )

/**
 * [lumaScrollIndicator] for a plain [ScrollState]. It has no item index, so the pill reports the
 * honest position instead of pretending to name a row.
 */
@Composable
fun Modifier.lumaScrollIndicator(
    state: ScrollState,
    insetStart: Dp = ScrollIndicatorDefaults.Inset,
    insetEnd: Dp = ScrollIndicatorDefaults.Inset,
    edgeInset: Dp = ScrollIndicatorDefaults.EdgeInset,
    thumbWidth: Dp = ScrollIndicatorDefaults.ThumbWidth,
    minThumbLength: Dp = ScrollIndicatorDefaults.MinThumbLength,
    labelAt: ((Int) -> String?)? = null,
    minScreens: Float = ScrollIndicatorDefaults.MinScreens,
): Modifier {
    val scope = rememberCoroutineScope()
    return lumaScrollIndicator(
        reader = remember(state, scope) { ScrollStateMetricsReader(state, scope) },
        insetStart = insetStart,
        insetEnd = insetEnd,
        edgeInset = edgeInset,
        thumbWidth = thumbWidth,
        minThumbLength = minThumbLength,
        labelAt = labelAt,
        minScreens = minScreens,
    )
}

private object ScrollIndicatorDefaults {
    val Inset = 12.dp
    val EdgeInset = 2.dp
    val ThumbWidth = 3.dp
    val MinThumbLength = 44.dp

    /** The strip a finger may grab while the thumb is visible. */
    val HitWidth = 40.dp

    /** How far from the thumb a down may land and still be a grab, not a tap on a tile. */
    val GrabSlop = 28.dp

    /** Below this many viewports the thumb is noise, not orientation. */
    const val MinScreens = 2.0f

    /** The contact edge is one hairline: enough to define the pill on an arbitrary photo. */
    val ContactEdge = 1.dp
}

/** Thumb alphas, before the reveal alpha is multiplied in. Theme-authored, not palette hues. */
private const val THUMB_ALPHA_LIGHT = 0.70f
private const val THUMB_ALPHA_DARK = 0.66f
private const val CONTACT_EDGE_ALPHA = 0.50f
private const val REVEAL_EPSILON = 0.001f

/** How much of the remaining gap the follower closes each frame (~60 Hz). */
private const val FOLLOW_PER_FRAME = 0.42f
private const val FOLLOW_EPSILON = 0.0004f

/** Frames the follower keeps running after the scroller stops (~230 ms at 60 Hz). */
private const val FOLLOW_AFTER_STOP_FRAMES = 14

/** Extra screens of content over [ScrollIndicatorDefaults.MinScreens] before the thumb is full. */
private const val RAMP_SCREENS = 0.5f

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

/**
 * Reads a scroller into [ScrollMetrics] in draw, so no state read recomposes the screen. The same
 * reader also maps a grab back to a target, which keeps draw and gesture on one source of truth.
 */
private interface ScrollMetricsReader {
    fun read(drawHeight: Float, out: ScrollMetrics)

    fun isScrolling(): Boolean

    /** Number of addressable positions; 0 when the scroller has no item model. */
    val itemCount: Int

    /** Item index the viewport currently starts at, or 0 for a plain scroller. */
    val currentIndex: Int

    /** Jump to [index], or as close as the content allows. */
    fun scrollToIndex(index: Int)

    /** Fraction of the scroll range, used when [itemCount] is zero. */
    fun scrollToFraction(fraction: Float)

    /** Honest position pill when the page supplies no label. */
    fun positionLabel(index: Int): String =
        if (itemCount <= 1) "" else "${(index + 1).coerceIn(1, itemCount)} / $itemCount"
}

/**
 * Lazy lists have item-sized layout facts, not a content pixel length. The visible span gives the
 * local pitch; index x pitch is the position. Monotonic and smooth on the uniform rows and photo
 * grids this app scrolls, and honest about its approximation in the doc.
 */
private class LazyListMetricsReader(private val state: LazyListState) : ScrollMetricsReader {
    override val itemCount: Int
        get() = state.layoutInfo.totalItemsCount

    override val currentIndex: Int
        get() = state.firstVisibleItemIndex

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

    override fun scrollToIndex(index: Int) {
        if (itemCount > 0) state.requestScrollToItem(index.coerceIn(0, itemCount - 1))
    }

    override fun scrollToFraction(fraction: Float) {
        if (itemCount > 0) scrollToIndex((fraction * (itemCount - 1)).roundToInt())
    }
}

private class LazyGridMetricsReader(private val state: LazyGridState) : ScrollMetricsReader {
    override val itemCount: Int
        get() = state.layoutInfo.totalItemsCount

    override val currentIndex: Int
        get() = state.firstVisibleItemIndex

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

    override fun scrollToIndex(index: Int) {
        if (itemCount > 0) state.requestScrollToItem(index.coerceIn(0, itemCount - 1))
    }

    override fun scrollToFraction(fraction: Float) {
        if (itemCount > 0) scrollToIndex((fraction * (itemCount - 1)).roundToInt())
    }
}

/** A plain scroller reports its exact range; only the viewport must come from the draw size. */
private class ScrollStateMetricsReader(
    private val state: ScrollState,
    private val scope: CoroutineScope,
) : ScrollMetricsReader {
    override val itemCount: Int = 0
    override val currentIndex: Int = 0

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

    override fun scrollToIndex(index: Int) = Unit

    override fun scrollToFraction(fraction: Float) {
        val target = (fraction.coerceIn(0f, 1f) * state.maxValue).roundToInt()
        scope.launch { state.scrollTo(target) }
    }

    override fun positionLabel(index: Int): String =
        "${(state.value.toFloat() / state.maxValue.coerceAtLeast(1)).times(100).roundToInt()}%"
}

@Composable
private fun Modifier.lumaScrollIndicator(
    reader: ScrollMetricsReader,
    insetStart: Dp,
    insetEnd: Dp,
    edgeInset: Dp,
    thumbWidth: Dp,
    minThumbLength: Dp,
    labelAt: ((Int) -> String?)?,
    minScreens: Float,
): Modifier {
    val motion = LumaTheme.motion
    val colors = LumaTheme.colors
    val density = LocalDensity.current
    val view = LocalView.current
    val haptics = LumaTheme.haptics
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val measurer = LocalLumaTextMeasurer.current
    val reveal = remember { Animatable(0f) }
    val metrics = remember { ScrollMetrics() }
    val geometry = remember { LumaScrollIndicatorGeometry() }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var scrubIndex by remember { mutableIntStateOf(0) }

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
    LaunchedEffect(reader, fadeIn, fadeOut, scrubbing) {
        snapshotFlow { reader.isScrolling() || scrubbing }
            .distinctUntilChanged()
            .collectLatest { active ->
                if (active) {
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
    val thumbActivePx = with(density) { (thumbWidth + 2.dp).toPx() }
    val minThumbPx = with(density) { minThumbLength.toPx() }
    val hitWidthPx = with(density) { ScrollIndicatorDefaults.HitWidth.toPx() }
    val contactEdgePx = with(density) { ScrollIndicatorDefaults.ContactEdge.toPx() }
    val grabSlopPx = with(density) { ScrollIndicatorDefaults.GrabSlop.toPx() }
    val bubbleStyle = LumaTheme.typography.dateBubble
    // The scroll label is a small raised pill, the same grammar as the All rail's year landmarks.
    // On a photo, bare caption text had no ground; the pill gives it one without a full scrim.
    val captionStyle = LumaTheme.typography.caption.copy(color = colors.content)
    val fill = colors.content
    val fillAlpha = if (colors.isDark) THUMB_ALPHA_DARK else THUMB_ALPHA_LIGHT

    // The drawn thumb follows its target with a short exponential settle. A page append changes
    // the lazy item count (the denominator of the position) in one step; the thumb glides to the
    // new fraction instead of jumping, and releasing a scrub settles instead of snapping. A new
    // gesture snaps to the real position first, so a scroll never starts with a glide from the
    // previous session. Both values are read in draw, so this never recomposes the screen.
    val shownFraction = remember { mutableFloatStateOf(-1f) }
    var indicatorHeight by remember { mutableIntStateOf(0) }
    val followMetrics = remember { ScrollMetrics() }
    val followGeometry = remember { LumaScrollIndicatorGeometry() }
    LaunchedEffect(reader, startInsetPx, endInsetPx, minThumbPx) {
        shownFraction.floatValue = -1f
        snapshotFlow { reader.isScrolling() }
            .collectLatest { scrolling ->
                if (!scrolling && reveal.value <= REVEAL_EPSILON) return@collectLatest
                var first = true
                var settleFrames = 0
                while (isActive) {
                    withFrameNanos { }
                    // After motion stops, keep following just long enough to land a late page
                    // append, then let the linger run without scheduling frames.
                    if (!scrolling && ++settleFrames > FOLLOW_AFTER_STOP_FRAMES) break
                    if (indicatorHeight <= 0) continue
                    reader.read(indicatorHeight.toFloat(), followMetrics)
                    computeScrollIndicatorGeometry(
                        viewportLength = followMetrics.viewport,
                        contentLength = followMetrics.content,
                        scrollOffset = followMetrics.offset,
                        startInset = startInsetPx,
                        endInset = endInsetPx,
                        minThumbLength = minThumbPx,
                        out = followGeometry,
                    )
                    val target = if (followGeometry.hasRange) followGeometry.fraction else 0f
                    val current = shownFraction.floatValue
                    if (first || current < 0f) {
                        shownFraction.floatValue = target
                        first = false
                    } else {
                        val next = current + (target - current) * FOLLOW_PER_FRAME
                        shownFraction.floatValue =
                            if (abs(target - next) < FOLLOW_EPSILON) target else next
                    }
                    if (!scrolling && reveal.value <= REVEAL_EPSILON) break
                }
            }
    }

    // One cache per draw node: a name changes only when the finger crosses an item boundary.
    var measuredLabel: String? = null
    var measuredLabelWidth: Float = -1f
    var labelLayout: TextLayoutResult? = null
    var measuredBubble: String? = null
    var bubbleLayout: TextLayoutResult? = null
    // The page label is looked up by index. Cache it so a date or name is formatted once per
    // crossing, not once per frame; a page that changes its lambda (a rename, a new sort)
    // invalidates it naturally.
    var labelAtFor: ((Int) -> String?)? = null
    var labelAtIndex = Int.MIN_VALUE
    var labelAtText: String? = null

    return this
        .onSizeChanged { indicatorHeight = it.height }
        .pointerInput(reader, labelAt, minScreens) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                reader.read(size.height.toFloat(), metrics)
                val longEnough = metrics.content >= metrics.viewport * minScreens
                val onStrip =
                    if (rtl) down.position.x <= hitWidthPx
                    else down.position.x >= size.width - hitWidthPx
                // Grab the thumb, not the whole edge: a tap on a photo near the edge still reaches
                // the photo. The tolerance is one comfortable finger pad.
                val thumbHalf = minThumbPx / 2f
                val top = startInsetPx + thumbHalf
                val bottom = (size.height - endInsetPx - thumbHalf).coerceAtLeast(top + 1f)
                computeScrollIndicatorGeometry(
                    viewportLength = metrics.viewport,
                    contentLength = metrics.content,
                    scrollOffset = metrics.offset,
                    startInset = startInsetPx,
                    endInset = endInsetPx,
                    minThumbLength = minThumbPx,
                    out = geometry,
                )
                val shown = shownFraction.floatValue.takeIf { it >= 0f } ?: geometry.fraction
                val thumbCenter = top + (bottom - top) * shown
                val onThumb = abs(down.position.y - thumbCenter) <= grabSlopPx
                if (!longEnough || !onStrip || !onThumb || reveal.value < 0.5f) {
                    waitForUpOrCancellation()
                    return@awaitEachGesture
                }
                down.consume()
                scrubbing = true
                haptics.perform(view, LumaHapticEvent.ScrubEnter)
                var lastLabel: String? = null
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change =
                            event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        event.changes.forEach(PointerInputChange::consume)
                        val fraction =
                            ((change.position.y - top) / (bottom - top)).coerceIn(0f, 1f)
                        scrubFraction = fraction
                        reader.scrollToFraction(fraction)
                        val index =
                            if (reader.itemCount > 1)
                                (fraction * (reader.itemCount - 1)).roundToInt()
                            else 0
                        scrubIndex = index
                        if (labelAt != null) {
                            val text = labelAt(index)
                            if (text != null && text != lastLabel) {
                                haptics.perform(view, LumaHapticEvent.MonthCross)
                                lastLabel = text
                            }
                        }
                    }
                } finally {
                    scrubbing = false
                }
            }
        }
        .drawWithContent {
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
            val screens = if (metrics.viewport > 0f) metrics.content / metrics.viewport else 0f
            // A page append can cross the "enough to need a thumb" threshold in one step. Fade it
            // in over half a screen of extra content instead of popping it into existence.
            val presence = ((screens - minScreens) / RAMP_SCREENS).coerceIn(0f, 1f)
            val longEnough = screens >= minScreens
            val alpha = reveal.value * presence
            if (!longEnough || !isScrollIndicatorVisible(geometry.hasRange, alpha))
                return@drawWithContent

            val fraction =
                if (scrubbing) scrubFraction
                else shownFraction.floatValue.takeIf { it >= 0f } ?: geometry.fraction
            val cx =
                if (rtl) edgeInsetPx + thumbActivePx / 2f
                else size.width - edgeInsetPx - thumbActivePx / 2f
            val trackTop = startInsetPx + minThumbPx / 2f
            val trackBottom =
                (size.height - endInsetPx - minThumbPx / 2f).coerceAtLeast(trackTop + 1f)
            val cy = trackTop + (trackBottom - trackTop) * fraction
            val w = if (scrubbing) thumbActivePx else thumbWidthPx
            val h = if (scrubbing) minThumbPx * 1.15f else minThumbPx
            drawThumb(cx, cy, w, h, alpha, fill, fillAlpha, contactEdgePx, colors.canvas)

            // A page-owned name is the useful label; otherwise the pill states the honest
            // position while the finger is down and stays quiet during a normal scroll.
            val labelIndex = if (scrubbing) scrubIndex else reader.currentIndex
            val currentLabel =
                if (labelAt === labelAtFor && labelIndex == labelAtIndex) {
                    labelAtText
                } else {
                    labelAt
                        ?.invoke(labelIndex)
                        .also {
                            labelAtFor = labelAt
                            labelAtIndex = labelIndex
                            labelAtText = it
                        }
                }
            if (currentLabel != null && !scrubbing) {
                val maxLabelWidth = (size.width - 120.dp.toPx()).coerceAtLeast(96.dp.toPx())
                if (currentLabel != measuredLabel || maxLabelWidth != measuredLabelWidth) {
                    measuredLabel = currentLabel
                    measuredLabelWidth = maxLabelWidth
                    labelLayout =
                        measurer?.measure(
                            text = currentLabel,
                            style = captionStyle,
                            overflow = TextOverflow.Ellipsis,
                            maxLines = 1,
                            constraints = Constraints(maxWidth = maxLabelWidth.roundToInt()),
                        )
                }
                labelLayout?.let { layout ->
                    val padH = 6.dp.toPx()
                    val padV = 3.dp.toPx()
                    val wLabel = layout.size.width + padH * 2
                    val hLabel = layout.size.height + padV * 2
                    val x =
                        if (rtl) cx + w / 2f + 8.dp.toPx()
                        else cx - w / 2f - 8.dp.toPx() - wLabel
                    val y =
                        (cy - hLabel / 2f).coerceIn(
                            4.dp.toPx(),
                            size.height - hLabel - 4.dp.toPx(),
                        )
                    drawRoundRect(
                        color = colors.surfaceRaised,
                        topLeft = Offset(x, y),
                        size = Size(wLabel, hLabel),
                        cornerRadius = CornerRadius(hLabel / 2f),
                        alpha = alpha * 0.92f,
                    )
                    drawText(
                        layout,
                        topLeft = Offset(x + padH, y + padV),
                        alpha = alpha,
                    )
                }
            }

            if (scrubbing) {
                val text =
                    currentLabel?.takeIf { it.isNotBlank() }
                        ?: reader.positionLabel(scrubIndex)
                if (text.isNotBlank()) {
                    if (text != measuredBubble) {
                        measuredBubble = text
                        bubbleLayout = measurer?.measure(text, bubbleStyle)
                    }
                    bubbleLayout?.let { layout ->
                        val padH = 10.dp.toPx()
                        val padV = 4.dp.toPx()
                        val bw = layout.size.width + padH * 2
                        val bh = layout.size.height + padV * 2
                        val x =
                            if (rtl) cx + w / 2f + 10.dp.toPx()
                            else cx - w / 2f - 10.dp.toPx() - bw
                        val y =
                            (cy - bh / 2f).coerceIn(
                                8.dp.toPx(),
                                size.height - bh - 8.dp.toPx(),
                            )
                        drawRoundRect(
                            color = colors.accentContainer,
                            topLeft = Offset(x, y),
                            size = Size(bw, bh),
                            cornerRadius = CornerRadius(bh / 2f),
                        )
                        drawText(
                            layout,
                            topLeft = Offset(x + padH, y + padV),
                            color = colors.onAccentContainer,
                        )
                    }
                }
            }
        }
}

private fun DrawScope.drawThumb(
    cx: Float,
    cy: Float,
    width: Float,
    height: Float,
    alpha: Float,
    fill: Color,
    fillAlpha: Float,
    contactEdge: Float,
    edgeColor: Color,
) {
    val topLeft = Offset(cx - width / 2f, cy - height / 2f)
    val size = Size(width, height)
    val corner = CornerRadius(width / 2f)
    drawRoundRect(
        color = fill.copy(alpha = fillAlpha),
        topLeft = topLeft,
        size = size,
        cornerRadius = corner,
        alpha = alpha,
    )
    drawRoundRect(
        color = edgeColor.copy(alpha = CONTACT_EDGE_ALPHA),
        topLeft = topLeft,
        size = size,
        cornerRadius = corner,
        alpha = alpha,
        style = androidx.compose.ui.graphics.drawscope.Stroke(contactEdge),
    )
}
