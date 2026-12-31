package app.luma.feature.people.ui

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.luma.core.imageloading.viewportChanges
import app.luma.feature.people.data.FaceImageLoader
import app.luma.feature.people.model.PersonCard
import kotlinx.coroutines.flow.collectLatest

/** One row, sequentially. Leave the other face decoder permits for visible cells. */
@Composable
internal fun PrefetchFaceCovers(
    grid: LazyGridState,
    cards: List<PersonCard>,
    headers: Int,
    images: FaceImageLoader,
    sizePx: Int,
    columns: Int,
) {
    LaunchedEffect(grid, cards, headers, images, sizePx, columns) {
        if (sizePx <= 0) return@LaunchedEffect
        var previous = -1
        var forward = true
        grid.viewportChanges().collectLatest { viewport ->
            if (viewport.first < 0) return@collectLatest
            if (viewport.first != previous) forward = viewport.first > previous
            previous = viewport.first
            val edge = (if (forward) viewport.last else viewport.first) - headers
            for (distance in 1..columns) {
                val index = if (forward) edge + distance else edge - distance
                val ref = cards.getOrNull(index)?.cover ?: continue
                val key = FaceImageLoader.keyFor(ref, sizePx)
                if (images.peekFace(key) == null) images.face(ref, key)
            }
        }
    }
}
