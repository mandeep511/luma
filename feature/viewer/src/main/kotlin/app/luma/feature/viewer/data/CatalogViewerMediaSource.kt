package app.luma.feature.viewer.data

import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.LibrarySync
import app.luma.core.data.MediaRepository
import app.luma.core.data.ViewerNeighborsRepository
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.ViewerOrigin
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** Stateless origin delegate: separate viewer entries never overwrite each other's scope. */
@Inject
@ContributesBinding(AppScope::class)
class CatalogViewerMediaSource(
    private val neighbors: ViewerNeighborsRepository,
    private val media: MediaRepository,
    private val sync: LibrarySync,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : ViewerMediaSource {
    override suspend fun item(id: MediaId): MediaItem? = withContext(io) { media.item(id) }
    override val mutations: Flow<Unit> = sync.version.map { it.lastMutation }.distinctUntilChanged().drop(1).map { Unit }
    override suspend fun neighbours(id: MediaId, direction: ViewerDirection, count: Int): List<MediaItem> = neighbours(ViewerOrigin.All(), id, direction, count)
    override suspend fun neighbours(origin: ViewerOrigin, id: MediaId, direction: ViewerDirection, count: Int): List<MediaItem> = neighbors.neighbours(origin, id, direction == ViewerDirection.Before, count)
}
