package app.luma.feature.search.state

import androidx.compose.runtime.Immutable
import app.luma.core.model.IndexSpace
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchModelState

/**
 * What the Documents space says when it has no cards.
 *
 * Documents labels come from the document classifier over the image embeddings Gallery already
 * computes, not from OCR text alone (`DocumentClassifier`), so readiness is the **Visual** space.
 * The text space can be unsupported while documents still appear, and OCR rows alone never create
 * a document card. None of these states claims "no documents" while understanding is still running.
 */
@Immutable
internal sealed interface DocumentsEmptyState {
    /** Coverage has not reported yet: never claim a count or a finished pass. */
    data object Loading : DocumentsEmptyState

    /** Image vectors are still being committed; documents appear as it goes. */
    data object StillLooking : DocumentsEmptyState

    /** The visual pass is complete and no photo was labelled a document. */
    data object NoneFound : DocumentsEmptyState

    /** Photo understanding is off, so nothing can be labelled. */
    data object ConsentOff : DocumentsEmptyState

    /** No verified visual pack on this phone, so no image vectors can exist. */
    data object ModelMissing : DocumentsEmptyState
}

/**
 * Pure mapping from real coverage to the Documents empty state. Consent and a missing model win
 * before counts, and a partial visual index never reads as "no documents".
 */
internal fun documentsEmptyState(coverage: SearchCoverage): DocumentsEmptyState {
    val visual = coverage.space(IndexSpace.Visual)
    return when {
        !visual.consented -> DocumentsEmptyState.ConsentOff
        visual.model == SearchModelState.Missing && visual.indexed < coverage.total ->
            DocumentsEmptyState.ModelMissing
        coverage.total <= 0 -> DocumentsEmptyState.Loading
        visual.queued > 0 -> DocumentsEmptyState.StillLooking
        visual.indexed < coverage.total -> DocumentsEmptyState.StillLooking
        else -> DocumentsEmptyState.NoneFound
    }
}
