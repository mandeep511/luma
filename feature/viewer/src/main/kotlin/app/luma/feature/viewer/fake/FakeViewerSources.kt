package app.luma.feature.viewer.fake

import app.luma.core.common.Outcome
import app.luma.core.data.api.FavoritesRepository
import app.luma.core.model.Favorite
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.PersonCorrection
import app.luma.core.model.WatermarkService
import app.luma.feature.viewer.data.ViewerDirection
import app.luma.feature.viewer.data.ViewerMediaSource
import app.luma.feature.viewer.details.DetailsActions
import app.luma.feature.viewer.details.DetailsPerson
import app.luma.feature.viewer.details.PersonChoice
import app.luma.feature.viewer.details.PhotoUnderstanding
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * An in-memory collection in [items] order (newest first), for previews and tests. [remove] and
 * [replace] simulate another app changing the catalog under the viewer.
 */
class FakeViewerMediaSource(items: List<MediaItem> = SampleMedia.library) : ViewerMediaSource {
    private var items: List<MediaItem> = items.toList()
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    override val mutations: Flow<Unit> = changes

    override suspend fun item(id: MediaId): MediaItem? = items.firstOrNull { it.id == id }

    override suspend fun neighbours(
        id: MediaId,
        direction: ViewerDirection,
        count: Int,
    ): List<MediaItem> {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return emptyList()
        return when (direction) {
            ViewerDirection.Before -> items.subList((i - count).coerceAtLeast(0), i).toList()
            ViewerDirection.After ->
                items.subList(i + 1, (i + 1 + count).coerceAtMost(items.size)).toList()
        }
    }

    fun remove(id: MediaId) {
        items = items.filterNot { it.id == id }
        changes.tryEmit(Unit)
    }

    fun replace(item: MediaItem) {
        items = items.map { if (it.id == item.id) item else it }
        changes.tryEmit(Unit)
    }
}

/** Favorites in memory. [failWrites] makes every write fail (the heart must flip back). */
class FakeFavoritesRepository(
    initial: Set<Long> = emptySet(),
    var failWrites: Boolean = false,
) : FavoritesRepository {
    private val ids = MutableStateFlow(initial.map(::MediaId).toSet())

    override fun observeFavoriteIds(): Flow<Set<MediaId>> = ids

    override fun observeIsFavorite(id: MediaId): Flow<Boolean> =
        ids.map { id in it }.distinctUntilChanged()

    override suspend fun page(after: Favorite?, limit: Int): List<Favorite> =
        ids.value.map { Favorite(it, 0L) }.take(limit)

    override suspend fun setFavorite(ids: List<MediaId>, favorite: Boolean): Outcome<Unit> {
        if (failWrites) return Outcome.Failure(app.luma.core.common.LumaError.Io("fake"))
        this.ids.update { if (favorite) it + ids else it - ids.toSet() }
        return Outcome.Success(Unit)
    }

    fun isFavourite(id: MediaId): Boolean = id in ids.value
}

/** Records every details command, for tests; no side effects. */
class FakeDetailsActions(
    private val choices: ImmutableList<PersonChoice> =
        persistentListOf(PersonChoice(1, "Asha", 412), PersonChoice(2, "Kabir", 96))
) : DetailsActions {
    val calls = ArrayList<String>()
    val corrections = ArrayList<PersonCorrection>()
    private val statusFlows =
        java.util.concurrent.ConcurrentHashMap<MediaId, kotlinx.coroutines.flow.MutableStateFlow<PhotoUnderstanding>>()

    override fun understanding(id: MediaId): kotlinx.coroutines.flow.StateFlow<PhotoUnderstanding> =
        statusFlows.getOrPut(id) { kotlinx.coroutines.flow.MutableStateFlow(PhotoUnderstanding.Idle) }

    override fun setRemoveLocation(id: MediaId, remove: Boolean) {
        calls += "removeLocation:${id.value}:$remove"
    }

    override fun revertEdits(id: MediaId) {
        calls += "revert:${id.value}"
    }

    override fun reapplyEdits(id: MediaId) {
        calls += "reapply:${id.value}"
    }

    override fun understandNow(id: MediaId) {
        calls += "understand:${id.value}"
    }

    override fun correct(correction: PersonCorrection, personName: String?) {
        corrections += correction
        calls += "correct:${correction::class.simpleName}"
    }

    override fun nameFace(person: DetailsPerson, name: String) {
        calls += "name:${person.id}:$name"
    }

    override fun recordWatermarkCheck(id: MediaId, service: WatermarkService, found: Boolean) {
        calls += "watermark:${id.value}:$service:$found"
    }

    override fun recheck(id: MediaId) {
        calls += "recheck:${id.value}"
    }

    override fun peopleChoices(): Flow<ImmutableList<PersonChoice>> = flowOf(choices)
}
