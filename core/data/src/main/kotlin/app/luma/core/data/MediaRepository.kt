package app.luma.core.data

import app.luma.core.model.Folder
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaSort
import kotlinx.coroutines.flow.Flow

/** Position after the last item already shown, for keyset paging. */
data class MediaCursor(val sortKeyMillis: Long, val id: Long)

data class MediaPage(val items: List<MediaItem>, val next: MediaCursor?)

interface MediaRepository {
    fun observeCount(): Flow<Int>

    /** Newest first. [after] = null starts at the top. Reads the catalog only, never sources. */
    suspend fun page(sort: MediaSort, after: MediaCursor?, limit: Int): MediaPage
}

interface FolderRepository {
    /** Cached summaries; never triggers a storage walk. */
    fun observeFolders(): Flow<List<Folder>>
}
