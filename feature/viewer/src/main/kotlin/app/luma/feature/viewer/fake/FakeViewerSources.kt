package app.luma.feature.viewer.fake

import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.feature.viewer.data.ViewerActions
import app.luma.feature.viewer.data.ViewerDirection
import app.luma.feature.viewer.data.ViewerMediaSource

/** An in-memory collection in [items] order (newest first), for previews and tests. */
class FakeViewerMediaSource(private val items: List<MediaItem> = SampleMedia.library) :
    ViewerMediaSource {
    override suspend fun item(id: MediaId): MediaItem? = items.firstOrNull { it.id == id }

    override suspend fun neighbours(
        id: MediaId,
        direction: ViewerDirection,
        count: Int,
    ): List<MediaItem> {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return emptyList()
        return when (direction) {
            ViewerDirection.Before -> items.subList((i - count).coerceAtLeast(0), i)
            ViewerDirection.After -> items.subList(i + 1, (i + 1 + count).coerceAtMost(items.size))
        }
    }
}

class FakeViewerActions(initial: Set<Long> = emptySet()) : ViewerActions {
    private val favourites = initial.toMutableSet()

    override suspend fun isFavourite(id: MediaId): Boolean = id.value in favourites

    override suspend fun setFavourite(id: MediaId, favourite: Boolean) {
        if (favourite) favourites.add(id.value) else favourites.remove(id.value)
    }
}
