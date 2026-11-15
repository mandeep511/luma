package app.luma.core.ml.space

import app.luma.core.ml.api.ImageVectorPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Store ids are how "the 1,051 CPU rows are rollback insurance, not searchable corpus" is expressed
 * in the catalog: the adopted CPU space keeps the legacy id, every other space is tagged.
 */
class VectorSpaceStoreTest {
    private fun space(backend: String, prep: String = ImageVectorPage.LEGACY_CPU_PREP) =
        VectorSpace("embeddinggemma-2-tv-440m", backend, "e301f74d", prep, 256)

    @Test
    fun theAdoptedCpuSpaceKeepsTheLegacyStoreId() {
        assertEquals(ImageVectorPage.MODEL, VectorSpaceStore.id(space("cpu")))
        assertTrue(VectorSpaceStore.isSupported(ImageVectorPage.MODEL))
        assertNull(VectorSpaceStore.markerOf(ImageVectorPage.MODEL))
    }

    @Test
    fun anyOtherSpaceIsQualifiedAndNeverMatchesTheLegacyId() {
        val gpu = VectorSpaceStore.id(space("gpu"))
        assertFalse(gpu == ImageVectorPage.MODEL)
        assertTrue(gpu.startsWith("${ImageVectorPage.MODEL}@"))
        assertEquals(space("gpu").marker(), VectorSpaceStore.markerOf(gpu))
        assertTrue(VectorSpaceStore.isSupported(gpu))
    }

    @Test
    fun aCpuRebuildAtAnotherPrepIsQualified() {
        // A prep-budget change is a space change; reusing the legacy id would mix old and new CPU
        // vectors in one row identity.
        val rebuilt = space("cpu", prep = "prep-v3-txt128-img70")
        assertFalse(VectorSpaceStore.id(rebuilt) == ImageVectorPage.MODEL)
        assertTrue(VectorSpaceStore.isSupported(VectorSpaceStore.id(rebuilt)))
    }

    @Test
    fun forgedStoreIdsAreRejected() {
        assertFalse(VectorSpaceStore.isSupported(""))
        assertFalse(VectorSpaceStore.isSupported("${ImageVectorPage.MODEL}@"))
        assertFalse(VectorSpaceStore.isSupported("someone-elses-model"))
    }
}
