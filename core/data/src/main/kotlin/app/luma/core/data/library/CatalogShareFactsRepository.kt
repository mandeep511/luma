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
        val raw = ids.map { it.value }
        val items = dao.byIds(raw)
        var bytes = 0L
        for (item in items) bytes += item.sizeBytes
        var withLocation = 0
        var unknown = 0
        for (chunk in raw.chunked(900)) {
            withLocation += dao.countWithLocation(chunk)
            unknown += dao.countWithUnreadLocation(chunk)
        }
        return ShareFacts(
            count = if (items.size > ids.size) ids.size else items.size,
            bytes = bytes,
            withLocation = withLocation,
            locationUnknown = unknown,
        )
    }

    override suspend fun items(ids: List<MediaId>): List<MediaItem> =
        dao.byIds(ids.map { it.value }).associateBy { it.id }.let { rows ->
            ids.mapNotNull { rows[it.value]?.toModel() }
        }
}
