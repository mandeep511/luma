package app.luma.feature.viewer.data

import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.ViewerOrigin
import kotlinx.coroutines.flow.Flow

/**
 * What the viewer pages through: an ordered collection (All timeline today; a folder, a person or
 * search results once core/data exposes bidirectional keyset paging for them), read in bounded
 * windows around the current photo. Implementations do I/O off the main thread.
 */
interface ViewerMediaSource {
    /** The item itself, or null when it is gone or no longer visible to Gallery. */
    suspend fun item(id: MediaId): MediaItem?

    /**
     * Up to [count] items strictly before (newer, [ViewerDirection.Before]) or after (older,
     * [ViewerDirection.After]) [id] in the collection order. Empty at the ends.
     */
    suspend fun neighbours(id: MediaId, direction: ViewerDirection, count: Int): List<MediaItem>

    suspend fun neighbours(origin: ViewerOrigin, id: MediaId, direction: ViewerDirection, count: Int): List<MediaItem> =
        if (origin == ViewerOrigin.Single || origin is ViewerOrigin.Person) emptyList()
        else neighbours(id, direction, count)

    /**
     * Emits once after committed catalog changes that updated, re-dated, hid or removed rows (not
     * for pure inserts). The viewer then re-reads the photo on screen: gone means it moves to the
     * neighbour, changed means it refreshes in place. Cold; no initial emission.
     */
    val mutations: Flow<Unit>
}

enum class ViewerDirection {
    Before,
    After,
}
