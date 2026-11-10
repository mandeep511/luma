package app.luma.feature.editor.export

import app.luma.core.data.api.ExportEvent
import app.luma.core.model.ExportOptions
import app.luma.core.model.ExportedCopy
import app.luma.core.model.MediaId
import app.luma.core.model.Progress
import app.luma.feature.editor.recipe.EditRecipe
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Previews and tests (not bound): walks the real stages and reports a copy without writing pixels.
 * [stepMillis] 0 completes immediately.
 */
class FakeEditorExport(
    private val budgetBytes: Long = 512L * 1024 * 1024,
    private val stepMillis: Long = 0L,
) : EditorExport {
    override suspend fun memoryBudgetBytes(): Long = budgetBytes

    override fun export(
        id: MediaId,
        recipe: EditRecipe,
        options: ExportOptions,
    ): Flow<ExportEvent> = flow {
        for (p in listOf(0L, 5L, 80L, 95L)) {
            emit(ExportEvent.Running(Progress(p, 100)))
            if (stepMillis > 0) delay(stepMillis)
        }
        emit(
            ExportEvent.Done(
                ExportedCopy(
                    sourceMediaId = id,
                    uri = "content://fake/${id.value}",
                    displayName = "PXL_20260814_183012-edited.jpg",
                    widthPx = 4032,
                    heightPx = 3024,
                    sizeBytes = 0L,
                )
            )
        )
    }
}
