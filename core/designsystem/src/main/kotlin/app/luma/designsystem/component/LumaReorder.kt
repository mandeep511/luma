package app.luma.designsystem.component

import androidx.compose.animation.core.animate
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaMotion
import app.luma.designsystem.theme.LumaSprings
import app.luma.designsystem.theme.LumaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Drag-to-reorder for a short list (settings.md 2.4 "Providers"). The dragged row follows the
 * finger in its graphics layer (translation, 1.02 scale); each time it passes half a row the list
 * reorders through [onMove] and the offset compensates, so the row stays under the finger. Use it
 * with stable keys: in a `LazyColumn` give neighbours `Modifier.animateItem(placementSpec =
 * LumaLensDefaults.itemPlacement(motion))`, or use [LumaReorderList] for a plain column.
 *
 * Only [draggingKey] is composition state (it changes at drag start and end); the offset is read
 * in graphics layers only.
 */
@Stable
class LumaReorderState internal constructor(private val onMoveState: () -> (Int, Int) -> Unit) {
    /** Key of the row being dragged, or null. */
    var draggingKey: Any? by mutableStateOf(null)
        private set

    /** Dragged row offset from its slot (px). Read in graphics layers only. */
    var offset by mutableFloatStateOf(0f)
        private set

    private var index = -1
    private var rowHeight = 0f
    private var first = 0
    private var last = 0
    private var settleJob: Job? = null

    /**
     * Starts a drag of the row [key] at [index]; it can move within [first]..[last] (pinned rows
     * stay outside that range). [rowHeightPx] is measured in layout, once per gesture.
     */
    fun start(key: Any, index: Int, rowHeightPx: Float, first: Int, last: Int) {
        settleJob?.cancel()
        draggingKey = key
        this.index = index
        rowHeight = rowHeightPx
        this.first = first
        this.last = last
        offset = 0f
    }

    /** Follows the finger by [dy] px, reordering whenever the row passes half a neighbour. */
    fun drag(dy: Float) {
        if (draggingKey == null) return
        offset += dy
        val h = rowHeight
        if (h <= 0f) return
        val onMove = onMoveState()
        while (offset > h / 2f && index < last) {
            onMove(index, index + 1)
            index++
            offset -= h
        }
        while (offset < -h / 2f && index > first) {
            onMove(index, index - 1)
            index--
            offset += h
        }
    }

    /** Ends the drag: the row settles into its slot on [LumaSprings.carry]. */
    fun end(scope: CoroutineScope, motion: LumaMotion) {
        if (draggingKey == null) return
        settleJob?.cancel()
        settleJob =
            scope.launch {
                try {
                    animate(offset, 0f, 0f, motion.spatial(LumaSprings.carry)) { v, _ -> offset = v }
                } finally {
                    offset = 0f
                    draggingKey = null
                }
            }
    }

    /** Keyboard and TalkBack: moves [index] by one ([up] or down) within [first]..[last]. */
    fun moveBy(index: Int, up: Boolean, first: Int, last: Int): Boolean {
        val to = if (up) index - 1 else index + 1
        if (to < first || to > last) return false
        onMoveState()(index, to)
        return true
    }
}

/** Remembers a [LumaReorderState]; [onMove] (from, to) is always the latest lambda. */
@Composable
fun rememberLumaReorderState(onMove: (from: Int, to: Int) -> Unit): LumaReorderState {
    val current by rememberUpdatedState(onMove)
    return remember { LumaReorderState { current } }
}

/** Applies the dragged row's lift (translation and 1.02 scale, above its neighbours). */
fun Modifier.lumaReorderItem(state: LumaReorderState, key: Any): Modifier =
    zIndex(if (state.draggingKey == key) 1f else 0f).graphicsLayer {
        if (state.draggingKey == key) {
            translationY = state.offset
            scaleX = 1.02f
            scaleY = 1.02f
            shadowElevation = 6.dp.toPx()
        }
    }

/**
 * A provider-style reorder row (settings.md 2.4): 72dp, a 28dp numbered circle (the order of
 * trying), the name with an optional tag ("not encrypted"), a status line with a shape-coded
 * [dot], and a 48dp drag handle. Pinned rows ([movable] false, "This phone") show no handle.
 * Keyboard: the handle takes Up and Down. TalkBack: custom actions "Move up" and "Move down".
 *
 * @param index this row's position in the list; [first]..[last] is the movable range.
 */
@Composable
fun LumaReorderRow(
    position: Int,
    title: String,
    status: String,
    dot: LumaStatusDot,
    state: LumaReorderState,
    key: Any,
    index: Int,
    first: Int,
    last: Int,
    modifier: Modifier = Modifier,
    tag: String? = null,
    movable: Boolean = true,
    onClick: (() -> Unit)? = null,
    moveUpLabel: String = "Move up",
    moveDownLabel: String = "Move down",
    handleDescription: String = "Reorder $title",
) {
    val colors = LumaTheme.colors
    val motion = LumaTheme.motion
    val scope = rememberCoroutineScope()
    val height = remember { FloatArray(1) }
    val currentIndex by rememberUpdatedState(index)
    val actions =
        remember(movable, index, first, last, moveUpLabel, moveDownLabel) {
            if (!movable) emptyList()
            else
                buildList {
                    if (index > first)
                        add(
                            CustomAccessibilityAction(moveUpLabel) {
                                state.moveBy(currentIndex, up = true, first, last)
                            }
                        )
                    if (index < last)
                        add(
                            CustomAccessibilityAction(moveDownLabel) {
                                state.moveBy(currentIndex, up = false, first, last)
                            }
                        )
                }
        }
    LumaListRow(
        title = if (tag != null) "$title · $tag" else title,
        supporting = status,
        modifier =
            modifier
                .lumaReorderItem(state, key)
                .onSizeChanged { height[0] = it.height.toFloat() }
                .semantics { customActions = actions },
        onClick = onClick,
        leading = { OrderBadge(position) },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LumaStatusDotMark(dot)
                if (movable) {
                    Spacer(Modifier.width(4.dp))
                    Box(
                        Modifier.size(LumaTheme.layout.minTouchTarget)
                            .semantics { contentDescription = handleDescription }
                            .focusable()
                            .onKeyEvent { e ->
                                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                                when (e.key) {
                                    Key.DirectionUp -> state.moveBy(currentIndex, true, first, last)
                                    Key.DirectionDown ->
                                        state.moveBy(currentIndex, false, first, last)
                                    else -> false
                                }
                            }
                            .pointerInput(key) {
                                detectDragGestures(
                                    onDragStart = {
                                        state.start(key, currentIndex, height[0], first, last)
                                    },
                                    onDragEnd = { state.end(scope, motion) },
                                    onDragCancel = { state.end(scope, motion) },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        state.drag(amount.y)
                                    },
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        LumaIcon(
                            LumaIcons.DragHandle,
                            contentDescription = null,
                            tint = colors.contentSecondary,
                        )
                    }
                }
            }
        },
    )
}

/** 28dp numbered circle: a real sequence (the order providers are tried in). */
@Composable
private fun OrderBadge(position: Int) {
    val ring = LumaTheme.colors.outline
    Box(
        Modifier.size(28.dp).drawWithCache {
            val stroke = Stroke(1.dp.toPx())
            val r = size.minDimension / 2f - stroke.width / 2f
            onDrawBehind { drawCircle(ring, r, style = stroke) }
        },
        contentAlignment = Alignment.Center,
    ) {
        LumaText("$position", style = LumaTheme.typography.controlSmall, maxLines = 1)
    }
}

/**
 * Convenience for a non-lazy list: each row keyed by [key] and lifted while dragged. Rows reorder
 * through the state's `onMove`; neighbours jump into place (use a lazy list with `animateItem` for
 * gliding neighbours).
 */
@Composable
fun <T> LumaReorderList(
    items: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    row: @Composable (item: T, index: Int) -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        items.forEachIndexed { i, item -> key(key(item)) { row(item, i) } }
    }
}
