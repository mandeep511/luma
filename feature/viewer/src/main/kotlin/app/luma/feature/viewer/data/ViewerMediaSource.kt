package app.luma.feature.viewer.data

import androidx.compose.runtime.Immutable
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem

/**
 * What the viewer pages through: an ordered collection (All timeline, a folder, search results)
 * read in bounded windows around the current photo. Implementations do I/O off the main thread.
 *
 * TODO-move: the real implementation adapts core/data (TimelineRepository + MediaRepository); it
 * belongs beside them. The viewer only depends on this interface.
 */
interface ViewerMediaSource {
    /** The item itself, or null when it is gone or no longer visible to Gallery. */
    suspend fun item(id: MediaId): MediaItem?

    /**
     * Up to [count] items strictly before (newer, [ViewerDirection.Before]) or after (older,
     * [ViewerDirection.After]) [id] in the collection order. Empty at the ends.
     */
    suspend fun neighbours(id: MediaId, direction: ViewerDirection, count: Int): List<MediaItem>
}

enum class ViewerDirection {
    Before,
    After,
}

/**
 * User actions with side effects outside the viewer. Favourite state is read back through
 * [isFavourite] so the bar reflects the catalog, not a local guess.
 */
interface ViewerActions {
    suspend fun isFavourite(id: MediaId): Boolean

    suspend fun setFavourite(id: MediaId, favourite: Boolean)
}

/** Facts shown by the top bar: the date as a person would say it and where it came from. */
@Immutable data class ViewerCaption(val title: String, val subtitle: String?)
