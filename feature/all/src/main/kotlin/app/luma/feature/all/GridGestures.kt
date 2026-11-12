package app.luma.feature.all

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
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

/** Callbacks for the grid's own gestures. All run on the main thread, in the input phase. */
internal interface GridGestureHandler {
    /** Long press landed on grid [index]; returns false when it is not a media cell. */
    fun onLongPress(index: Int): Boolean

    /** Drag-select moved over grid [index] (the press index is the range anchor). */
    fun onDragSelect(index: Int)

    fun onDragSelectEnd()

    fun onPinchStart(centroid: Offset)

    fun onPinch(zoom: Float, centroid: Offset)

    fun onPinchEnd()
}

/**
 * Long-press + drag-to-select and pinch-to-density for the timeline grid.
 *
 * Runs in the [PointerEventPass.Initial] pass, ahead of the grid's scrolling and the tiles' click
 * handling, but stays passive until it recognizes its own gesture: a quick tap still reaches the
 * tile, a drag beyond touch slop still scrolls. Only once a long press (or a second finger) is
 * recognized does it consume, so the tile never also registers a click and the grid never also
 * scrolls. Drag-select auto-scrolls near the top and bottom edges.
 */
internal fun Modifier.gridGestures(
    state: LazyGridState,
    handler: GridGestureHandler,
    edgeAutoScroll: Boolean = true,
): Modifier =
    pointerInput(state, handler) {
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
                    val index = hitTest(state, down.position) ?: return@awaitEachGesture
                    if (!handler.onLongPress(index)) return@awaitEachGesture
                    down.consume()
                    var pointer = down.position
                    // A long press selects exactly the pressed item. Extending the range (and the
                    // edge auto-scroll that moves content under a still finger) waits for a real
                    // drag past touch slop: starting either on the press alone selected the rest of
                    // the row and the row below, because the grid scrolled under the finger.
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
                                    state.dispatchRawDelta(speed.coerceIn(-maxSpeed, maxSpeed))
                                    hitTest(state, pointer)?.let(handler::onDragSelect)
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
                                    GridDragSelect.armed(
                                        down.position.x,
                                        down.position.y,
                                        pointer.x,
                                        pointer.y,
                                        slop,
                                    )
                                if (dragging) startScrolling()
                            }
                            if (dragging) hitTest(state, pointer)?.let(handler::onDragSelect)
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
                            if (zoom != 1f && abs(zoom - 1f) < 0.5f) handler.onPinch(zoom, centroid)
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
 * The drag threshold for extending a long-press selection. A press alone never extends: only
 * movement past touch slop does, so a still finger (or the edge auto-scroll moving content under
 * it) cannot select neighbours.
 */
internal object GridDragSelect {
    fun armed(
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
internal fun hitTest(state: LazyGridState, position: Offset): Int? {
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
