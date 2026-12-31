package app.luma.core.imageloading

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

data class GridViewport(val first: Int, val last: Int, val count: Int)

/** Reuse layoutInfo on pixel-only changes. Allocate and notify only on an edge change. */
fun LazyGridState.viewportChanges(): Flow<GridViewport> = flow {
    var previous: GridViewport? = null
    snapshotFlow { layoutInfo }.collect { info ->
        val visible = info.visibleItemsInfo
        val first = visible.firstOrNull()?.index ?: -1
        val last = visible.lastOrNull()?.index ?: -1
        val count = info.totalItemsCount
        val old = previous
        if (old == null || first != old.first || last != old.last || count != old.count) {
            val next = GridViewport(first, last, count)
            previous = next
            emit(next)
        }
    }
}

/**
 * Observe both viewport edges. The leading row can change while the trailing row stays
 * fixed (headers, reverse travel). Keep pixel offsets out of the emitted value.
 * Call from a data- and size-keyed LaunchedEffect. Indices include full-span items.
 */
suspend fun LazyGridState.prefetchThumbnails(
    pipeline: ThumbnailPipeline,
    columns: Int,
    requestAt: (Int) -> ThumbnailRequest?,
) {
    val window = ViewportPrefetch(pipeline, columns, requestAt)
    try {
        viewportChanges().collect { window.update(it.first, it.last, it.count) }
    } finally {
        window.cancel()
    }
}

/** A single-column cover list uses the same bounded window and cancellation as a grid. */
suspend fun LazyListState.prefetchThumbnails(
    pipeline: ThumbnailPipeline,
    requestAt: (Int) -> ThumbnailRequest?,
) {
    val window = ViewportPrefetch(pipeline, 1, requestAt)
    try {
        snapshotFlow { layoutInfo }.collect { info ->
            val visible = info.visibleItemsInfo
            window.update(
                visible.firstOrNull()?.index ?: -1,
                visible.lastOrNull()?.index ?: -1,
                info.totalItemsCount,
            )
        }
    } finally {
        window.cancel()
    }
}
