package app.luma.feature.all

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.core.imageloading.LoadPriority
import app.luma.core.imageloading.PrefetchHandle
import app.luma.core.imageloading.ScrollPrediction
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.ThumbnailRequest
import app.luma.core.imageloading.ThumbnailResult
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.model.MediaKind
import app.luma.core.model.TimelineItem
import app.luma.core.model.TimelineLayout
import app.luma.designsystem.component.LumaDateHeader
import app.luma.designsystem.component.LumaMediaBadges
import app.luma.designsystem.component.LumaMediaTile
import app.luma.designsystem.component.LumaTileExpandButton
import app.luma.designsystem.component.LumaTileSelection
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.theme.LumaTheme
import kotlinx.coroutines.flow.collectLatest

/** Item kinds, as constants so `contentType` never allocates and cells are recycled per kind. */
internal object GridContentType {
    const val TITLE = 0
    const val HEADER = 1
    const val MEDIA = 2
}

/** Per-item behaviour shared by every cell: one instance per screen, not per item. */
@Stable
internal class CellActions(
    val window: TimelineWindow,
    val selection: SelectionState,
    val pipeline: ThumbnailPipeline,
    val onOpen: (TimelineItem) -> Unit,
    val onToggle: (TimelineItem) -> Unit,
    val photoLabel: String,
    val videoLabel: String,
    val onLongClick: (() -> Unit)? = null,
    /**
     * Opens a selected photo in the viewer with the selection control. Null hides the expand
     * affordance (photo-picker tasks, surfaces without a viewer).
     */
    val onExpand: ((TimelineItem) -> Unit)? = null,
    /** The one day sweep for this screen: every cell reads its own slice of its clock in draw. */
    val sweep: DaySweep = DaySweep(),
    /** Locked-folder pixels: memory-only in the pipeline, never the normal disk cache. */
    val secure: Boolean = false,
    var ghost: (Int) -> Boolean = { false },
)

/**
 * Per-cell retained state: the painter and a click callback bound to whatever item the cell shows.
 * Created once per item binding (`remember`), never per recomposition or per frame.
 */
private class CellBinding(private val actions: CellActions) {
    val painter = ThumbnailPainter()
    var item: TimelineItem? = null
    val onClick: () -> Unit = {
        item?.let { if (actions.selection.active) actions.onToggle(it) else actions.onOpen(it) }
    }
}

/**
 * The timeline grid: one title item, then for each day a full-width header and that day's cells.
 * Renderer-specific code is confined here so a RecyclerView/custom-View grid can replace it behind
 * the same window/layout model if benchmarks require (spec D1).
 *
 * Recomposition discipline:
 * - The item count, keys, spans and content types come from the immutable [TimelineLayout]; the
 *   lambdas are remembered per layout, so scrolling allocates none.
 * - A cell recomposes only when its block lands, its selection answer changes (per-cell derived
 *   state) or the cell size changes (density). Pixels arriving never recompose (painter state is
 *   read in draw).
 */
@Composable
internal fun TimelineGrid(
    layout: TimelineLayout,
    state: LazyGridState,
    columns: Int,
    cellPx: Int,
    actions: CellActions,
    labels: DateLabels,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    title: @Composable () -> Unit,
    ghost: (Int) -> Boolean = { false },
    /**
     * The one media id that draws as the viewer's shared-element hole. Passed as a value, not a
     * draw-only lambda: the tile node disables automatic draw invalidation, so reading the hole in
     * composition is what guarantees a cleared hole redraws its tile immediately.
     */
    hiddenMediaId: State<Long?>? = null,
    /**
     * The one media id a deliberate "Show in All" just landed on. Its cell composes a short accent
     * ring and every other cell ignores it; passed as [State] so changing it cannot recompose the
     * grid. Null (the ordinary case) costs one null check per composition.
     */
    revealMediaId: State<Long?>? = null,
    /** Takes or drops the whole day under a header; null on picker tasks and previews. */
    onToggleDay: ((dayIndex: Int) -> Unit)? = null,
    /**
     * System chrome above an edge-to-edge viewport (status bar); 0 when the grid sits below a bar.
     */
    startInset: Dp = 0.dp,
    /**
     * False where the date rail already owns the trailing edge (the library, Locked and a held
     * selection). The rail is the richer position indicator there; two vertical thumbs would be one
     * owner too many. The photo picker has no rail and keeps the quiet thumb.
     */
    showScrollIndicator: Boolean = true,
) {
    actions.ghost = ghost
    val key = remember(layout) { timelineKey(layout) }
    val span: LazyGridItemSpanScope.(Int) -> GridItemSpan =
        remember(layout) {
            { index -> if (layout.isHeader(index)) GridItemSpan(maxLineSpan) else GridItemSpan(1) }
        }
    val type =
        remember(layout) {
            { index: Int ->
                if (layout.isHeader(index)) GridContentType.HEADER else GridContentType.MEDIA
            }
        }
    val indicator =
        if (showScrollIndicator)
            Modifier.lumaScrollIndicator(
                state = state,
                // The grid runs edge-to-edge under the status bar and the floating dock; keep the
                // thumb out of both.
                insetStart = startInset + 12.dp,
                insetEnd = contentPadding.calculateBottomPadding().coerceAtLeast(12.dp),
            )
        else Modifier
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = state,
        modifier = modifier.then(indicator).testTag(ALL_GRID_TEST_TAG),
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(GUTTER),
        verticalArrangement = Arrangement.spacedBy(GUTTER),
    ) {
        item(
            key = TITLE_KEY,
            span = { GridItemSpan(maxLineSpan) },
            contentType = GridContentType.TITLE,
        ) {
            title()
        }
        if (layout.itemCount > 0) {
            items(count = layout.itemCount, key = key, span = span, contentType = type) { index ->
                if (layout.isHeader(index)) {
                    val dayIndex = layout.dayIndexAtItem(index)
                    DayHeader(dayIndex, layout, labels, actions.selection, onToggleDay)
                } else {
                    MediaCell(
                        layout.mediaOrdinalAt(index),
                        cellPx,
                        actions,
                        hiddenMediaId,
                        revealMediaId,
                    )
                }
            }
        }
    }
}

/**
 * A day header. Outside selection mode it is a label. While selecting it is the handle for its day:
 * tapping it takes or drops every photo under it, and only while it is held does it read as a count
 * with a bronze rule. The state it announces is the day's real answer, not an estimate.
 */
@Composable
private fun DayHeader(
    dayIndex: Int,
    layout: TimelineLayout,
    labels: DateLabels,
    selection: SelectionState,
    onToggleDay: ((Int) -> Unit)?,
) {
    val day = layout.day(dayIndex)
    val hold = selection.holdFor(day)
    val selectedCount =
        if (hold == null) 0
        else remember(hold) { derivedStateOf { selection.daySelected(hold) } }.value
    // A hold whose photos were all dropped by hand is not a handle any more: the header goes back
    // to a plain date instead of claiming a day of zero.
    val held = hold != null && selectedCount > 0
    val total = hold?.ids?.size ?: 0
    val tappable = onToggleDay != null && selection.active && !selection.allSelected
    // A long press is the cold-grid entry into the same scope: no photo has to be selected first.
    // Under inverted select-all the day cannot be expressed exactly, so the header stays a label.
    val longTappable = onToggleDay != null && !selection.allSelected
    val holdLabel =
        if (held)
            pluralStringResource(
                R.plurals.all_day_drop,
                total,
                total.toString(),
                labels.day(day),
            )
        else
            pluralStringResource(
                R.plurals.all_day_take,
                layout.count(dayIndex),
                layout.count(dayIndex).toString(),
                labels.day(day),
            )
    LumaDateHeader(
        date = labels.day(day),
        selectedCount = if (held) selectedCount else null,
        onClick = if (tappable) ({ onToggleDay(dayIndex) }) else null,
        onClickLabel = if (tappable) holdLabel else null,
        onLongPress = if (longTappable) ({ onToggleDay(dayIndex) }) else null,
        onLongPressLabel = if (longTappable) holdLabel else null,
        stateDescription =
            when {
                !held -> null
                selectedCount == total ->
                    stringResource(R.string.all_day_all_selected, total.toString())
                else ->
                    stringResource(
                        R.string.all_day_some_selected,
                        selectedCount.toString(),
                        total.toString(),
                    )
            },
        modifier = Modifier.testTag(dayHeaderTag(dayIndex)),
    )
}

/**
 * Test probe: counts cell compositions so tests can assert recomposition scope. One static null
 * check per composition in production.
 */
internal object GridProbe {
    @JvmField var onCellComposed: ((ordinal: Int) -> Unit)? = null
}

@Composable
private fun MediaCell(
    ordinal: Int,
    cellPx: Int,
    actions: CellActions,
    hiddenMediaId: State<Long?>?,
    revealMediaId: State<Long?>?,
) {
    GridProbe.onCellComposed?.invoke(ordinal)
    val item = actions.window.item(ordinal)
    val binding = remember { CellBinding(actions) }
    binding.item = item
    val id = item?.id?.value ?: 0L
    // Observe this cell's answer, not the shared id: opening a hole must not recompose every
    // visible cell. The changed cell still updates its draw node explicitly (no auto-invalidation).
    val isHidden by
        remember(id, hiddenMediaId) {
            derivedStateOf { id != 0L && hiddenMediaId?.value == id }
        }
    // Same per-cell shape as the hole: the reveal changes only the landed cell's answer, so one
    // photo recomposes for the ring and no other visible tile does.
    val isRevealed by
        remember(id, revealMediaId) {
            derivedStateOf { id != 0L && revealMediaId?.value == id }
        }
    val selection = actions.selection
    val selected by remember(id) { derivedStateOf { id != 0L && selection.isSelected(id) } }
    val tileSelection =
        when {
            !selection.active -> LumaTileSelection.None
            selected -> LumaTileSelection.Selected
            else -> LumaTileSelection.Unselected
        }
    val failure = binding.painter.failure
    val badges =
        if (item == null) LumaMediaBadges.None
        else
            LumaMediaBadges.of(
                video = item.kind == MediaKind.Video,
                durationSeconds = (item.durationMillis / 1000L).toInt(),
                unavailable =
                    failure == ThumbnailResult.Failed.Reason.AccessRevoked ||
                        failure == ThumbnailResult.Failed.Reason.SourceUnavailable,
            )
    val onExpand = actions.onExpand
    // The expand affordance is a second target inside the cell, present on **every** tile while
    // the grid is selecting. Dense grids shrink its target rather than dropping it, so a photo
    // never loses the one way to inspect it without toggling its ring.
    val expandable = onExpand != null && selection.active
    val expandSubdued = !selected
    val compactExpand = cellPx < with(LocalDensity.current) { EXPAND_MIN_CELL.toPx() }
    // One lambda per item binding and hole value, so a hole change makes the tile node redraw. The
    // node disables auto-invalidation; the value in the key is the explicit edge.
    val hidden = remember(id, isHidden) { { isHidden } }
    // The sweep's shared clock, read in draw. The lambda identity is stable for the life of the
    // cell, so it never invalidates a draw by itself; the state it reads does.
    val sweepSelection =
        remember(actions.sweep, ordinal) {
            { actions.sweep.valueFor(ordinal) }
        }
    Box(Modifier.fillMaxWidth()) {
        LumaMediaTile(
            painter = binding.painter,
            onClick = binding.onClick,
            onLongClick = actions.onLongClick,
            hidden = hidden,
            sweepSelection = sweepSelection,
            modifier =
                Modifier.graphicsLayer { alpha = if (actions.ghost(ordinal)) 0f else 1f }
                    .thumbnail(
                        pipeline = actions.pipeline,
                        painter = binding.painter,
                        mediaId = id,
                        revision = item?.revision ?: 0L,
                        rotationDegrees = 0,
                        uri = item?.uri.orEmpty(),
                        sizePx = cellPx,
                        secure = actions.secure,
                    ),
            selection = tileSelection,
            badges = badges,
            contentDescription =
                if (item == null) null
                else if (item.kind == MediaKind.Video) actions.videoLabel else actions.photoLabel,
        )
        if (item != null) {
            LumaTileExpandButton(
                visible = expandable,
                contentDescription = stringResource(R.string.all_open_in_viewer),
                onClick = { onExpand?.invoke(item) },
                compact = compactExpand,
                subdued = expandSubdued,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
            // A selected tile already wears its selection ring; the reveal halo would be a second
            // ring around it, so the selection state is the stronger cue and wins.
            if (isRevealed && tileSelection == LumaTileSelection.None) RevealHalo()
        }
    }
}

/**
 * Keys are stable for the lifetime of a layout snapshot: the media ordinal for cells and the day
 * for headers. A snapshot never shifts items (new rows wait for the next snapshot and every
 * relayout re-positions explicitly by media anchor), so positions are identities here. Media-id
 * keys would be worse: they are unknown until a block loads, so each cell's key would flip from a
 * placeholder to the id, and the grid would dispose and recompose every cell of every block as it
 * landed.
 */
private fun timelineKey(layout: TimelineLayout): (Int) -> Any = { index ->
    val ordinal = layout.mediaOrdinalAt(index)
    if (ordinal < 0) HEADER_KEY_BASE + layout.day(layout.dayIndexAtItem(index))
    else ordinal.toLong()
}

internal val GUTTER = 4.dp
internal val OUTER_INSET = 8.dp

/** Test handle: the day header at [dayIndex], found by `onNodeWithTag`. */
internal fun dayHeaderTag(dayIndex: Int): String = "day_header_$dayIndex"

/**
 * A cell at least this large carries the full 48dp expand target. Smaller cells still carry the
 * affordance — the control is never dropped — but its target shrinks to 36dp so it cannot swallow
 * the tile.
 */
internal val EXPAND_MIN_CELL = 96.dp
private const val TITLE_KEY = Long.MIN_VALUE
private const val HEADER_KEY_BASE = Long.MIN_VALUE / 2

/**
 * Warms what the user is about to see: keeps window blocks resident a little beyond the viewport
 * and asks the pipeline for a speed-dependent window of thumbnails in the scroll direction at
 * [LoadPriority.Prefetch]. Runs per row change (not per frame); every new window cancels the
 * previous one, so a fling never queues work for rows it already passed.
 */
@Composable
internal fun PrefetchEffect(
    grid: LazyGridState,
    window: TimelineWindow,
    pipeline: ThumbnailPipeline,
    columns: Int,
    cellPx: Int,
    secure: Boolean = false,
) {
    LaunchedEffect(grid, window, pipeline, columns, cellPx, secure) {
        if (cellPx <= 0) return@LaunchedEffect
        var handle: PrefetchHandle? = null
        val prediction = ScrollPrediction(columns, baseRows = 3)
        var last = grid.firstVisibleItemIndex
        try {
            snapshotFlow { window.layout to grid.firstVisibleItemIndex }
                .collectLatest { (layout, first) ->
                    val forward = first >= last
                    last = first
                    val visible = grid.layoutInfo.visibleItemsInfo
                    if (visible.isEmpty() || layout.mediaCount == 0) {
                        handle?.cancel()
                        handle = null
                        prediction.reset()
                        return@collectLatest
                    }
                    val edge =
                        (if (forward) visible.last().index else visible.first().index) -
                            AllViewModel.FIRST_TIMELINE_INDEX
                    val i = edge.coerceIn(0, layout.itemCount - 1)
                    val o =
                        layout.mediaOrdinalAt(i).let {
                            if (it >= 0) it else layout.mediaStart(layout.dayIndexAtItem(i))
                        }
                    val span = prediction.sample(first, forward)
                    val from = if (forward) o + 1 else (o - span).coerceAtLeast(0)
                    val to = if (forward) (o + span).coerceAtMost(layout.mediaCount - 1) else o - 1
                    if (to < from) {
                        handle?.cancel()
                        handle = null
                        return@collectLatest
                    }
                    window.ensureLoaded(from - TimelineWindow.BLOCK / 4, to + TimelineWindow.BLOCK / 4)
                    window.awaitLoaded(from, to)
                    if (window.layout !== layout) return@collectLatest
                    val requests = ArrayList<ThumbnailRequest>(to - from + 1)
                    for (slot in 0 until span) {
                        val offset = prediction.offset(slot)
                        val ordinal = if (forward) from + offset else to - offset
                        if (ordinal !in from..to) continue
                        val item = window.peek(ordinal) ?: continue
                        requests +=
                            ThumbnailRequest(
                                ThumbnailKey(item.id, item.revision, 0, secure = secure),
                                item.uri,
                                cellPx,
                                cellPx,
                                LoadPriority.Prefetch,
                            )
                    }
                    val old = handle
                    handle = pipeline.prefetch(requests)
                    old?.cancel()
                }
        } finally {
            handle?.cancel()
        }
    }
}
