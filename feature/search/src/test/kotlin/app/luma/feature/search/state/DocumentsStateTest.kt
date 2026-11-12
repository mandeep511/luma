package app.luma.feature.search.state

import app.luma.core.model.IndexSpace
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchModelState
import app.luma.core.model.SearchSpaceCoverage
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Documents labels come from the document classifier over image vectors, never from OCR rows, so
 * readiness must be the Visual space. These tests also pin that a partial pass never reads as
 * "no documents".
 */
class DocumentsStateTest {
    private fun coverage(
        total: Int,
        visual: SearchSpaceCoverage,
        text: SearchSpaceCoverage =
            SearchSpaceCoverage(IndexSpace.Text, total = total, indexed = 0, supported = false),
    ) =
        SearchCoverage(
            total = total,
            visualIndexed = visual.indexed,
            textIndexed = text.indexed,
            facesIndexed = 0,
            spaces = listOf(visual, text),
        )

    @Test
    fun noCoverageYet_readsAsLoading() {
        assertEquals(DocumentsEmptyState.Loading, documentsEmptyState(SearchCoverage.Empty))
    }

    @Test
    fun queuedVectors_keepLooking() {
        val c =
            coverage(
                total = 100,
                visual =
                    SearchSpaceCoverage(
                        IndexSpace.Visual,
                        total = 100,
                        indexed = 0,
                        queued = 10,
                        model = SearchModelState.OnDisk,
                    ),
            )
        assertEquals(DocumentsEmptyState.StillLooking, documentsEmptyState(c))
    }

    @Test
    fun partialVectorsWithoutAQueue_keepLooking() {
        val c =
            coverage(
                total = 100,
                visual =
                    SearchSpaceCoverage(
                        IndexSpace.Visual,
                        total = 100,
                        indexed = 40,
                        model = SearchModelState.OnDisk,
                    ),
            )
        assertEquals(DocumentsEmptyState.StillLooking, documentsEmptyState(c))
    }

    @Test
    fun completeVisualPassWithNoLabels_readsAsNoneFound() {
        val c =
            coverage(
                total = 100,
                visual =
                    SearchSpaceCoverage(
                        IndexSpace.Visual,
                        total = 100,
                        indexed = 100,
                        model = SearchModelState.OnDisk,
                    ),
            )
        assertEquals(DocumentsEmptyState.NoneFound, documentsEmptyState(c))
    }

    @Test
    fun consentOff_winsOverCounts() {
        val c =
            coverage(
                total = 100,
                visual =
                    SearchSpaceCoverage(
                        IndexSpace.Visual,
                        total = 100,
                        indexed = 100,
                        model = SearchModelState.OnDisk,
                        consented = false,
                    ),
            )
        assertEquals(DocumentsEmptyState.ConsentOff, documentsEmptyState(c))
    }

    @Test
    fun missingVisualPack_isNamedBeforeCounts() {
        val c =
            coverage(
                total = 100,
                visual =
                    SearchSpaceCoverage(
                        IndexSpace.Visual,
                        total = 100,
                        indexed = 0,
                        model = SearchModelState.Missing,
                    ),
            )
        assertEquals(DocumentsEmptyState.ModelMissing, documentsEmptyState(c))
    }

    @Test
    fun textSpaceNeverDrivesTheDocumentsState() {
        val c =
            coverage(
                total = 100,
                visual =
                    SearchSpaceCoverage(
                        IndexSpace.Visual,
                        total = 100,
                        indexed = 100,
                        model = SearchModelState.OnDisk,
                    ),
                text =
                    SearchSpaceCoverage(
                        IndexSpace.Text,
                        total = 100,
                        indexed = 0,
                        supported = false,
                    ),
            )
        assertEquals(DocumentsEmptyState.NoneFound, documentsEmptyState(c))
    }
}
