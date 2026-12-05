package app.luma.feature.folders

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.core.imageloading.LoadPriority
import app.luma.core.imageloading.ViewportPrefetch
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.ThumbnailRequest
import app.luma.core.imageloading.ThumbnailResult
import app.luma.core.imageloading.compose.ThumbnailPainter
import app.luma.core.imageloading.compose.thumbnail
import app.luma.core.model.MediaKind
import app.luma.core.model.TimelineItem
import app.luma.designsystem.component.LumaMediaBadges
import app.luma.designsystem.component.LumaMediaTile
import app.luma.designsystem.component.LumaTileExpandButton
import app.luma.designsystem.component.LumaTileSelection
import app.luma.designsystem.component.LumaTileState
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.gesture.LumaGridDragSelection
import app.luma.designsystem.gesture.LumaGridGestureHandler
import app.luma.designsystem.gesture.lumaGridGestures
import kotlinx.coroutines.flow.distinctUntilChanged

/** Test tag for Macrobenchmark and UI tests (the folder detail grid). */
public const val FOLDER_GRID_TEST_TAG: String = "folder_grid"

private const val T_MEDIA = 0
private const val T_FOOTER = 1
private const val K_FOOTER = -1L
private const val LOAD_AHEAD_ROWS = 6

/**
 * Grid geometry for a width: 3 columns on phones, more on larger windows (adaptive-layouts 4.1).
 */
@Stable
internal class GridGeometry(val columns: Int, val inset: Dp, val gutter: Dp) {
    companion object {
        fun forWidthDp(widthDp: Float): GridGeometry =
            if (widthDp < 600f) GridGeometry(3, 8.dp, 4.dp)
            else GridGeometry(((widthDp - 48f) / 140f).toInt().coerceAtLeast(4), 24.dp, 6.dp)
    }
}

/** Per-cell behaviour shared by every cell: one instance per screen, not per item. */
@Stable
internal class CellActions(
    val selection: SelectionState,
    val pipeline: ThumbnailPipeline,
    val onOpen: (TimelineItem) -> Unit,
    val onToggle: (TimelineItem) -> Unit,
    val onStartSelect: (TimelineItem) -> Unit,
    val photoLabel: String,
    val videoLabel: String,
    /** [LumaTileState.Normal], or the ghost state while the source is detached. */
    val tileState: LumaTileState,
    val stateDescription: String?,
)

private class CellBinding(private val actions: CellActions) {
    val painter = ThumbnailPainter()
    var item: TimelineItem? = null
    val onClick: () -> Unit = {
        item?.let { if (actions.selection.active) actions.onToggle(it) else actions.onOpen(it) }
    }
    // Long press belongs to the grid's shared gesture. The tile's combinedClickable must not
    // also fire: whichever runs second would toggle the anchor straight back off.
}

private val ItemKey: (TimelineItem) -> Any = { it.id.value }
private val ItemType: (TimelineItem) -> Any? = { T_MEDIA }

/**
 * The flat media grid for one folder or collection. Keys are media ids (known as soon as a page
 * lands, unlike the timeline's ordinals), so a reload never re-anchors the grid and a trashed item
 * leaves without moving its neighbours' identity.
 *
 * Recomposition discipline mirrors All's grid: cell lambdas are per screen, a cell recomposes only
 * when its item changes or its own selection answer flips, and pixels arriving never recompose (the
 * painter is read in draw).
 */
@Composable
internal fun MediaGrid(
    items: GridItems,
    state: LazyGridState,
    geometry: GridGeometry,
    cellPx: Int,
    actions: CellActions,
    contentPadding: PaddingValues,
    onNearEnd: () -> Unit,
    modifier: Modifier = Modifier,
    /** The viewer's shared-element hole: one tile draws nothing while its photo is in flight. */
    hiddenMediaId: State<Long?>? = null,
    /**
     * The folder's real media count, when the header already knows it. Passing it keeps the thumb
     * mapped to the whole folder instead of the loaded pages, so a 256-item append no longer pulls
     * the thumb toward the start of the track.
     */
    expectedItemCount: Int? = null,
) {
    // Long-press + drag-to-select, the same gesture as All. The lambdas are refreshed every
    // composition; the handler itself is remembered so a selection change cannot restart the
    // pointer recognizer mid-drag.
    val drag = remember { LumaGridDragSelection() }
    drag.idAt = { index -> items.items.getOrNull(index)?.id?.value }
    drag.isSelected = actions.selection::isSelected
    drag.setSelected = actions.selection::set
    drag.onBegin = { id ->
        items.items.firstOrNull { it.id.value == id }?.let(actions.onStartSelect)
    }
    drag.onEnd = { if (actions.selection.count == 0) actions.selection.clear() }
    val gesture = remember { LumaGridGestureHandler() }
    gesture.onLongPress = { index -> drag.begin(index) }
    gesture.onDragSelect = { index -> drag.move(index) }
    gesture.onDragSelectEnd = { drag.end() }
    LazyVerticalGrid(
        columns = GridCells.Fixed(geometry.columns),
        state = state,
        modifier =
            modifier
                .lumaScrollIndicator(
                    state = state,
                    insetEnd = contentPadding.calculateBottomPadding().coerceAtLeast(12.dp),
                    expectedItemCount = expectedItemCount,
                )
                .lumaGridGestures(state, gesture)
                .testTag(FOLDER_GRID_TEST_TAG),
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(geometry.gutter),
        verticalArrangement = Arrangement.spacedBy(geometry.gutter),
    ) {
        items(items = items.items, key = ItemKey, contentType = ItemType) { item ->
            MediaCell(item, cellPx, actions, hiddenMediaId)
        }
        if (!items.endReached) {
            item(key = K_FOOTER, span = { GridItemSpan(maxLineSpan) }, contentType = T_FOOTER) {
                Spacer(Modifier.height(48.dp))
            }
        }
    }
    PagingEffect(state, items, geometry.columns, onNearEnd)
    PrefetchEffect(state, items, geometry.columns, cellPx, actions.pipeline)
}

@Composable
private fun MediaCell(
    item: TimelineItem,
    cellPx: Int,
    actions: CellActions,
    hiddenMediaId: State<Long?>?,
) {
    val binding = remember { CellBinding(actions) }
    binding.item = item
    val id = item.id.value
    // Observe this cell's own answer, not the shared id: opening a hole must not recompose every
    // visible cell. The tile node reads the lambda in draw; the keyed value is the explicit edge.
    val isHidden by
        remember(id, hiddenMediaId) { derivedStateOf { hiddenMediaId?.value == id } }
    val hidden = remember(id, isHidden) { { isHidden } }
    val selection = actions.selection
    val selected by remember(id) { derivedStateOf { selection.isSelected(id) } }
    val tileSelection =
        when {
            !selection.active -> LumaTileSelection.None
            selected -> LumaTileSelection.Selected
            else -> LumaTileSelection.Unselected
        }
    val failure = binding.painter.failure
    val badges =
        LumaMediaBadges.of(
            video = item.kind == MediaKind.Video,
            durationSeconds = (item.durationMillis / 1000L).toInt(),
            unavailable =
                failure == ThumbnailResult.Failed.Reason.AccessRevoked ||
                    failure == ThumbnailResult.Failed.Reason.SourceUnavailable,
        )
    val expandable = selection.active && cellPx > 0
    val compact = cellPx < with(LocalDensity.current) { 96.dp.toPx() }
    Box(Modifier.fillMaxWidth()) {
        LumaMediaTile(
            painter = binding.painter,
            onClick = binding.onClick,
            hidden = hidden,
            modifier =
                Modifier.thumbnail(
                    pipeline = actions.pipeline,
                    painter = binding.painter,
                    mediaId = id,
                    revision = item.revision,
                    rotationDegrees = 0,
                    uri = item.uri,
                    sizePx = cellPx,
                ),
            selection = tileSelection,
            badges = badges,
            contentDescription =
                if (item.kind == MediaKind.Video) actions.videoLabel else actions.photoLabel,
            state = actions.tileState,
            stateDescription = actions.stateDescription,
        )
        LumaTileExpandButton(
            visible = expandable,
            contentDescription = stringResource(R.string.folders_open_in_viewer),
            onClick = { actions.onOpen(item) },
            compact = compact,
            subdued = !selected,
            modifier = Modifier.align(Alignment.BottomEnd),
        )
    }
}

/** Asks for the next page when the viewport is within [LOAD_AHEAD_ROWS] rows of the loaded end. */
@Composable
private fun PagingEffect(
    state: LazyGridState,
    items: GridItems,
    columns: Int,
    onNearEnd: () -> Unit,
) {
    LaunchedEffect(state, columns, items.items.size, items.endReached) {
        if (items.endReached) return@LaunchedEffect
        snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { last ->
                if (last >= items.items.size - LOAD_AHEAD_ROWS * columns) onNearEnd()
            }
    }
}

/** Warms the next rows in the scroll direction at Prefetch priority; cancels the previous batch. */
@Composable
private fun PrefetchEffect(
    state: LazyGridState,
    items: GridItems,
    columns: Int,
    cellPx: Int,
    pipeline: ThumbnailPipeline,
) {
    LaunchedEffect(state, items, columns, cellPx, pipeline) {
        if (cellPx <= 0) return@LaunchedEffect
        val prefetch = ViewportPrefetch(pipeline, columns) { index ->
            items.items.getOrNull(index)?.let { item ->
                ThumbnailRequest(
                    ThumbnailKey(item.id, item.revision, 0),
                    item.uri,
                    cellPx,
                    cellPx,
                    LoadPriority.Prefetch,
                )
            }
        }
        try {
            snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
                .distinctUntilChanged()
                .collect { last ->
                    prefetch.update(state.firstVisibleItemIndex, last, items.items.size)
                }
        } finally {
            prefetch.cancel()
        }
    }
}
