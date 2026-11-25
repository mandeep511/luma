package app.luma.designsystem.gesture

import androidx.collection.MutableLongSet
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastAny
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.fastForEach
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The one owner of long-press + drag-to-select (and, for the All grid, pinch-to-density) on a lazy
 * photo grid. Every photo grid in the app uses this modifier, so the gesture cannot drift between
 * All, a folder, a person and Trash.
 *
 * It runs in [PointerEventPass.Initial], ahead of the grid's scrolling and the tiles' click
 * handling, but stays passive until it recognizes its own gesture: a quick tap still reaches the
 * tile, a drag beyond touch slop still scrolls. Only once a long press (or a second finger) is
 * recognized does it consume, so the tile never also registers a click and the grid never also
 * scrolls. Drag-select auto-scrolls near the top and bottom edges.
 *
 * A long press selects exactly the pressed item. Extending the range waits for a real drag past
 * touch slop, so a still finger (or a grid that re-lays out under it) cannot select neighbours.
 */
public fun Modifier.lumaGridGestures(
    state: LazyGridState,
    handler: LumaGridGestureHandler,
    enabled: Boolean = true,
    edgeAutoScroll: Boolean = true,
): Modifier =
    if (!enabled) this
    else
        pointerInput(state, handler, edgeAutoScroll) {
            val edge = 72.dp.toPx()
            val maxSpeed = 24.dp.toPx() // per frame at the very edge
            coroutineScope {
                awaitEachGesture {
                    val down =
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val slop = viewConfiguration.touchSlop
                    val deadline = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
                    var mode = 0 // 0 pending, 1 drag-select, 2 pinch
                    var now = down.uptimeMillis
                    while (mode == 0) {
                        val remaining = deadline - now
                        val event =
                            withTimeoutOrNull(remaining.coerceAtLeast(0)) {
                                awaitPointerEvent(PointerEventPass.Initial)
                            }
                        if (event == null) {
                            mode = 1
                            break
                        }
                        now = maxOf(now, event.changes.firstOrNull()?.uptimeMillis ?: now)
                        var pressed = 0
                        event.changes.fastForEach { if (it.pressed) pressed++ }
                        if (pressed >= 2) {
                            mode = 2
                            break
                        }
                        if (pressed == 0) return@awaitEachGesture // a tap: the tile handles it
                        val c =
                            event.changes.fastFirstOrNull { it.id == down.id }
                                ?: return@awaitEachGesture
                        if ((c.position - down.position).getDistance() > slop) {
                            return@awaitEachGesture // a scroll: the grid handles it
                        }
                    }
                    if (mode == 1) {
                        val index = lumaGridIndexAt(state, down.position)
                            ?: return@awaitEachGesture
                        if (!handler.onLongPress(index)) return@awaitEachGesture
                        down.consume()
                        var pointer = down.position
                        // A long press selects exactly the pressed item. Extending the range (and
                        // the edge auto-scroll that moves content under a still finger) waits for
                        // a real drag past touch slop: starting either on the press alone selected
                        // the rest of the row and the row below when the grid moved under the
                        // finger.
                        var dragging = false
                        var scroller: Job? = null
                        fun startScrolling() {
                            if (!edgeAutoScroll) return
                            scroller = launch {
                                while (isActive) {
                                    androidx.compose.runtime.withFrameNanos {}
                                    if (!dragging) continue
                                    val h = size.height
                                    val speed =
                                        when {
                                            pointer.y < edge -> -maxSpeed * (1f - pointer.y / edge)
                                            pointer.y > h - edge ->
                                                maxSpeed * (1f - (h - pointer.y) / edge)
                                            else -> 0f
                                        }
                                    if (speed != 0f) {
                                        state.dispatchRawDelta(
                                            speed.coerceIn(-maxSpeed, maxSpeed)
                                        )
                                        lumaGridIndexAt(state, pointer)
                                            ?.let { handler.onDragSelect(it) }
                                    }
                                }
                            }
                        }
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val c = event.changes.fastFirstOrNull { it.id == down.id }
                                if (c == null || !c.pressed) {
                                    event.changes.fastForEach(PointerInputChange::consume)
                                    break
                                }
                                pointer = c.position
                                event.changes.fastForEach(PointerInputChange::consume)
                                if (!dragging) {
                                    dragging =
                                        LumaGridDragArmed.armed(
                                            down.position.x,
                                            down.position.y,
                                            pointer.x,
                                            pointer.y,
                                            slop,
                                        )
                                    if (dragging) startScrolling()
                                }
                                if (dragging) {
                                    lumaGridIndexAt(state, pointer)
                                        ?.let { handler.onDragSelect(it) }
                                }
                            }
                        } finally {
                            scroller?.cancel()
                            handler.onDragSelectEnd()
                        }
                    } else {
                        var started = false
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (!event.changes.fastAny { it.pressed }) break
                                val zoom = event.calculateZoom()
                                val centroid = event.calculateCentroid(useCurrent = true)
                                if (!started) {
                                    started = true
                                    handler.onPinchStart(centroid)
                                }
                                if (zoom != 1f && abs(zoom - 1f) < 0.5f) {
                                    handler.onPinch(zoom, centroid)
                                }
                                event.changes.fastForEach(PointerInputChange::consume)
                            }
                        } finally {
                            if (started) handler.onPinchEnd()
                        }
                    }
                }
            }
        }

/**
 * Callbacks for the shared grid gesture. One instance per screen, remembered for the life of the
 * grid; update its fields in composition rather than recreating it, so a selection change during a
 * drag never restarts the pointer recognizer. Pages that do not pinch leave the pinch hooks alone.
 */
@Stable
public class LumaGridGestureHandler {
    /** Long press landed on grid [index]; return false when it is not a selectable cell. */
    public var onLongPress: (index: Int) -> Boolean = { false }

    /** Drag-select moved over grid [index] (the press index is the range anchor). */
    public var onDragSelect: (index: Int) -> Unit = {}

    public var onDragSelectEnd: () -> Unit = {}

    public var onPinchStart: (centroid: Offset) -> Unit = {}

    public var onPinch: (zoom: Float, centroid: Offset) -> Unit = { _, _ -> }

    public var onPinchEnd: () -> Unit = {}
}

/**
 * Range selection over a lazy grid, shared by All, folders, people and Trash. It remembers the
 * pressed index as the anchor and applies only the delta each move, so a drag across thousands of
 * items still touches each item once per crossing.
 *
 * The pressed item is toggled: dragging from an already-selected photo deselects the range.
 * Items returned to the range's previous extent are restored to their pre-drag state, so reversing
 * a drag leaves the selection exactly as it was before. Headers (`idAt` returns null) are not
 * selectable and do not move the range.
 *
 * Update the lambdas in composition; [begin]/[move]/[end] stay stable for the gesture.
 */
@Stable
public class LumaGridDragSelection {
    /** Stable media id at a grid index, or null for a header / not-yet-known cell. */
    public var idAt: (index: Int) -> Long? = { null }

    public var isSelected: (id: Long) -> Boolean = { false }

    public var setSelected: (id: Long, selected: Boolean) -> Unit = { _, _ -> }

    /** Called once when the anchor is pressed, before its toggle, to enter selection mode. */
    public var onBegin: (id: Long) -> Unit = {}

    /** Called after the last move, so a page can leave selection mode when the range emptied. */
    public var onEnd: () -> Unit = {}

    private var anchor = -1
    private var lo = -1
    private var hi = -1
    private var selecting = true
    private val touched = MutableLongSet()
    private val wasSelected = MutableLongSet()

    public fun begin(index: Int): Boolean {
        val id = idAt(index) ?: return false
        anchor = index
        lo = index
        hi = index
        selecting = !isSelected(id)
        touched.clear()
        wasSelected.clear()
        if (isSelected(id)) wasSelected.add(id)
        touched.add(id)
        onBegin(id)
        setSelected(id, selecting)
        return true
    }

    public fun move(index: Int) {
        if (anchor < 0) return
        val id = idAt(index) ?: return // over a header: keep the range where it was
        val newLo = minOf(anchor, index)
        val newHi = maxOf(anchor, index)
        // Only cross the indices that changed sides. Interpolating a whole range every frame made
        // a fast drag over a huge library do needless work and flash intermediate selections.
        if (newHi > hi) for (i in (hi + 1)..newHi) enter(i)
        if (newLo < lo) for (i in newLo until lo) enter(i)
        if (newHi < hi) for (i in (newHi + 1)..hi) leave(i)
        if (newLo > lo) for (i in lo until newLo) leave(i)
        lo = newLo
        hi = newHi
    }

    public fun end() {
        anchor = -1
        lo = -1
        hi = -1
        touched.clear()
        wasSelected.clear()
        onEnd()
    }

    private fun enter(index: Int) {
        if (index == anchor) return
        val id = idAt(index) ?: return
        if (touched.add(id) && isSelected(id)) wasSelected.add(id)
        setSelected(id, selecting)
    }

    private fun leave(index: Int) {
        val id = idAt(index) ?: return
        if (id !in touched) return
        setSelected(id, id in wasSelected)
    }
}

/**
 * The drag threshold for extending a long-press selection. A press alone never extends: only
 * movement past touch slop does, so a still finger (or the edge auto-scroll moving content under
 * it) cannot select neighbours.
 */
public object LumaGridDragArmed {
    public fun armed(
        downX: Float,
        downY: Float,
        x: Float,
        y: Float,
        slopPx: Float,
    ): Boolean {
        val dx = x - downX
        val dy = y - downY
        return dx * dx + dy * dy > slopPx * slopPx
    }
}

/** Grid index of the visible item under [position], or null (gutters, headers count as hits). */
public fun lumaGridIndexAt(state: LazyGridState, position: Offset): Int? {
    val items = state.layoutInfo.visibleItemsInfo
    var hit: LazyGridItemInfo? = null
    items.fastForEach {
        if (
            hit == null &&
                position.x >= it.offset.x &&
                position.x < it.offset.x + it.size.width &&
                position.y >= it.offset.y &&
                position.y < it.offset.y + it.size.height
        ) {
            hit = it
        }
    }
    return hit?.index
}
