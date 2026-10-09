package app.luma.feature.editor.data

import android.graphics.Bitmap
import app.luma.core.model.MediaId
import app.luma.feature.editor.recipe.EditRecipe
import app.luma.feature.editor.recipe.IntSize2

/**
 * What the editor needs to know about the photo. [width]/[height] are oriented pixels (EXIF
 * applied). [fingerprint] identifies the source bytes so a recipe or draft authored against an
 * older version is not applied to changed geometry.
 */
data class EditorSourceInfo(
    val id: MediaId,
    val displayName: String,
    val width: Int,
    val height: Int,
    val mimeType: String,
    val fingerprint: String,
    val relativePath: String?,
)

/**
 * Source access for the editor. Integration point: the real implementation sits on
 * `MediaRepository` + a region-capable decoder in core/imageloading. Until then
 * [SyntheticEditorSource] serves a generated photo.
 */
interface EditorSource {
    suspend fun info(id: MediaId): EditorSourceInfo?

    /**
     * An oriented, software (non-HARDWARE) bitmap whose long edge is at most [maxEdge]: the
     * screen-resolution preview. Called off the main thread.
     */
    suspend fun preview(id: MediaId, maxEdge: Int): Bitmap?
}

/**
 * The saved recipe (Done) and the in-progress draft (process death). Integration point: replace
 * with core/data's EditRecipeRepository when it lands; values are already the serialized JSON.
 */
interface EditRecipeStore {
    suspend fun loadRecipe(id: MediaId): String?

    suspend fun saveRecipe(id: MediaId, json: String)

    suspend fun deleteRecipe(id: MediaId)

    suspend fun loadDraft(id: MediaId): String?

    suspend fun saveDraft(id: MediaId, json: String)

    suspend fun clearDraft(id: MediaId)
}

enum class ExportFormat(val mimeType: String, val label: String) {
    Jpeg("image/jpeg", "JPEG"),
    Png("image/png", "PNG"),
    Webp("image/webp", "WebP"),
}

/** Metadata policy for the exported copy. Orientation is always baked in and reset to normal. */
data class ExportMetadataPolicy(
    val keepCaptureDetails: Boolean = true,
    val keepLocation: Boolean = true,
)

data class ExportRequest(
    val source: EditorSourceInfo,
    val recipe: EditRecipe,
    val format: ExportFormat,
    val quality: Int,
    val metadata: ExportMetadataPolicy,
    /** Output size (already capped by [ExportEngine.maxOutput]). */
    val outputSize: IntSize2,
)

sealed interface ExportProgress {
    data class Running(val stage: String, val fraction: Float) : ExportProgress

    data class Done(val uri: String, val displayName: String) : ExportProgress

    data class Failed(val reason: String) : ExportProgress
}

/**
 * Renders a recipe at full resolution into a new image ("Export copy"). Contract for the real
 * implementation: run off the main thread from the original through
 * [app.luma.feature.editor.recipe.CropMath.orientedToOutput] and the same adjustment math as the
 * preview; write to a MediaStore entry inserted with IS_PENDING=1; re-open and validate the result
 * (decodes, expected size, mime); publish with IS_PENDING=0; delete the pending row on failure or
 * cancellation; never touch the original.
 */
interface ExportEngine {
    /** The largest output the device can render safely (memory budget), for the size readout. */
    fun maxOutput(requested: IntSize2): IntSize2

    suspend fun export(
        request: ExportRequest,
        onProgress: (ExportProgress.Running) -> Unit,
    ): ExportProgress
}
