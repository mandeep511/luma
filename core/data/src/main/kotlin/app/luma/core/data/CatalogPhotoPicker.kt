package app.luma.core.data

import app.luma.core.model.MediaId

/** App-owned selection over accessible catalog photos. Null means the task was cancelled. */
interface CatalogPhotoPicker {
    suspend fun pickPhotos(multiple: Boolean = false): List<MediaId>?
}
