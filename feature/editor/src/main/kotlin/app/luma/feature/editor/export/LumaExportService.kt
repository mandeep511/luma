package app.luma.feature.editor.export

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.MediaRepository
import app.luma.core.data.api.ExportEvent
import app.luma.core.data.api.ExportService
import app.luma.core.model.EditRecipe as CoreRecipe
import app.luma.core.model.ExportOptions
import app.luma.core.model.MediaId
import app.luma.feature.editor.data.EditorDraftStore
import app.luma.feature.editor.recipe.CoreRecipeMapping
import app.luma.feature.editor.recipe.EditRecipe
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * The shared [ExportService] (contracts.md: implemented in :feature:editor so export shares the
 * preview math). A null recipe exports the unedited original (with the metadata policy applied);
 * pass the active recipe to export the edit. Markup of a saved version comes from the editor's
 * sidecar when it matches the recipe exactly.
 */
@Inject
@ContributesBinding(AppScope::class)
class LumaExportService(
    private val exporter: EditorExport,
    private val drafts: EditorDraftStore,
    private val media: MediaRepository,
) : ExportService {
    override fun export(
        id: MediaId,
        recipe: CoreRecipe?,
        options: ExportOptions,
    ): Flow<ExportEvent> = flow {
        when (val r = resolve(id, recipe)) {
            is Outcome.Success -> emitAll(exporter.export(id, r.value, options))
            is Outcome.Failure -> emit(ExportEvent.Failed(r.error))
        }
    }

    override suspend fun outputSize(
        id: MediaId,
        recipe: CoreRecipe?,
        options: ExportOptions,
    ): Outcome<Pair<Int, Int>> {
        val internal =
            when (val r = resolve(id, recipe)) {
                is Outcome.Success -> r.value
                is Outcome.Failure -> return r
            }
        val item = media.item(id) ?: return Outcome.Failure(LumaError.NotFound)
        val swap = item.orientationDegrees % 180 != 0
        val w = if (swap) item.heightPx else item.widthPx
        val h = if (swap) item.widthPx else item.heightPx
        if (w <= 0 || h <= 0) return Outcome.Failure(LumaError.NotFound)
        val format = ExportMath.resolveFormat(options.format, item.mimeType)
        val size =
            ExportMath.outputSize(
                internal.geometry,
                w,
                h,
                options.maxLongEdgePx,
                exporter.memoryBudgetBytes(),
                options.keepHdr && format.carriesHdr,
            )
        return Outcome.Success(size.width to size.height)
    }

    private suspend fun resolve(id: MediaId, recipe: CoreRecipe?): Outcome<EditRecipe> {
        if (recipe == null) return Outcome.Success(EditRecipe.Identity)
        val markup = drafts.loadMarkup(id, CoreRecipeMapping.signature(recipe)).orEmpty()
        return when (val d = CoreRecipeMapping.fromCore(recipe, markup)) {
            is CoreRecipeMapping.Decoded.Ok -> Outcome.Success(d.recipe)
            is CoreRecipeMapping.Decoded.Unsupported ->
                Outcome.Failure(
                    LumaError.Io("This edit was made by a newer version of Gallery (${d.op})")
                )
        }
    }
}
