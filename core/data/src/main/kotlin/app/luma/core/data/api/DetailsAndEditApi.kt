package app.luma.core.data.api

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.model.CommittedText
import app.luma.core.model.EditRecipe
import app.luma.core.model.ExportOptions
import app.luma.core.model.ExportedCopy
import app.luma.core.model.MediaDetails
import app.luma.core.model.MediaId
import app.luma.core.model.Progress
import app.luma.core.model.RecipeState
import app.luma.core.model.RecipeVersion
import app.luma.core.model.RecipeVersionId
import app.luma.core.model.UndoToken
import kotlinx.coroutines.flow.Flow

/**
 * Facts for the viewer's details sheet. Implemented in :core:data (catalog + EXIF reader in
 * :core:media, results cached in a lazy side table).
 *
 * Performance: the first emission comes from the catalog only (no file I/O) within one frame budget
 * of collection, with `metadataLoaded = false`; EXIF/XMP is read on IO and arrives as at most one
 * more emission (`metadataLoaded = true`). Later emissions only when the item's revision or a
 * Gallery-side override changes.
 */
interface MediaDetailsRepository {
    /** Null when the item is unknown or no longer accessible (the sheet closes). */
    fun observeDetails(id: MediaId): Flow<MediaDetails?>

    /**
     * Only the committed OCR row for the current revision: one indexed read, decoded off the main
     * thread. Null when there is no read (or the item is gone); blank text with no lines is a read
     * that found nothing, and is not the same fact.
     *
     * This is the viewer's cheap presence check for the on-photo text gesture: it must never drag
     * the whole details sheet (provenance, faces, collections) along with it.
     */
    fun observeText(id: MediaId): Flow<CommittedText?>

    /** Gallery-side date override ("Set by you"); null clears it. Never rewrites the file. */
    suspend fun setDateOverride(
        id: MediaId,
        millis: Long?,
        utcOffsetSeconds: Int?,
    ): Outcome<UndoToken>

    /** Gallery-side location override; null lat/lng clears it. Never rewrites the file. */
    suspend fun setLocationOverride(
        id: MediaId,
        latitude: Double?,
        longitude: Double?,
    ): Outcome<UndoToken>

    /** Per-photo "Remove location from shared copies"; null follows the global setting. */
    suspend fun setStripLocationOnShare(id: MediaId, strip: Boolean?): Outcome<Unit>

    suspend fun undo(token: UndoToken): Outcome<Unit>
}

/**
 * Original-preserving recipe persistence. Implemented in :core:data (Room table + JSON codec using
 * the node names documented on [app.luma.core.model.EditNode]).
 */
interface EditRepository {
    /** The active recipe, or null when unedited or reverted. */
    fun observeActiveRecipe(id: MediaId): Flow<EditRecipe?>

    /** Compact state for badges and Details; cheap (indexed lookup). */
    fun observeState(id: MediaId): Flow<RecipeState>

    /** All saved versions, newest first. */
    fun observeHistory(id: MediaId): Flow<List<RecipeVersion>>

    /** "Done": saves [recipe] as a new active version. An identity recipe reverts instead. */
    suspend fun save(id: MediaId, recipe: EditRecipe): Outcome<RecipeVersionId>

    /** Shows the original and keeps the recipe in history ("Edits kept"). */
    suspend fun revert(id: MediaId): Outcome<UndoToken>

    /** "Reapply edits": makes [version] (default: the latest) active again. */
    suspend fun reapply(id: MediaId, version: RecipeVersionId? = null): Outcome<Unit>

    /** Current source fingerprint, to detect "The file changed outside Gallery". */
    suspend fun sourceFingerprint(id: MediaId): Outcome<String>

    suspend fun undo(token: UndoToken): Outcome<Unit>
}

sealed interface ExportEvent {
    /** Coarse: decode, render, encode, write. At most ~4 Hz. */
    data class Running(val progress: Progress) : ExportEvent

    /** Terminal. */
    data class Done(val copy: ExportedCopy) : ExportEvent

    /** Terminal. The pending MediaStore row is removed; nothing is left half-written. */
    data class Failed(val error: LumaError) : ExportEvent
}

/**
 * Full-resolution export of a recipe to a new MediaStore item. Implemented in :feature:editor (its
 * export renderer shares the transform math with the preview; contributed with
 * `@ContributesBinding(AppScope::class)`, and :feature:editor is a direct :app dependency). It
 * writes an `IS_PENDING = 1` row, streams pixels, then publishes. The original is never modified.
 * Runs entirely off the main thread; tiled so peak memory stays bounded for very large sources.
 */
interface ExportService {
    /** Cold; cancelling the collector cancels the export and deletes the pending row. */
    fun export(id: MediaId, recipe: EditRecipe?, options: ExportOptions): Flow<ExportEvent>

    /** Resolution after the recipe's crop, for "Tight crops expose real export resolution". */
    suspend fun outputSize(
        id: MediaId,
        recipe: EditRecipe?,
        options: ExportOptions,
    ): Outcome<Pair<Int, Int>>
}
