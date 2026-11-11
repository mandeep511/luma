package app.luma.core.data.search

import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.api.ObjectCatalogRepository
import app.luma.core.database.LumaDatabase
import app.luma.core.model.MediaId
import app.luma.core.model.ObjectLabel
import app.luma.core.model.ThingSummary
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Object labels from `media_objects`. Reads join `media` and require the row's revision to equal the
 * file's, so the Things space and the viewer only ever show current detection results. The preview
 * list is a comma-joined id list from SQL and is parsed once per label emission.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogObjectCatalogRepository(
    db: LumaDatabase,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : ObjectCatalogRepository {
    private val dao = db.objectDao()

    override fun observeTopLabels(limit: Int): Flow<List<ThingSummary>> =
        dao.observeTopLabels(limit.coerceIn(1, MAX_LABELS))
            .map { rows ->
                rows.map { row ->
                    ThingSummary(
                        label = row.label,
                        classId = row.classId,
                        photoCount = row.photoCount,
                        previewMediaIds = previewIds(row.previews),
                    )
                }
            }
            .distinctUntilChanged()
            .flowOn(io)

    override fun observeLabels(mediaId: MediaId): Flow<List<ObjectLabel>> =
        dao.observeLabelsFor(mediaId.value)
            .map { rows ->
                rows.map { ObjectLabel(it.label, it.classId, it.count, it.bestScore) }
            }
            .distinctUntilChanged()
            .flowOn(io)

    private fun previewIds(joined: String?): List<MediaId> {
        if (joined.isNullOrBlank()) return emptyList()
        return joined
            .split(',')
            .asSequence()
            .mapNotNull { it.trim().toLongOrNull() }
            .filter { it > 0 }
            .distinct()
            .take(MAX_PREVIEWS)
            .map(::MediaId)
            .toList()
    }

    private companion object {
        const val MAX_LABELS = 200
        const val MAX_PREVIEWS = 2
    }
}
