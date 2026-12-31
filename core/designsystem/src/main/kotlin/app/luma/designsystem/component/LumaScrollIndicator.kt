package app.luma.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.input.pointer.util.VelocityTracker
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** For short panels without a hoisted state, keep the thumb on the stationary viewport. */
@Composable
fun Modifier.lumaVerticalScroll(): Modifier {
    val state = rememberScrollState()
    return lumaScrollIndicator(state).verticalScroll(state)
}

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
 * - Position is an item fraction over [expectedItemCount] when the page knows its full extent, so
 *   a keyset page append cannot pull the thumb toward the start. The drawn thumb follows with a
 *   frame-time spring, and its length has a softer spring of its own.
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
    /**
     * How many items this surface will hold once every page has landed. A keyset-paged grid only
     * knows the loaded count; without the total, the denominator of the thumb position grows in
     * one step on every page append and the thumb is pulled toward the start. When the page knows
     * the real extent (a folder's count, a person's photo count), pass it here and the thumb maps
     * against the whole library from the first page. Null keeps the loaded count as the estimate.
     */
    expectedItemCount: Int? = null,
): Modifier {
    val expected = rememberUpdatedState(expectedItemCount)
    return lumaScrollIndicator(
        reader = remember(state) { LazyListMetricsReader(state) { expected.value } },
        insetStart = insetStart,
        insetEnd = insetEnd,
        edgeInset = edgeInset,
        thumbWidth = thumbWidth,
        minThumbLength = minThumbLength,
        labelAt = labelAt,
        minScreens = minScreens,
    )
}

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
    /** See the list overload. A paged grid that knows its total should pass it. */
    expectedItemCount: Int? = null,
): Modifier {
    val expected = rememberUpdatedState(expectedItemCount)
    return lumaScrollIndicator(
        reader = remember(state) { LazyGridMetricsReader(state) { expected.value } },
        insetStart = insetStart,
        insetEnd = insetEnd,
        edgeInset = edgeInset,
        thumbWidth = thumbWidth,
        minThumbLength = minThumbLength,
        labelAt = labelAt,
        minScreens = minScreens,
    )
}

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

    /**
     * Elastic travel past the last loaded item during a scrub. A paged grid cannot move to an
     * unloaded item, so the thumb stops at the loaded edge with this much give and returns on
     * release. It is a physical stop, not a promise that the rest of the track is reachable.
     */
    val ScrubGive = 24.dp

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

/**
 * Spring constants for the drawn thumb. Frame-time is fed in seconds, so 60 Hz and 120 Hz behave
 * identically. The position spring is very slightly under-damped (zeta ~= 0.86): a page append or
 * a scrub release lands with one soft settle instead of a step. The length spring is softer and
 * nearly critically damped, because a growing denominator should read as breathing, not bouncing.
 */
private const val POSITION_STIFFNESS = 760f
private const val POSITION_DAMPING = 47f
private const val LENGTH_STIFFNESS = 520f
private const val LENGTH_DAMPING = 42f
private const val GRAB_STIFFNESS = 1_300f
private const val GRAB_DAMPING = 58f

/** Below this, a spring is at rest: snap the last fraction of a pixel and stop integrating. */
private const val SPRING_EPSILON = 0.00025f
private const val SPRING_VELOCITY_EPSILON = 0.002f

/** Largest frame accepted and the integration sub-step. A late frame is split, not teleported. */
private const val MAX_FRAME_STEP = 1f / 30f
private const val MIN_FRAME_STEP = 1f / 240f
private const val INTEGRATION_STEP = 1f / 120f

/** Extra screens of content over [ScrollIndicatorDefaults.MinScreens] before the thumb is full. */
private const val RAMP_SCREENS = 0.5f

/**
 * A one-dimensional spring. Pure arithmetic, no Android types, so the thumb's response can be
 * tested without a device: frame-rate independence, settle, and the no-teleport rule.
 */
internal class LumaScrollSpring(private val stiffness: Float, private val damping: Float) {
    /** Current value. NaN until the first [snapTo], so the first visible frame never glides. */
    var value: Float = Float.NaN
        private set
    var velocity: Float = 0f
        private set

    val isSettled: Boolean
        get() =
            value.isFinite() &&
                abs(velocity) <= SPRING_VELOCITY_EPSILON &&
                abs(value - lastTarget) <= SPRING_EPSILON

    private var lastTarget: Float = 0f

    fun snapTo(target: Float) {
        value = target
        velocity = 0f
        lastTarget = target
    }

    /** Advance toward [target] by [dtSeconds], sub-stepping so a late frame stays stable. */
    fun advance(target: Float, dtSeconds: Float): Float {
        lastTarget = target
        if (!value.isFinite()) {
            snapTo(target)
            return value
        }
        var remaining = dtSeconds.coerceIn(MIN_FRAME_STEP, MAX_FRAME_STEP)
        while (remaining > 0f) {
            val step = remaining.coerceAtMost(INTEGRATION_STEP)
            val accel = stiffness * (target - value) - damping * velocity
            velocity += accel * step
            value += velocity * step
            remaining -= step
        }
        if (abs(target - value) <= SPRING_EPSILON && abs(velocity) <= SPRING_VELOCITY_EPSILON) {
            value = target
            velocity = 0f
        }
        return value
    }
}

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
 * Pixel geometry for the indicator.
 *
 * [startInset] and [endInset] shorten the track so the thumb clears top chrome and the bottom
 * gesture area. [visibleShare] is the honest fraction of the whole library the viewport shows
 * (loaded items / expected items), and [fraction] is the position in that whole library. Lazy
 * scrollers cannot expose a pixel content length, so position and length are supplied directly
 * instead of being reconstructed from an offset. Returns the same [out] holder: no per-frame
 * allocation.
 *
 * @param viewportLength visible length of the scroller, in pixels.
 * @param visibleShare share of the full content visible at once, 0..1.
 * @param fraction scroll position, 0 at the start and 1 at the end.
 * @param minThumbLength never drawn shorter than this, unless the track itself is shorter.
 */
fun computeScrollIndicatorGeometry(
    viewportLength: Float,
    visibleShare: Float,
    fraction: Float,
    startInset: Float,
    endInset: Float,
    minThumbLength: Float,
    out: LumaScrollIndicatorGeometry = LumaScrollIndicatorGeometry(),
): LumaScrollIndicatorGeometry {
    out.set(hasRange = false, fraction = 0f, thumbLength = 0f, thumbOffset = 0f)
    if (viewportLength <= 0f || visibleShare >= 1f) return out

    val trackStart = startInset.coerceIn(0f, viewportLength)
    val trackEnd = (viewportLength - endInset).coerceAtLeast(trackStart)
    val track = trackEnd - trackStart
    if (track <= 0f) return out

    val safeFraction = fraction.coerceIn(0f, 1f)
    val safeShare = visibleShare.coerceIn(0f, 1f)
    val minThumb = minThumbLength.coerceIn(0f, track)
    val thumbLength = (track * safeShare).coerceIn(minThumb, track)
    val thumbOffset = trackStart + safeFraction * (track - thumbLength)

    out.set(
        hasRange = true,
        fraction = safeFraction,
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

/** One frame of scroll facts, reused by the draw phase: no allocation per frame. */
private class ScrollMetrics {
    var viewport: Float = 0f
    var fraction: Float = 0f
    var visibleShare: Float = 0f

    fun set(viewport: Float, fraction: Float, visibleShare: Float) {
        this.viewport = viewport
        this.fraction = fraction
        this.visibleShare = visibleShare
    }

    fun reset() {
        viewport = 0f
        fraction = 0f
        visibleShare = 0f
    }
}

/**
 * Reads a scroller into [ScrollMetrics] in draw, so no state read recomposes the screen. The same
 * reader also maps a grab back to a target, which keeps draw and gesture on one source of truth.
 *
 * Position is expressed as an item fraction, not a pixel offset: `firstVisibleItemIndex` plus the
 * fraction of that item already scrolled past, over the **expected** item count. Item indices do
 * not wobble when a header enters the viewport or a row changes height, and a known total keeps
 * the denominator still while pages append (the page-append jump the old pitch estimate caused).
 */
private interface ScrollMetricsReader {
    fun read(drawHeight: Float, out: ScrollMetrics)

    fun isScrolling(): Boolean

    /** Number of loaded, addressable items; 0 when the scroller has no item model. */
    val itemCount: Int

    /** Total the position describes. Equal to [itemCount] unless the page knows its extent. */
    val positionCount: Int
        get() = itemCount

    /**
     * Largest position the loaded content can actually reach. A paged surface can draw the thumb
     * against the full library, but a scrub cannot move the grid past the last loaded item; this
     * is the honest stop for the drag, and when it is 1 there is no partial page to respect.
     */
    val maxReachableFraction: Float
        get() = 1f

    /** Item index the viewport currently starts at, or 0 for a plain scroller. */
    val currentIndex: Int

    /** Jump to [index], or as close as the content allows. */
    fun scrollToIndex(index: Int)

    /** Fraction of the scroll range, used when [itemCount] is zero. */
    fun scrollToFraction(fraction: Float)

    /** Honest position pill when the page supplies no label. */
    fun positionLabel(index: Int): String =
        if (positionCount <= 1) "" else
            "${(index + 1).coerceIn(1, positionCount)} / $positionCount"
}

/**
 * Fraction of one item already scrolled past. [offset] is the state's first-item scroll offset,
 * [itemSize] that item's measured size. Guarded because a zero-sized item exists in the frame
 * before layout settles.
 */
internal fun intraItemFraction(offset: Int, itemSize: Int): Float =
    if (itemSize <= 0) 0f else (offset.toFloat() / itemSize).coerceIn(0f, 1f)

/**
 * The shared lazy-item mapping. [loaded] is what the lazy layout can address; [expected] is the
 * page's promise of the full extent (or the loaded count when the page has none). When the list is
 * at the end of the loaded region but the page knows there is more, the thumb stays on the ratio
 * to the expected total instead of parking at 1 and jumping back on the next append.
 */
internal fun lazyScrollFraction(
    firstIndex: Int,
    intra: Float,
    loaded: Int,
    expected: Int,
    canScrollBackward: Boolean,
    canScrollForward: Boolean,
): Float =
    when {
        !canScrollBackward -> 0f
        !canScrollForward && expected <= loaded -> 1f
        else -> (firstIndex + intra) / (expected - 1).coerceAtLeast(1)
    }
        .coerceIn(0f, 1f)

/** Drag and draw use the same denominator, including pages yet to arrive. */
internal fun scrubTarget(fraction: Float, loaded: Int, expected: Int): Int =
    if (loaded <= 0) -1
    else (fraction.coerceIn(0f, 1f) * (maxOf(expected, loaded) - 1))
        .roundToInt().coerceAtMost(loaded - 1)

/** A lazy list reader. */
private class LazyListMetricsReader(
    private val state: LazyListState,
    private val expectedCount: () -> Int?,
) : ScrollMetricsReader {
    override val itemCount: Int
        get() = state.layoutInfo.totalItemsCount

    override val positionCount: Int
        get() = maxOf(itemCount, expectedCount() ?: 0)

    override val maxReachableFraction: Float
        get() {
            val loaded = itemCount
            val total = positionCount
            return if (total <= 1) 1f
            else (loaded - 1).coerceAtLeast(0).toFloat() / (total - 1)
        }

    override val currentIndex: Int
        get() = state.firstVisibleItemIndex

    override fun read(drawHeight: Float, out: ScrollMetrics) {
        val info = state.layoutInfo
        val items = info.visibleItemsInfo
        val loaded = info.totalItemsCount
        if (items.isEmpty() || loaded == 0) {
            out.reset()
            return
        }
        val viewport = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
        if (viewport <= 0f) {
            out.reset()
            return
        }
        val canScrollBackward = state.canScrollBackward
        val canScrollForward = state.canScrollForward
        if (!canScrollBackward && !canScrollForward) {
            out.set(viewport, 0f, 1f)
            return
        }
        val expected = (expectedCount() ?: loaded).coerceAtLeast(loaded)
        val first = items[0]
        val fraction =
            lazyScrollFraction(
                firstIndex = first.index,
                intra = intraItemFraction(state.firstVisibleItemScrollOffset, first.size),
                loaded = loaded,
                expected = expected,
                canScrollBackward = canScrollBackward,
                canScrollForward = canScrollForward,
            )
        val share = (items.size.toFloat() / expected).coerceIn(0f, 1f)
        out.set(viewport, fraction, share)
    }

    override fun isScrolling(): Boolean = state.isScrollInProgress

    override fun scrollToIndex(index: Int) {
        if (itemCount > 0) state.requestScrollToItem(index.coerceIn(0, itemCount - 1))
    }

    override fun scrollToFraction(fraction: Float) {
        if (itemCount > 0) scrollToIndex((fraction * (itemCount - 1)).roundToInt())
    }
}

/** A lazy grid reader. The same item mapping; only the measured size axis differs. */
private class LazyGridMetricsReader(
    private val state: LazyGridState,
    private val expectedCount: () -> Int?,
) : ScrollMetricsReader {
    override val itemCount: Int
        get() = state.layoutInfo.totalItemsCount

    override val positionCount: Int
        get() = maxOf(itemCount, expectedCount() ?: 0)

    override val maxReachableFraction: Float
        get() {
            val loaded = itemCount
            val total = positionCount
            return if (total <= 1) 1f
            else (loaded - 1).coerceAtLeast(0).toFloat() / (total - 1)
        }

    override val currentIndex: Int
        get() = state.firstVisibleItemIndex

    override fun read(drawHeight: Float, out: ScrollMetrics) {
        val info = state.layoutInfo
        val items = info.visibleItemsInfo
        val loaded = info.totalItemsCount
        if (items.isEmpty() || loaded == 0) {
            out.reset()
            return
        }
        val viewport = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
        if (viewport <= 0f) {
            out.reset()
            return
        }
        val canScrollBackward = state.canScrollBackward
        val canScrollForward = state.canScrollForward
        if (!canScrollBackward && !canScrollForward) {
            out.set(viewport, 0f, 1f)
            return
        }
        val expected = (expectedCount() ?: loaded).coerceAtLeast(loaded)
        val first = items[0]
        val fraction =
            lazyScrollFraction(
                firstIndex = first.index,
                // A single vertical step advances a whole row, including on wide grids.
                intra = intraItemFraction(
                    state.firstVisibleItemScrollOffset,
                    first.size.height + info.mainAxisItemSpacing,
                ) * (items.indexOfFirst { it.row != first.row }.takeIf { it > 0 } ?: 1),
                loaded = loaded,
                expected = expected,
                canScrollBackward = canScrollBackward,
                canScrollForward = canScrollForward,
            )
        val share = (items.size.toFloat() / expected).coerceIn(0f, 1f)
        out.set(viewport, fraction, share)
    }

    override fun isScrolling(): Boolean = state.isScrollInProgress

    override fun scrollToIndex(index: Int) {
        if (itemCount > 0) state.requestScrollToItem(index.coerceIn(0, itemCount - 1))
    }

    override fun scrollToFraction(fraction: Float) {
        if (itemCount > 0) scrollToIndex((fraction * (itemCount - 1)).roundToInt())
    }
}

/** A plain scroller reports an exact range and an exact visible share. */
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
        val content = viewport + range
        out.set(
            viewport = viewport,
            fraction = (state.value.toFloat() / range).coerceIn(0f, 1f),
            visibleShare = (viewport / content).coerceIn(0f, 1f),
        )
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
    // The page label is replaced on many recompositions (a person page appends a page, a folder
    // refreshes). Keeping the gesture recognizer keyed on its identity restarted a scrub mid-drag;
    // read the latest lambda through this state instead.
    val currentLabelAt = rememberUpdatedState(labelAt)
    val reveal = remember { Animatable(0f) }
    val metrics = remember { ScrollMetrics() }
    val geometry = remember { LumaScrollIndicatorGeometry() }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var scrubIndex by remember { mutableIntStateOf(0) }
    /** Finger speed while scrubbing, for the thumb's elastic stretch. Read only in draw. */
    var scrubSpeed by remember { mutableFloatStateOf(0f) }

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
    val scrubGivePx = with(density) { ScrollIndicatorDefaults.ScrubGive.toPx() }
    val bubbleStyle = LumaTheme.typography.dateBubble
    // The scroll label is a small raised pill, the same grammar as the All rail's year landmarks.
    // On a photo, bare caption text had no ground; the pill gives it one without a full scrim.
    val captionStyle = LumaTheme.typography.caption.copy(color = colors.content)
    val fill = colors.content
    val fillAlpha = if (colors.isDark) THUMB_ALPHA_DARK else THUMB_ALPHA_LIGHT

    // The drawn thumb follows its target with a spring integrated in seconds, so 60 Hz and 120 Hz
    // settle identically. It is slightly under-damped: a page append or a scrub release lands with
    // one quiet settle instead of a step. Length has its own softer spring, so a growing
    // denominator reads as breathing rather than the thumb shrinking in one frame.
    //
    // A new gesture snaps to the real position first, so a scroll never starts with a glide from
    // the previous session. The loop keeps running through the linger, so a page that lands just
    // after the finger stops still settles instead of snapping. All three values are Compose
    // state read only in draw: updates invalidate the draw phase, never composition.
    val shownFraction = remember { mutableFloatStateOf(Float.NaN) }
    val shownLength = remember { mutableFloatStateOf(Float.NaN) }
    val shownGrab = remember { mutableFloatStateOf(0f) }
    val positionSpring = remember { LumaScrollSpring(POSITION_STIFFNESS, POSITION_DAMPING) }
    val lengthSpring = remember { LumaScrollSpring(LENGTH_STIFFNESS, LENGTH_DAMPING) }
    val grabSpring = remember { LumaScrollSpring(GRAB_STIFFNESS, GRAB_DAMPING) }
    var indicatorHeight by remember { mutableIntStateOf(0) }
    val followMetrics = remember { ScrollMetrics() }
    val followGeometry = remember { LumaScrollIndicatorGeometry() }
    LaunchedEffect(reader, startInsetPx, endInsetPx, minThumbPx) {
        // Reset when the reader itself changes (a new screen); not on every scrub toggle.
        shownFraction.floatValue = Float.NaN
        shownLength.floatValue = Float.NaN
        shownGrab.floatValue = 0f
        positionSpring.snapTo(Float.NaN)
        lengthSpring.snapTo(Float.NaN)
        grabSpring.snapTo(0f)
        // One loop, not a restart per state change: a scrub release must spring from the finger,
        // never snap to the measured position because the collector restarted. A rising edge of
        // activity (a new gesture) is the only thing that snaps.
        var first = true
        var wasActive = false
        var lastNanos = 0L
        while (isActive) {
            val active = reader.isScrolling() || scrubbing
            if (!active && reveal.value <= REVEAL_EPSILON) {
                // Resting and hidden: schedule no frames until the user touches the scroller.
                snapshotFlow { reader.isScrolling() || scrubbing }.first { it }
                first = true
                lastNanos = 0L
                continue
            }
            if (active && !wasActive) first = true
            wasActive = active
            val now = withFrameNanos { it }
            val dt =
                if (lastNanos == 0L) MIN_FRAME_STEP
                else
                    ((now - lastNanos) / 1_000_000_000f)
                        .coerceIn(MIN_FRAME_STEP, MAX_FRAME_STEP)
            lastNanos = now
            grabSpring.advance(if (scrubbing) 1f else 0f, dt)
            shownGrab.floatValue = grabSpring.value.coerceIn(0f, 1f)
            if (indicatorHeight > 0) {
                reader.read(indicatorHeight.toFloat(), followMetrics)
                computeScrollIndicatorGeometry(
                    viewportLength = followMetrics.viewport,
                    visibleShare = followMetrics.visibleShare,
                    fraction = followMetrics.fraction,
                    startInset = startInsetPx,
                    endInset = endInsetPx,
                    minThumbLength = minThumbPx,
                    out = followGeometry,
                )
                val targetFraction =
                    if (scrubbing) scrubFraction.coerceIn(0f, 1f) else followGeometry.fraction
                val targetLength =
                    if (scrubbing) minThumbPx * 1.2f else followGeometry.thumbLength
                when {
                    // The drawn thumb is at the finger while scrubbing; start the release from
                    // exactly there so nothing jumps when scrubbing flips false.
                    scrubbing -> {
                        positionSpring.snapTo(targetFraction)
                        lengthSpring.snapTo(targetLength)
                        first = false
                    }
                    first || !positionSpring.value.isFinite() -> {
                        positionSpring.snapTo(targetFraction)
                        lengthSpring.snapTo(targetLength)
                        first = false
                    }
                    else -> {
                        positionSpring.advance(targetFraction, dt)
                        lengthSpring.advance(targetLength, dt)
                    }
                }
                shownFraction.floatValue = positionSpring.value
                shownLength.floatValue = lengthSpring.value
            }
        }
    }

    // One cache per draw node: a name changes only when the finger crosses an item boundary.
    var measuredLabel: String? = null
    var measuredLabelWidth: Float = -1f
    var labelLayout: TextLayoutResult? = null
    var measuredBubbleWidth = -1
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
        .pointerInput(reader, minScreens) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (reveal.value < 0.5f) return@awaitEachGesture
                reader.read(size.height.toFloat(), metrics)
                val screens =
                    if (metrics.visibleShare > 0f) 1f / metrics.visibleShare else 0f
                // Match the draw ramp: the strip is not a target until the thumb is at least
                // half revealed. Otherwise a tap could grab an invisible control.
                val presence = ((screens - minScreens) / RAMP_SCREENS).coerceIn(0f, 1f)
                val longEnough = presence * reveal.value >= 0.5f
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
                    visibleShare = metrics.visibleShare,
                    fraction = metrics.fraction,
                    startInset = startInsetPx,
                    endInset = endInsetPx,
                    minThumbLength = minThumbPx,
                    out = geometry,
                )
                val shown =
                    shownFraction.floatValue.takeIf { it.isFinite() } ?: geometry.fraction
                val thumbCenter = top + (bottom - top) * shown
                val drawnHalf = (shownLength.floatValue.takeIf { it.isFinite() }
                    ?: geometry.thumbLength) / 2f
                val onThumb = abs(down.position.y - thumbCenter) <= maxOf(grabSlopPx, drawnHalf)
                if (!longEnough || !onStrip || !onThumb) {
                    waitForUpOrCancellation()
                    return@awaitEachGesture
                }
                down.consume()
                scrubFraction = shown
                scrubIndex = reader.currentIndex
                scrubbing = true
                haptics.perform(view, LumaHapticEvent.ScrubEnter)
                // Keep the point of the thumb the finger actually grabbed. Without this the list
                // teleports so the thumb centre meets the finger, which feels like a jump.
                val grabOffset =
                    down.position.y - thumbCenter
                val tracker = VelocityTracker()
                tracker.resetTracking()
                tracker.addPosition(down.uptimeMillis, down.position)
                var lastIndex = -1
                var lastLabel = currentLabelAt.value?.invoke(scrubIndex)
                var lastTick = down.uptimeMillis
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change =
                            event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        event.changes.forEach(PointerInputChange::consume)
                        tracker.addPosition(change.uptimeMillis, change.position)
                        scrubSpeed = abs(tracker.calculateVelocity().y)
                        val raw =
                            ((change.position.y - grabOffset - top) / (bottom - top))
                                .coerceIn(0f, 1f)
                        val reachable = reader.maxReachableFraction.coerceIn(0f, 1f)
                        val give = (scrubGivePx / (bottom - top)).coerceIn(0f, 1f)
                        val fraction =
                            if (raw <= reachable) raw
                            else (reachable + (raw - reachable).coerceAtMost(give))
                                .coerceAtMost(1f)
                        scrubFraction = fraction
                        if (reader.itemCount > 0) {
                            val index = scrubTarget(raw, reader.itemCount, reader.positionCount)
                            if (index != lastIndex) {
                                reader.scrollToIndex(index)
                                lastIndex = index
                            }
                            scrubIndex = index
                        } else {
                            reader.scrollToFraction(fraction)
                        }
                        val labelAt = currentLabelAt.value
                        if (labelAt != null) {
                            val text = labelAt(scrubIndex)
                            if (text != null && text != lastLabel) {
                                if (change.uptimeMillis - lastTick >= 60L) {
                                    haptics.perform(view, LumaHapticEvent.MonthCross)
                                    lastTick = change.uptimeMillis
                                }
                                lastLabel = text
                            }
                        }
                    }
                } finally {
                    scrubbing = false
                    scrubSpeed = 0f
                }
            }
        }
        .drawWithContent {
            drawContent()
            if (reveal.value <= REVEAL_EPSILON) return@drawWithContent
            reader.read(size.height, metrics)
            computeScrollIndicatorGeometry(
                viewportLength = metrics.viewport,
                visibleShare = metrics.visibleShare,
                fraction = metrics.fraction,
                startInset = startInsetPx,
                endInset = endInsetPx,
                minThumbLength = minThumbPx,
                out = geometry,
            )
            val screens =
                if (metrics.visibleShare > 0f) 1f / metrics.visibleShare else 0f
            // A page append can cross the "enough to need a thumb" threshold in one step. Fade it
            // in over half a screen of extra content instead of popping it into existence.
            val presence = ((screens - minScreens) / RAMP_SCREENS).coerceIn(0f, 1f)
            val longEnough = screens >= minScreens
            val alpha = reveal.value * presence
            if (!longEnough || !isScrollIndicatorVisible(geometry.hasRange, alpha))
                return@drawWithContent

            val fraction =
                if (scrubbing) scrubFraction
                else shownFraction.floatValue.takeIf { it.isFinite() } ?: geometry.fraction
            val cx =
                if (rtl) edgeInsetPx + thumbActivePx / 2f
                else size.width - edgeInsetPx - thumbActivePx / 2f
            val trackTop = startInsetPx + minThumbPx / 2f
            val trackBottom =
                (size.height - endInsetPx - minThumbPx / 2f).coerceAtLeast(trackTop + 1f)
            val cy = trackTop + (trackBottom - trackTop) * fraction.coerceIn(0f, 1f)
            val trackLength = trackBottom - trackTop
            val baseLength =
                (if (scrubbing) minThumbPx * 1.2f
                    else shownLength.floatValue.takeIf { it.isFinite() } ?: geometry.thumbLength)
                    .coerceIn(minThumbPx.coerceAtMost(trackLength), trackLength)
            // The thumb answers the finger: it firms and stretches a little with scrub speed, then
            // springs back. Bounded hard so it never reads as a rubber toy.
            val grab = shownGrab.floatValue.coerceIn(0f, 1f)
            val stretch =
                if (scrubbing) (scrubSpeed / 6_000f).coerceIn(0f, 0.22f) else 0f
            val w =
                (thumbWidthPx + (thumbActivePx - thumbWidthPx) * grab) *
                    (1f - stretch * 0.35f)
            val h = baseLength * (1f + 0.15f * grab + stretch)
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
                            (size.height - hLabel - 4.dp.toPx()).coerceAtLeast(4.dp.toPx()),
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
                val pillIndex = scrubIndex
                val text =
                    currentLabel?.takeIf { it.isNotBlank() }
                        ?: reader.positionLabel(pillIndex)
                if (text.isNotBlank()) {
                    val maxWidth = (size.width - edgeInsetPx - thumbActivePx - 38.dp.toPx())
                        .roundToInt().coerceAtLeast(1)
                    if (text != measuredBubble || maxWidth != measuredBubbleWidth) {
                        measuredBubble = text
                        measuredBubbleWidth = maxWidth
                        bubbleLayout = measurer?.measure(
                            text = text,
                            style = bubbleStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            constraints = Constraints(maxWidth = maxWidth),
                        )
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
                                (size.height - bh - 8.dp.toPx()).coerceAtLeast(8.dp.toPx()),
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
