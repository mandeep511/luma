package app.luma.core.ml.scheduler

import app.luma.core.ml.api.ResidencyLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pure half of the `refreshModels()` DAG rebuild: which nodes a graph yields for a set of disk
 * levels. `MlRuntime.rebuildDag` uses exactly this function, so a pack that verifies while `:ml`
 * is alive enables its nodes without a restart and an absent pack cannot starve Visual.
 */
class DagAvailabilityTest {
    private val executors = setOf(AnalysisDag.EMBED_IMAGE, AnalysisDag.OCR_LATIN)

    private fun declared() = AnalysisDag.standard(executors) { "v1" }

    private fun levelOf(ocr: ResidencyLevel): (ModelId) -> ResidencyLevel = { id ->
        // Everything except the text pack is verified in these fixtures; only OCR varies.
        if (id.value == "ocr.latin") ocr else ResidencyLevel.OnDisk
    }

    @Test
    fun absentTextPackKeepsOcrOutAndVisualIn() {
        val available = declared().availableNodeIds(levelOf(ResidencyLevel.Absent))
        assertEquals(setOf(AnalysisDag.EMBED_IMAGE), available)
        assertFalse(AnalysisDag.OCR_LATIN in available)
    }

    @Test
    fun aVerifiedTextPackArmsOcrWithoutRestarting() {
        val available = declared().availableNodeIds(levelOf(ResidencyLevel.OnDisk))
        assertEquals(setOf(AnalysisDag.EMBED_IMAGE, AnalysisDag.OCR_LATIN), available)
    }

    @Test
    fun aRemovedPackDropsOnlyItsOwnNode() {
        val withPack = AnalysisDag.standard(declared().availableNodeIds(levelOf(ResidencyLevel.OnDisk))) {
            "v1"
        }
        val removed = AnalysisDag.standard(withPack.availableNodeIds(levelOf(ResidencyLevel.Absent))) {
            "v1"
        }
        assertTrue(removed.nodes.containsKey(AnalysisDag.EMBED_IMAGE))
        assertFalse(removed.nodes.containsKey(AnalysisDag.OCR_LATIN))
    }

    @Test
    fun aNodeWhoseInputHasNoExecutorNeverAppears() {
        // Without embed.image there is nothing to gate OCR on, so standard() drops the dependent.
        val onlyOcr = AnalysisDag.standard(setOf(AnalysisDag.OCR_LATIN)) { "v1" }
        assertFalse(onlyOcr.nodes.containsKey(AnalysisDag.OCR_LATIN))
    }

    @Test
    fun aNodeWithMoreThanOneModelNeedsOnlyItsDeclaredModelOnDisk() {
        // The OCR engines are separate leases; the DAG only needs the pack admission id.
        val available = declared().availableNodeIds(levelOf(ResidencyLevel.OnDisk))
        assertTrue(AnalysisDag.OCR_LATIN in available)
    }

    @Test
    fun theOcrGateCouplesBackfillToTheTextyFact() {
        // Backfilling a newly armed node applies the same gate as live completion: a non-texty
        // photo becomes an intentional skip, never queued work and never a result.
        val node = declared().node(AnalysisDag.OCR_LATIN)
        assertEquals(
            SkipReasons.NOT_TEXTY,
            node.gate(mapOf(AnalysisDag.EMBED_IMAGE to mapOf(AnalysisDag.FACT_TEXTY to 0))),
        )
        assertEquals(
            null,
            node.gate(mapOf(AnalysisDag.EMBED_IMAGE to mapOf(AnalysisDag.FACT_TEXTY to 1))),
        )
    }
}
