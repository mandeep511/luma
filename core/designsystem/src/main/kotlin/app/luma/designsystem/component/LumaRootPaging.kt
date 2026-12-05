package app.luma.designsystem.component

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastFirstOrNull
import app.luma.designsystem.foundation.PageArrivalRequest
import kotlin.math.abs
import kotlin.math.max

/**
 * A root-level swipe: which root is showing, whether the screen's own state allows paging now, and
 * how to move to another root. Built by the host (`:app` owns the tab order); the screen owns the
 * gate flags because only it knows whether a selection, picker, sheet or grid drag is active.
 */
@Immutable
data class RootSwipe(
    val index: Int,
    val enabled: Boolean,
    val scrolling: Boolean,
    val onSelect: (Int) -> Unit,
    val arrivalRequest: PageArrivalRequest? = null,
)

/**
 * The host's half of the root swipe: which root this surface is and where to go. Features take this
 * and add their own gate flags, so `:app` never has to know whether a sheet or selection is open.
 */
@Immutable
data class RootPaging(
    val index: Int,
    val onSelect: (Int) -> Unit,
    val arrivalRequest: PageArrivalRequest? = null,
    val onSwipe: (Int) -> Unit = onSelect,
) {
    fun swipe(enabled: Boolean, scrolling: Boolean): RootSwipe =
        RootSwipe(index, enabled, scrolling, onSwipe, arrivalRequest)
}

/** Which way the finger has committed, or [None] before touch slop is crossed. */
enum class RootSwipeAxis {
    None,
    Horizontal,
    Vertical,
}

/**
 * Pure decisions for the All / Folders / Explore swipe. Kept here, with tests, so the gesture
 * cannot quietly gain a state in which it misfires:
 *
 * - the current tab must be a root ([enabled] is false for a detail, picker, selection, sheet,
 *   dialog or overlay);
 * - the list must not already be scrolling/flinging;
 * - the touch must not start in a system back-gesture edge;
 * - vertical movement always wins (the grid's own scroll), then horizontal is direction-locked;
 * - direction mirrors in RTL (swiping toward the end is the next tab);
 * - a swipe commits on real travel or a deliberate fling, never on a stray wobble.
 */
object RootPageGesture {

    /** The three permanent roots. */
    const val ROOT_COUNT = 3

    /** Share of the width a drag must travel before it changes tab. */
    const val COMMIT_FRACTION = 0.18f

    /** Minimum travel that can combine with a fling to commit. */
    val FLING_MIN = 24.dp

    /** Fling speed that commits a short-but-deliberate swipe. */
    val FLING_VELOCITY = 900.dp

    /** Direction lock: horizontal must beat vertical by this factor, not just by a pixel. */
    private const val DOMINANCE = 1.25f

    fun axis(dx: Float, dy: Float, slopPx: Float): RootSwipeAxis {
        val ax = abs(dx)
        val ay = abs(dy)
        if (ax < slopPx && ay < slopPx) return RootSwipeAxis.None
        return if (ax > ay * DOMINANCE) RootSwipeAxis.Horizontal else RootSwipeAxis.Vertical
    }

    /** True when [x] (pointer down, px) is inside a system back-gesture edge. */
    fun inEdgeZone(x: Float, width: Float, startPx: Float, endPx: Float): Boolean =
        x <= startPx || x >= width - endPx

    /**
     * The root to move to, or null when this gesture must do nothing. [commitPx] is the travel
     * threshold for the current window; [flingPx]/[flingVelocityPx] allow a shorter fast swipe.
     * [pageCount] is 3 for the shipped roots and exists so the pure rule is testable.
     */
    fun target(
        index: Int,
        dx: Float,
        dy: Float,
        velocityX: Float,
        rtl: Boolean,
        enabled: Boolean,
        scrolling: Boolean,
        inEdgeZone: Boolean,
        commitPx: Float,
        flingPx: Float,
        flingVelocityPx: Float,
        pageCount: Int = ROOT_COUNT,
    ): Int? {
        if (!enabled || scrolling || inEdgeZone) return null
        if (index !in 0 until pageCount) return null
        if (axis(dx, dy, 0f) != RootSwipeAxis.Horizontal) return null
        val travel = abs(dx)
        val committed =
            travel >= commitPx || (travel >= flingPx && abs(velocityX) >= flingVelocityPx)
        if (!committed) return null
        // Swiping toward the logical end advances; the physical direction flips in RTL.
        val forward = if (rtl) dx > 0f else dx < 0f
        val next = if (forward) index + 1 else index - 1
        return next.takeIf { it in 0 until pageCount }
    }
}

/**
 * Claims horizontal drags for a region that owns them (a photographic carousel and its caption
 * row), so the root swipe above cannot take a gesture that began there. The scrollable inside still
 * receives the drag first; this only marks it as spoken for on the way back up. Vertical drags are
 * untouched, because they belong to the page underneath.
 */
fun Modifier.rootSwipeGuard(): Modifier =
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var horizontal = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val change = event.changes.fastFirstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                if (!horizontal) {
                    val dx = change.position.x - down.position.x
                    val dy = change.position.y - down.position.y
                    horizontal =
                        RootPageGesture.axis(dx, dy, viewConfiguration.touchSlop) ==
                            RootSwipeAxis.Horizontal
                }
                if (horizontal) change.consume()
            }
        }
    }

/**
 * The root swipe recognizer. Attach it to the root surface only; it is passive until a horizontal
 * drag beats touch slop and the vertical axis, so the grid's scroll, a tile tap and the dock all
 * behave exactly as before. It never consumes a vertical drag, and it ignores touches that begin in
 * a system back-gesture edge.
 *
 * There is deliberately no finger-follow page: the roots are separate Navigation entries with their
 * own scroll, selection and ViewModels, so the existing stack transition is the page motion.
 * Committing on release keeps those states intact and never composes a second root.
 */
@Composable
fun Modifier.rootPageSwipe(swipe: RootSwipe): Modifier {
    val current by rememberUpdatedState(swipe)
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val gestures = WindowInsets.systemGestures.asPaddingValues()
    val mandatory = WindowInsets.mandatorySystemGestures.asPaddingValues()
    val edgeFloor = with(density) { 24.dp.toPx() }
    val startEdge =
        with(density) {
                max(
                        gestures.calculateStartPadding(direction).toPx(),
                        mandatory.calculateStartPadding(direction).toPx(),
                    )
                    .toFloat()
            }
            .coerceAtLeast(edgeFloor)
    val endEdge =
        with(density) {
                max(
                        gestures.calculateEndPadding(direction).toPx(),
                        mandatory.calculateEndPadding(direction).toPx(),
                    )
                    .toFloat()
            }
            .coerceAtLeast(edgeFloor)
    val flingPx = with(density) { RootPageGesture.FLING_MIN.toPx() }
    val flingVelocity = with(density) { RootPageGesture.FLING_VELOCITY.toPx() }
    val rtl = direction == androidx.compose.ui.unit.LayoutDirection.Rtl

    return pointerInput(startEdge, endEdge, rtl, flingPx, flingVelocity) {
        // 18% of the actual window, never under 64dp: a deliberate drag, not a wobble.
        val commitPx = max(size.width * RootPageGesture.COMMIT_FRACTION, flingPx * 2.5f)
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!current.enabled || current.scrolling) return@awaitEachGesture
            if (
                RootPageGesture.inEdgeZone(
                    down.position.x,
                    size.width.toFloat(),
                    startEdge,
                    endEdge,
                )
            )
                return@awaitEachGesture
            var axis = RootSwipeAxis.None
            var last = down
            var abandoned = false
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val change = event.changes.fastFirstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    last = change
                    break
                }
                // Another handler (the grid, a pager) owns this gesture.
                if (change.isConsumed && axis != RootSwipeAxis.Horizontal) {
                    abandoned = true
                    break
                }
                val dx = change.position.x - down.position.x
                val dy = change.position.y - down.position.y
                if (axis == RootSwipeAxis.None) {
                    when (RootPageGesture.axis(dx, dy, viewConfiguration.touchSlop)) {
                        RootSwipeAxis.Horizontal -> axis = RootSwipeAxis.Horizontal
                        RootSwipeAxis.Vertical -> abandoned = true
                        RootSwipeAxis.None -> Unit
                    }
                    if (abandoned) break
                }
                if (axis == RootSwipeAxis.Horizontal) change.consume()
                tracker.addPosition(change.uptimeMillis, change.position)
                last = change
            }
            if (abandoned || axis != RootSwipeAxis.Horizontal) return@awaitEachGesture
            val dx = last.position.x - down.position.x
            val dy = last.position.y - down.position.y
            val velocity = tracker.calculateVelocity().x.takeIf { it.isFinite() } ?: 0f
            val target =
                RootPageGesture.target(
                    index = current.index,
                    dx = dx,
                    dy = dy,
                    velocityX = velocity,
                    rtl = rtl,
                    enabled = current.enabled,
                    scrolling = current.scrolling,
                    inEdgeZone = false,
                    commitPx = commitPx,
                    flingPx = flingPx,
                    flingVelocityPx = flingVelocity,
                )
            if (target != null) current.onSelect(target)
        }
    }
}
