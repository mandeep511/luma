package app.luma.core.data

import app.luma.core.database.dao.MediaDao
import app.luma.core.model.MediaId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject

/** Rechecks explicitly chosen catalog identities against current photo visibility. */
fun interface CatalogPhotoSelectionValidator {
    suspend fun validPhotos(ids: List<MediaId>): List<MediaId>
}

@Inject
@ContributesBinding(AppScope::class)
class VisibleCatalogPhotoSelectionValidator(private val media: MediaDao) :
    CatalogPhotoSelectionValidator {
    override suspend fun validPhotos(ids: List<MediaId>): List<MediaId> {
        val chosen = ids.distinct()
        val visible = HashSet<Long>(chosen.size)
        // Keep each query below SQLite's bind limit; never scan or materialize the library.
        chosen.chunked(900).forEach { batch ->
            media.visibleRows(batch.map { it.value }).forEach { row ->
                if (row.kind == 0) visible.add(row.id)
            }
        }
        return chosen.filter { it.value in visible }
    }
}
