package app.luma.feature.viewer.data

import app.luma.core.model.MediaId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.ConcurrentHashMap

/**
 * Favourites kept for the process only.
 *
 * TODO-move: favourites belong in the catalog (core/database + core/data) so the grid badge, search
 * and the viewer agree; replace this binding when that lands.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class InMemoryViewerActions : ViewerActions {
    private val favourites = ConcurrentHashMap.newKeySet<Long>()

    override suspend fun isFavourite(id: MediaId): Boolean = id.value in favourites

    override suspend fun setFavourite(id: MediaId, favourite: Boolean) {
        if (favourite) favourites.add(id.value) else favourites.remove(id.value)
    }
}
