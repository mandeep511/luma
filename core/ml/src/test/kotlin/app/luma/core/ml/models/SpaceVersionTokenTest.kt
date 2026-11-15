package app.luma.core.ml.models

import app.luma.core.ml.space.VectorSpace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ledger's node key must change when the corpus moves to another space, and must **not** change
 * when this build merely starts recording the space it already had. Getting that wrong re-embeds the
 * whole library on CPU at ~17 s a photo (observed on device: the v8 upgrade reset `embed.image` from
 * 1,034 done rows to 21 and queued 23,088).
 */
class SpaceVersionTokenTest {
    private val base = "embeddinggemma-2-tv-440m@e301f74d"
    private val adoptedCpu = EmbeddingPrep.space(backend = "cpu", dims = 256)
    private val gpu = EmbeddingPrep.space(backend = "gpu", dims = 256)

    @Test
    fun theAdoptedCpuCorpusKeepsThePlainVersion() {
        assertEquals(base, spaceVersionToken(base, null))
        assertEquals("the adopted CPU space is the identity the install already has", base, spaceVersionToken(base, adoptedCpu))
    }

    @Test
    fun aGpuMigrationQualifiesTheVersion() {
        val token = spaceVersionToken(base, gpu)
        assertNotEquals(base, token)
        assertTrue("the token names the space", token.contains(gpu.marker()))
        assertEquals("$base#${gpu.marker()}", token)
    }

    @Test
    fun aCpuRebuildAtAnotherPrepIsAlsoQualified() {
        val rebuilt: VectorSpace = adoptedCpu.copy(prep = "prep-v3-txt128-img70")
        assertNotEquals(base, spaceVersionToken(base, rebuilt))
    }

    @Test
    fun theSameSpaceAlwaysProducesTheSameToken() {
        assertEquals(spaceVersionToken(base, gpu), spaceVersionToken(base, gpu.copy(dims = 256)))
    }
}
