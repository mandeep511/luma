package app.luma.feature.folders

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.core.imageloading.LoadPriority
import app.luma.core.imageloading.PrefetchHandle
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
import app.luma.designsystem.component.LumaTileSelection
import app.luma.designsystem.component.LumaTileState
import app.luma.designsystem.component.lumaScrollIndicator
import kotlinx.coroutines.flow.distinctUntilChanged

/** Test tag for Macrobenchmark and UI tests (the folder detail grid). */
public const val FOLDER_GRID_TEST_TAG: String = "folder_grid"

private const val T_MEDIA = 0
private const val T_FOOTER = 1
private const val K_FOOTER = -1L
private const val PREFETCH_ROWS = 3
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
    val onLongClick: () -> Unit = {
        item?.let {
            if (actions.selection.active) actions.onToggle(it) else actions.onStartSelect(it)
        }
    }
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
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(geometry.columns),
        state = state,
        modifier =
            modifier
                .lumaScrollIndicator(
                    state = state,
                    insetEnd = contentPadding.calculateBottomPadding().coerceAtLeast(12.dp),
                )
                .testTag(FOLDER_GRID_TEST_TAG),
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(geometry.gutter),
        verticalArrangement = Arrangement.spacedBy(geometry.gutter),
    ) {
        items(items = items.items, key = ItemKey, contentType = ItemType) { item ->
            MediaCell(item, cellPx, actions)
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
private fun MediaCell(item: TimelineItem, cellPx: Int, actions: CellActions) {
    val binding = remember { CellBinding(actions) }
    binding.item = item
    val id = item.id.value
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
    LumaMediaTile(
        painter = binding.painter,
        onClick = binding.onClick,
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
        onLongClick = binding.onLongClick,
        state = actions.tileState,
        stateDescription = actions.stateDescription,
    )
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
        var handle: PrefetchHandle? = null
        try {
            snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
                .distinctUntilChanged()
                .collect { last ->
                    if (last < 0) return@collect
                    val list = items.items
                    val from = last + 1
                    val to = minOf(list.size - 1, last + PREFETCH_ROWS * columns)
                    if (to < from) return@collect
                    val requests = ArrayList<ThumbnailRequest>(to - from + 1)
                    for (i in from..to) {
                        val m = list[i]
                        requests +=
                            ThumbnailRequest(
                                ThumbnailKey(m.id, m.revision, 0),
                                m.uri,
                                cellPx,
                                cellPx,
                                LoadPriority.Prefetch,
                            )
                    }
                    handle?.cancel()
                    handle = pipeline.prefetch(requests)
                }
        } finally {
            handle?.cancel()
        }
    }
}
