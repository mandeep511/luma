package app.luma.feature.editor.data

import android.graphics.Bitmap
import app.luma.core.model.MediaId
import app.luma.feature.editor.recipe.MarkupNode

/**
 * What the editor needs to know about the photo. [width]/[height] are oriented pixels (EXIF
 * applied), measured from the file itself. [fingerprint] identifies the source bytes (from
 * `EditRepository.sourceFingerprint`) so a recipe or draft authored against an older version is not
 * applied to changed geometry. [dateTakenMillis] lets an exported copy sort beside its original.
 */
data class EditorSourceInfo(
    val id: MediaId,
    val uri: String,
    val displayName: String,
    val width: Int,
    val height: Int,
    val mimeType: String,
    val fingerprint: String,
    val relativePath: String?,
    val dateTakenMillis: Long?,
)

/** A decoded preview plus what the decoder learned about the source. */
class EditorPreview(
    /** Oriented, software (non-HARDWARE) bitmap with the long edge at most the requested size. */
    val bitmap: Bitmap,
    /** True when the source carries an Ultra HDR gain map (API 34+ only; false below). */
    val hasHdr: Boolean,
)

/**
 * Source access for the editor. The real implementation ([MediaStoreEditorSource]) reads the
 * catalog and decodes with the platform decoder; [SyntheticEditorSource] serves a generated photo
 * for previews and tests. Both functions are main-safe.
 */
interface EditorSource {
    suspend fun info(id: MediaId): EditorSourceInfo?

    /** The screen-resolution preview: long edge at most [maxEdge]. Null when it can't be read. */
    suspend fun preview(id: MediaId, maxEdge: Int): EditorPreview?
}

/**
 * Editor-private persistence, in app storage:
 * - the **draft** (unsaved session with its undo history), written on every commit so edits survive
 *   process death and cleared on Done or Cancel;
 * - the **markup sidecar**: markup of the saved version, which the shared recipe can't carry yet
 *   (see [app.luma.feature.editor.recipe.CoreRecipeMapping]). It is keyed by the shared recipe's
 *   signature and only returned for that exact recipe.
 *
 * All functions are main-safe: encoding, decoding and file I/O happen off the main thread.
 */
interface EditorDraftStore {
    suspend fun loadDraft(id: MediaId): EditorDraft?

    suspend fun saveDraft(id: MediaId, draft: EditorDraft)

    suspend fun clearDraft(id: MediaId)

    /**
     * Markup saved with the shared recipe whose signature is [signature]; null when none matches.
     */
    suspend fun loadMarkup(id: MediaId, signature: String): List<MarkupNode>?

    /** Saves (or, for an empty list, removes) the markup of the version with [signature]. */
    suspend fun saveMarkup(id: MediaId, signature: String, markup: List<MarkupNode>)
}
