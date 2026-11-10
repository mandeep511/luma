package app.luma.core.data.api

import app.luma.core.common.Outcome
import app.luma.core.model.CandidateDecision
import app.luma.core.model.CutoutRef
import app.luma.core.model.GarmentCategory
import app.luma.core.model.GarmentObservation
import app.luma.core.model.ImageQuery
import app.luma.core.model.ItemViewKind
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.ObservationId
import app.luma.core.model.Outfit
import app.luma.core.model.OutfitId
import app.luma.core.model.OutfitPiece
import app.luma.core.model.Ownership
import app.luma.core.model.PersonId
import app.luma.core.model.ReferencePhoto
import app.luma.core.model.ReferencePhotoId
import app.luma.core.model.ReferenceSlot
import app.luma.core.model.ReferenceSuggestion
import app.luma.core.model.UndoToken
import app.luma.core.model.WardrobeItem
import app.luma.core.model.WardrobeItemId
import kotlinx.coroutines.flow.Flow

/** Filter for the items grid. Empty sets mean "any". */
data class WardrobeFilter(
    val categories: Set<GarmentCategory> = emptySet(),
    val ownership: Set<Ownership> = setOf(Ownership.Owned, Ownership.Borrowed),
    val text: String? = null,
)

/** Where candidate scanning looks: chosen photos, or a face group (the user). */
sealed interface WardrobeScope {
    data class Photos(val items: List<MediaId>) : WardrobeScope

    data class PersonGroup(val person: PersonId) : WardrobeScope
}

/**
 * Wardrobe inventory, candidates and outfits. Implemented in :core:data (Room tables, cutout files
 * in app-private storage) with detection, attribution, masks and retrieval run by :core:ml.
 *
 * Observations stay separate from confirmed items. Candidate scanning is incremental and background
 * (Bulk priority); [observeCandidates] grows as scanning proceeds, throttled to ~1 Hz. Exact outfit
 * boards never depend on generation.
 */
interface WardrobeRepository {
    fun observeItems(filter: WardrobeFilter = WardrobeFilter()): Flow<List<WardrobeItem>>

    fun observeItem(id: WardrobeItemId): Flow<WardrobeItem?>

    /** Source evidence for an item ("Seen in photos"), newest first. */
    fun observeObservations(item: WardrobeItemId): Flow<List<GarmentObservation>>

    /** Candidate tray, best first. */
    fun observeCandidates(): Flow<List<GarmentObservation>>

    /** Starts or extends candidate scanning for [scope]. Idempotent for already-scanned photos. */
    suspend fun scan(scope: WardrobeScope): Outcome<Unit>

    suspend fun decide(observation: ObservationId, decision: CandidateDecision): Outcome<UndoToken>

    /** "Add to wardrobe" from the viewer's selected object. */
    suspend fun addFromPhoto(
        mediaId: MediaId,
        box: NormBox,
        category: GarmentCategory,
        name: String?,
    ): Outcome<WardrobeItemId>

    suspend fun update(
        id: WardrobeItemId,
        name: String? = null,
        category: GarmentCategory? = null,
        customCategoryLabel: String? = null,
        ownership: Ownership? = null,
        notes: String? = null,
    ): Outcome<Unit>

    suspend fun setCover(id: WardrobeItemId, cover: CutoutRef): Outcome<Unit>

    suspend fun addView(
        id: WardrobeItemId,
        observation: ObservationId,
        kind: ItemViewKind,
    ): Outcome<Unit>

    /** Merges [from] into [into] (user-confirmed only). */
    suspend fun merge(from: WardrobeItemId, into: WardrobeItemId): Outcome<UndoToken>

    /** Deletes the inventory item; source photos are untouched. */
    suspend fun delete(id: WardrobeItemId): Outcome<UndoToken>

    /** "Find my version": confirmed items matching an inspiration region, category-constrained. */
    suspend fun findMyVersion(
        query: ImageQuery,
        category: GarmentCategory?,
    ): Outcome<List<WardrobeItemId>>

    fun observeOutfits(): Flow<List<Outfit>>

    fun observeOutfit(id: OutfitId): Flow<Outfit?>

    /** Creates or replaces an outfit's pieces. Returns the id (new when [id] is null). */
    suspend fun saveOutfit(
        id: OutfitId?,
        name: String,
        pieces: List<OutfitPiece>,
    ): Outcome<OutfitId>

    suspend fun deleteOutfit(id: OutfitId): Outcome<UndoToken>

    suspend fun undo(token: UndoToken): Outcome<Unit>
}

/**
 * The private reference photos (max three). Implemented in :core:data: re-encoded JPEG (long edge
 * up to 2048, no EXIF/GPS), encrypted at rest under `noBackupFilesDir/reference/`, excluded from
 * backup and transfer. Quality checks run on device, asynchronously (the photo row appears first
 * with pending checks, then updates once).
 *
 * Scope: only [app.luma.core.data.api.GenerationService] reads the pixels, and only for a request
 * the user started with the reference included. No other feature may call [openForGeneration].
 */
interface ReferencePhotoStore {
    /** Ordered by slot (FullBody, Face, SecondAngle). */
    fun observeReferences(): Flow<List<ReferencePhoto>>

    /**
     * Ranked suggestions from the "me" face group. Empty without face-grouping consent (the picker
     * then falls back to an ordinary browse with the same quality checks).
     */
    fun observeSuggestions(slot: ReferenceSlot): Flow<List<ReferenceSuggestion>>

    /** Copies a library photo (optionally cropped) into private storage; replaces the slot. */
    suspend fun importFromLibrary(
        mediaId: MediaId,
        slot: ReferenceSlot,
        crop: NormBox? = null,
    ): Outcome<ReferencePhotoId>

    /** Imports a system-camera capture written to the app-private temp [captureUri]. */
    suspend fun importCapture(captureUri: String, slot: ReferenceSlot): Outcome<ReferencePhotoId>

    /** Runs quality checks again (staleness re-check). */
    suspend fun recheck(id: ReferencePhotoId): Outcome<Unit>

    /**
     * Removes with a short Undo window; the file is purged when the token expires (after the
     * snackbar). [alsoDeletePreviews] deletes previews made with it.
     */
    suspend fun remove(
        id: ReferencePhotoId,
        alsoDeletePreviews: Boolean = false,
    ): Outcome<UndoToken>

    suspend fun undoRemove(token: UndoToken): Outcome<Unit>

    /**
     * Decrypted, re-encoded bytes for one upload. Generation-only (see class KDoc). The caller must
     * not cache or persist them. Fails when [revision] is no longer current.
     */
    suspend fun openForGeneration(id: ReferencePhotoId, revision: Long): Outcome<ByteArray>
}
