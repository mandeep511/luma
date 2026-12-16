package app.luma.core.data.library

import app.luma.core.data.api.ShareFacts
import app.luma.core.data.api.ShareFactsRepository
import app.luma.core.database.dao.MediaDao
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.data.toModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject

@Inject
@ContributesBinding(AppScope::class)
class CatalogShareFactsRepository(private val dao: MediaDao) : ShareFactsRepository {
    override suspend fun facts(ids: List<MediaId>): ShareFacts {
        if (ids.isEmpty()) return ShareFacts(0, 0, 0, 0)
        var bytes = 0L
        var count = 0
        var withLocation = 0
        var unknown = 0
        val previews = ArrayList<MediaItem>(5)
        for (chunk in ids.asSequence().map { it.value }.distinct().chunked(900)) {
            val items = dao.byIds(chunk)
            count += items.size
            for (item in items) bytes += item.sizeBytes
            if (previews.size < 5) {
                val rows = items.associateBy { it.id }
                for (id in chunk) {
                    val row = rows[id] ?: continue
                    previews.add(row.toModel())
                    if (previews.size == 5) break
                }
            }
            withLocation += dao.countWithLocation(chunk)
            unknown += dao.countWithUnreadLocation(chunk)
        }
        return ShareFacts(count, bytes, withLocation, unknown, previews)
    }

    override suspend fun items(ids: List<MediaId>): List<MediaItem> =
        dao.byIds(ids.map { it.value }).associateBy { it.id }.let { rows ->
            ids.mapNotNull { rows[it.value]?.toModel() }
        }
}
