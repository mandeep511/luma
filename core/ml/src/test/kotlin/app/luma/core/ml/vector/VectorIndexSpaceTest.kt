package app.luma.core.ml.vector

import app.luma.core.ml.space.MixedSpaceException
import app.luma.core.ml.space.VectorSpace
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The index header is the durable identity of the corpus. It is written before the first row, a
 * mismatched append is rejected before it lands, and a restart reads the identity from disk.
 */
class VectorIndexSpaceTest {
    private val cpu =
        VectorSpace("embeddinggemma-2-tv-440m", "cpu", "e301f74d", "prep-v2-txt128-img70", 256)
    private val gpu = cpu.copy(backend = "gpu")

    private fun dir(): File = Files.createTempDirectory("vec-space").toFile()

    private fun row(seed: Int): FloatArray =
        FloatArray(256) { i -> if (i == seed) 1f else 0f }

    @Test
    fun theHeaderIsWrittenBeforeTheFirstAppendAndMismatchesAreRejected() {
        val index = VectorIndex(dir(), 256)
        index.recover(0)
        assertNull("no identity before the first batch", index.space())

        index.append(listOf(1L), row(0), gpu)
        assertEquals(gpu, index.space())
        val before = index.size

        assertThrows(MixedSpaceException::class.java) {
            index.append(listOf(2L), row(1), cpu)
        }
        assertEquals("a rejected append writes no row", before, index.size)
        assertNull(index.vectorOf(2L))
        // The header was not overwritten by the rejected batch.
        assertEquals(gpu, index.space())
    }

    @Test
    fun theIdentitySurvivesAReopen() {
        val d = dir()
        val index = VectorIndex(d, 256)
        index.recover(0)
        index.append(listOf(1L), row(0), gpu)
        index.flush()

        val reopened = VectorIndex(d, 256)
        reopened.recover(1)
        assertEquals(gpu, reopened.space())
        assertThrows(MixedSpaceException::class.java) { reopened.requireSpace(cpu) }
        reopened.requireSpace(gpu)
    }

    @Test
    fun onlyAPublicationMayRelabelTheHeader() {
        val index = VectorIndex(dir(), 256)
        index.recover(0)
        index.append(listOf(1L), row(0), gpu)
        index.declareSpace(cpu, force = true)
        assertEquals(cpu, index.space())
        assertThrows(MixedSpaceException::class.java) { index.requireSpace(gpu) }
        index.requireSpace(cpu)
    }

    @Test
    fun aHeaderlessIndexAcceptsAnySpaceOnItsFirstBatch() {
        val index = VectorIndex(dir(), 256)
        index.recover(0)
        index.requireSpace(cpu) // no header yet: nothing to contradict
        index.append(listOf(1L), row(0), cpu)
        assertEquals(cpu, index.space())
        assertTrue(index.vectorOf(1L) != null)
    }
}
