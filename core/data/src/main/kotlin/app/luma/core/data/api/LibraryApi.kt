package app.luma.core.data.api

import android.content.IntentSender
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.model.CollectionId
import app.luma.core.model.Favorite
import app.luma.core.model.FolderId
import app.luma.core.model.FolderSummary
import app.luma.core.model.MediaCollection
import app.luma.core.model.MediaId
import app.luma.core.model.MediaSort
import app.luma.core.model.MoveEvent
import app.luma.core.model.MovePlan
import app.luma.core.model.SearchQuery
import app.luma.core.model.SourceId
import app.luma.core.model.TimelineItem
import app.luma.core.model.TrashItem
import app.luma.core.model.UndoToken
import kotlinx.coroutines.flow.Flow

// Contract conventions for every interface in app.luma.core.data.api
// (see docs/architecture/contracts.md):
//
// - Threading: every suspend function is main-safe. Implementations switch to the IO or Default
//   dispatcher themselves (`withContext`), so callers may invoke them from Main. Flows do their
//   work upstream on IO/Default (`flowOn`) and are safe to collect on Main. Nothing here does I/O,
//   decoding, hashing, DB access or inference on the main thread.
// - Flows are cold, `distinctUntilChanged`, and emit complete immutable snapshots (never deltas,
//   never a mutable list that changes later). Collect with `collectAsStateWithLifecycle` in the
//   smallest composable that needs the value.
// - Commands are `suspend` and return `Outcome` for expected failures (`LumaError`); unexpected
//   bugs throw. Cancellation always propagates.
// - Reversible operations return an `UndoToken`; `undo(token)` restores the prior state exactly.
// - Paging is keyset: pass the last item of the previous page as `after` (null for the first page).
//   Page sizes are the caller's choice; 256 is the timeline's block size.
// - Excluded and locked sources never leak through any of these APIs (results, counts, covers).

/**
 * A MediaStore write that may need the user's consent (Android 11+ `createTrashRequest`,
 * `createWriteRequest`). The repository cannot launch UI: when consent is needed it returns the
 * [IntentSender], the screen launches it with `StartIntentSenderForResult`, then reports the result
 * with the matching `onConsentResult(ticket, granted)`.
 */
sealed interface WriteAttempt<out T> {
    data class Completed<T>(val value: T) : WriteAttempt<T>

    data class NeedsConsent(val intentSender: IntentSender, val ticket: Long) :
        WriteAttempt<Nothing>

    data class Failed(val error: LumaError) : WriteAttempt<Nothing>
}

/**
 * Physical folders. Supersedes the narrower [app.luma.core.data.FolderRepository] for feature code.
 * Implemented in :core:data from the catalog (cached counts/covers) plus folder preferences; never
 * walks storage on observe.
 */
interface FoldersRepository {
    /**
     * Every folder including unavailable ones (offline SD card) and excluded ones (flagged; the
     * Folders screen decides whether to show them). Order: pinned by pinOrder, then by
     * latestSortTimeMillis descending. Re-emits only when a folder row or preference changes.
     */
    fun observeFolders(): Flow<List<FolderSummary>>

    fun observeFolder(id: FolderId): Flow<FolderSummary?>

    /** Keyset page of a folder's media in [sort] order, newest first. */
    suspend fun mediaPage(
        id: FolderId,
        sort: MediaSort,
        after: TimelineItem?,
        limit: Int,
    ): List<TimelineItem>

    suspend fun setPinned(id: FolderId, pinned: Boolean): Outcome<Unit>

    /** Reorders pinned folders; [ordered] is the full pinned list in the new order. */
    suspend fun reorderPinned(ordered: List<FolderId>): Outcome<Unit>

    /** Exclude from view (reversible app preference; also removes it from search and AI). */
    suspend fun setExcluded(id: FolderId, excluded: Boolean): Outcome<Unit>

    /**
     * Include or exclude a folder from on-device AI indexing. Default is included for every folder.
     * Turning it off hides its photos from Search, People and other AI results and stops new
     * analysis, but deletes nothing: vectors, faces and names stay, and turning it back on restores
     * the result without re-embedding. Only media without vectors is queued.
     */
    suspend fun setIndexed(id: FolderId, indexed: Boolean): Outcome<Unit>

    /** Display label only; null restores the on-disk name. Never renames on disk. */
    suspend fun setCustomLabel(id: FolderId, label: String?): Outcome<Unit>

    /** Builds the capability-aware review for a move/copy. Reads only, changes nothing. */
    suspend fun planMove(
        items: List<MediaId>,
        destinationSourceId: SourceId,
        destinationRelativePath: String,
        copy: Boolean,
    ): Outcome<MovePlan>

    /**
     * Runs a reviewed plan as a durable operation (survives process death; history kept). Cold:
     * collection starts it, but cancelling the collector does not roll back items already moved.
     * Emits [MoveEvent.Running] at most ~4 Hz, then exactly one [MoveEvent.Done].
     */
    fun executeMove(plan: MovePlan): Flow<MoveEvent>
}

/** Virtual collections (albums and live collections). Implemented in :core:data on the catalog. */
interface CollectionsRepository {
    /** Pinned first (by name), then by updatedAtMillis descending. */
    fun observeCollections(): Flow<List<MediaCollection>>

    fun observeCollection(id: CollectionId): Flow<MediaCollection?>

    /**
     * Collections containing [mediaId] (Details "Where it lives", add-to-collection checkmarks).
     */
    fun observeCollectionsOf(mediaId: MediaId): Flow<List<CollectionId>>

    /**
     * Keyset page of members under [sort]. Manual collections honour every [MediaSort]; a live
     * collection re-evaluates its saved query and orders the same way. Default is newest first.
     */
    suspend fun mediaPage(
        id: CollectionId,
        sort: MediaSort = MediaSort.Taken,
        after: TimelineItem?,
        limit: Int,
    ): List<TimelineItem>

    suspend fun createManual(
        name: String,
        initial: List<MediaId> = emptyList(),
    ): Outcome<CollectionId>

    /** Saves a live collection from a search query (versioned semantic query plus predicates). */
    suspend fun createLive(name: String, query: SearchQuery): Outcome<CollectionId>

    suspend fun rename(id: CollectionId, name: String): Outcome<Unit>

    suspend fun updateQuery(id: CollectionId, query: SearchQuery): Outcome<Unit>

    suspend fun setCover(id: CollectionId, cover: MediaId?): Outcome<Unit>

    suspend fun setPinned(id: CollectionId, pinned: Boolean): Outcome<Unit>

    /** Adds members; already-present ids are ignored. Never moves or copies files. */
    suspend fun add(id: CollectionId, items: List<MediaId>): Outcome<UndoToken>

    suspend fun remove(id: CollectionId, items: List<MediaId>): Outcome<UndoToken>

    /** Deletes the arrangement only; media is untouched. */
    suspend fun delete(id: CollectionId): Outcome<UndoToken>

    suspend fun undo(token: UndoToken): Outcome<Unit>
}

/**
 * Favorites, stored in the Gallery catalog (no MediaStore consent needed). Implemented in
 * :core:data.
 */
interface FavoritesRepository {
    /** Ids only, for cheap badge lookup in grids. Re-emits on any change. */
    fun observeFavoriteIds(): Flow<Set<MediaId>>

    fun observeIsFavorite(id: MediaId): Flow<Boolean>

    /** Newest favorited first. */
    suspend fun page(after: Favorite?, limit: Int): List<Favorite>

    /** Idempotent. */
    suspend fun setFavorite(ids: List<MediaId>, favorite: Boolean): Outcome<Unit>
}

/**
 * Trash: MediaStore system trash (`IS_TRASHED`) where supported, a Gallery-managed trash otherwise.
 * Implemented in :core:data over :core:media. Trashed items disappear from All/Folders/Search at
 * once (optimistically), before the provider confirms.
 */
interface TrashRepository {
    /** Newest trashed first. */
    fun observeTrash(): Flow<List<TrashItem>>

    fun observeCount(): Flow<Int>

    /** Moves to trash. Returns an [UndoToken] for the snackbar Undo (which restores). */
    suspend fun trash(ids: List<MediaId>): WriteAttempt<UndoToken>

    suspend fun restore(ids: List<MediaId>): WriteAttempt<Unit>

    /** Permanent delete of trashed items (the user's explicit action). Not undoable. */
    suspend fun deleteForever(ids: List<MediaId>): WriteAttempt<Unit>

    /** Empties trash. Not undoable. */
    suspend fun empty(): WriteAttempt<Unit>

    /** Completes a [WriteAttempt.NeedsConsent] for any of the calls above. */
    suspend fun onConsentResult(ticket: Long, granted: Boolean): WriteAttempt<UndoToken?>

    /** Restores what [trash] moved. */
    suspend fun undo(token: UndoToken): Outcome<Unit>
}
