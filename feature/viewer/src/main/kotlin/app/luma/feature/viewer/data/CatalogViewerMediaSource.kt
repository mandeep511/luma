package app.luma.feature.viewer.data

import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.LibrarySync
import app.luma.core.data.MediaRepository
import app.luma.core.data.TimelineRepository
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaSort
import app.luma.core.model.TimelineLayout
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * The All timeline (Taken sort) as a viewer collection, over the existing catalog read models.
 *
 * TODO-move: core/data will expose a keyset `neighbours(id, before/after, count)` (agreed with the
 * All-grid owner); this adapter then becomes a one-line delegate.
 */
@Inject
@ContributesBinding(AppScope::class)
class CatalogViewerMediaSource(
    private val timeline: TimelineRepository,
    private val media: MediaRepository,
    private val sync: LibrarySync,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : ViewerMediaSource {
    @Volatile private var layout: TimelineLayout? = null

    override suspend fun item(id: MediaId): MediaItem? = withContext(io) { media.item(id) }

    override val mutations: Flow<Unit> =
        sync.version
            .map { it.lastMutation }
            .distinctUntilChanged()
            .drop(1)
            .map {
                // The cached layout described the old arrangement.
                layout = null
            }

    override suspend fun neighbours(
        id: MediaId,
        direction: ViewerDirection,
        count: Int,
    ): List<MediaItem> =
        withContext(io) {
            val anchor = timeline.anchorOf(id, SORT) ?: return@withContext emptyList()
            val l = layout ?: timeline.layout(SORT).also { layout = it }
            val ordinal = timeline.ordinalOf(l, anchor)
            val start: Int
            val n: Int
            when (direction) {
                ViewerDirection.Before -> {
                    start = (ordinal - count).coerceAtLeast(0)
                    n = ordinal - start
                }
                ViewerDirection.After -> {
                    start = ordinal + 1
                    n = count.coerceAtMost(l.mediaCount - ordinal - 1)
                }
            }
            if (n <= 0) return@withContext emptyList()
            val block = timeline.block(l, start, n, previous = null)
            if (!block.consistent) layout = null
            // TODO-move: one batched catalog read (MediaRepository.items(ids)) instead of a
            //  per-id lookup; 24 indexed point reads on IO are acceptable until then.
            block.items.mapNotNull { if (it.id == id) null else media.item(it.id) }
        }

    private companion object {
        val SORT = MediaSort.Taken
    }
}
