package app.luma.core.data.library

import androidx.room3.withWriteTransaction
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.Outcome
import app.luma.core.data.api.FavoritesRepository
import app.luma.core.data.util.Clock
import app.luma.core.data.util.bindChunks
import app.luma.core.data.util.guarded
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.FavoriteEntity
import app.luma.core.model.Favorite
import app.luma.core.model.MediaId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Favorites in the catalog (never written to the file, no consent). The id set is the grid badge
 * source: one small table, so the set rebuild on change is O(favorites), never O(library).
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogFavoritesRepository(
    private val db: LumaDatabase,
    private val clock: Clock,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : FavoritesRepository {
    private val dao = db.libraryDao()

    override fun observeFavoriteIds(): Flow<Set<MediaId>> =
        dao.observeFavoriteIds()
            .map { ids ->
                val out = HashSet<MediaId>(ids.size * 2)
                for (id in ids) out += MediaId(id)
                out as Set<MediaId>
            }
            .distinctUntilChanged()
            .flowOn(io)

    override fun observeIsFavorite(id: MediaId): Flow<Boolean> =
        dao.observeIsFavorite(id.value).distinctUntilChanged()

    override suspend fun page(after: Favorite?, limit: Int): List<Favorite> =
        withContext(io) {
            dao.favoritesPage(
                    PageSql.favorites(after?.favoritedAtMillis, after?.mediaId?.value, limit)
                )
                .map {
                    Favorite(MediaId(it.mediaId), it.favoritedAtMillis)
                }
        }

    override suspend fun setFavorite(ids: List<MediaId>, favorite: Boolean): Outcome<Unit> =
        withContext(io) {
            guarded {
                val raw = ids.map { it.value }
                db.withWriteTransaction {
                    if (favorite) {
                        val now = clock.now()
                        dao.insertFavorites(raw.map { FavoriteEntity(it, now) })
                    } else {
                        for (chunk in raw.bindChunks()) dao.deleteFavorites(chunk)
                    }
                }
            }
        }
}
