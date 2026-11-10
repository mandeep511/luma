package app.luma.feature.wardrobe.data.fake

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.ReferencePhotoStore
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.ReferenceCheck
import app.luma.core.model.ReferenceCheckResult
import app.luma.core.model.ReferencePhoto
import app.luma.core.model.ReferencePhotoId
import app.luma.core.model.ReferenceSlot
import app.luma.core.model.ReferenceSuggestion
import app.luma.core.model.UndoToken
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * In-memory [ReferencePhotoStore]. Quality checks resolve immediately (the real store runs them
 * asynchronously and updates the row once). [suggestionsEnabled] mirrors face-grouping consent.
 */
class FakeReferencePhotoStore(
    initial: List<ReferencePhoto> = emptyList(),
    suggestionsEnabled: Boolean = true,
    private val now: () -> Long = { WardrobeSamples.GOA_DAY },
) : ReferencePhotoStore {
    private val photos = MutableStateFlow(initial)
    private val ids = AtomicLong(100)
    private val removed = HashMap<Long, ReferencePhoto>()
    val suggestionsOn = MutableStateFlow(suggestionsEnabled)

    /** Checks the next import gets; tests set a failing set to exercise "Use anyway". */
    var nextChecks: List<ReferenceCheckResult> =
        ReferenceCheck.entries.map { ReferenceCheckResult(it, true, null) }

    /** When true, the next import is blocked (no person found). */
    var nextBlocked: Boolean = false

    /**
     * Every `openForGeneration` call, so tests can assert the reference is read only when included.
     */
    val opened = ArrayList<ReferencePhotoId>()

    /** Replaces the stored photos (tests and screenshots). */
    fun seed(list: List<ReferencePhoto>) {
        photos.value = list.toList()
    }

    override fun observeReferences(): Flow<List<ReferencePhoto>> =
        photos.map { list -> list.sortedBy { it.slot.ordinal } }.distinctUntilChanged()

    override fun observeSuggestions(slot: ReferenceSlot): Flow<List<ReferenceSuggestion>> =
        combine(suggestionsOn, flowOf(WardrobeSamples.suggestions(slot))) { on, list ->
                if (on) list else emptyList()
            }
            .distinctUntilChanged()

    private fun put(slot: ReferenceSlot): ReferencePhotoId {
        val id = ReferencePhotoId(ids.incrementAndGet())
        val t = now()
        val photo =
            ReferencePhoto(
                id,
                slot,
                revision = id.value,
                widthPx = 1536,
                heightPx = 2048,
                checks = nextChecks,
                blocked = nextBlocked,
                stale = false,
                createdAtMillis = t,
                updatedAtMillis = t,
            )
        photos.update { list -> list.filter { it.slot != slot } + photo }
        return id
    }

    override suspend fun importFromLibrary(
        mediaId: MediaId,
        slot: ReferenceSlot,
        crop: NormBox?,
    ): Outcome<ReferencePhotoId> = Outcome.Success(put(slot))

    override suspend fun importCapture(
        captureUri: String,
        slot: ReferenceSlot,
    ): Outcome<ReferencePhotoId> = Outcome.Success(put(slot))

    override suspend fun recheck(id: ReferencePhotoId): Outcome<Unit> {
        photos.update { list -> list.map { if (it.id == id) it.copy(stale = false) else it } }
        return Outcome.Success(Unit)
    }

    override suspend fun remove(
        id: ReferencePhotoId,
        alsoDeletePreviews: Boolean,
    ): Outcome<UndoToken> {
        val photo =
            photos.value.firstOrNull { it.id == id } ?: return Outcome.Failure(LumaError.NotFound)
        photos.update { list -> list.filter { it.id != id } }
        synchronized(removed) { removed[id.value] = photo }
        return Outcome.Success(UndoToken(id.value))
    }

    override suspend fun undoRemove(token: UndoToken): Outcome<Unit> {
        val photo =
            synchronized(removed) { removed.remove(token.value) }
                ?: return Outcome.Failure(LumaError.NotFound)
        photos.update { list -> list.filter { it.slot != photo.slot } + photo }
        return Outcome.Success(Unit)
    }

    override suspend fun openForGeneration(
        id: ReferencePhotoId,
        revision: Long,
    ): Outcome<ByteArray> {
        val photo =
            photos.value.firstOrNull { it.id == id && it.revision == revision }
                ?: return Outcome.Failure(LumaError.NotFound)
        opened += photo.id
        return Outcome.Success(ByteArray(0))
    }
}
