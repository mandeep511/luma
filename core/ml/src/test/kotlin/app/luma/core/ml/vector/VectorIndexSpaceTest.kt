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

    /**
     * The pre-fix build relabelled the *active* root header to the migration target before aborting.
     * The legacy CPU corpus owns that directory, so binding it repairs the header instead of
     * pushing the corpus into an empty hashed directory.
     */
    @Test
    fun aRelabelledRootIsRepairedForTheLegacyCpuSpaceWithoutLosingRows() {
        val root = dir()
        val spaces = VectorSpaceIndex(root, 256, log = {})
        spaces.bind(cpu, cpu)
        for (i in 1L..5L) spaces.append(listOf(i), row(i.toInt()), cpu)
        spaces.flush()
        spaces.close()
        VectorIndex(root, 256)
            .also {
                it.recover(5)
                it.declareSpace(gpu, force = true)
            }
            .close()

        val reopened = VectorSpaceIndex(root, 256, log = {})
        reopened.bind(cpu, null)
        assertEquals("the CPU rows are still there", 5, reopened.size)
        assertEquals(cpu, reopened.space())
        assertTrue(reopened.activeVectorOf(3L) != null)
        reopened.close()
    }

    /**
     * The P0 regression, at the storage layer: beginning a migration and appending a target batch
     * must leave the active corpus's rows, header and answers untouched; abandoning it must restore
     * an index that still answers from the original rows.
     */
    @Test
    fun anAbortedMigrationNeverTouchesTheActiveIndex() {
        val root = dir()
        val spaces = VectorSpaceIndex(root, 256, log = {})
        spaces.bind(cpu, cpu)
        for (i in 1L..40L) spaces.append(listOf(i), row((i % 250).toInt()), cpu)
        spaces.flush()
        val activeRows = spaces.size
        assertEquals(40, activeRows)
        val activeHeader = File(root, "space.marker").readText().trim()
        assertEquals(cpu.marker(), activeHeader)
        assertEquals(1L, spaces.search(row(1), app.luma.core.ml.api.Scope.All, 1).idAt(0))

        // Begin a migration: the target writes to its own directory.
        spaces.bind(cpu, gpu)
        assertEquals("the active rows are still all there", activeRows, spaces.size)
        assertEquals("nothing was written for the target yet", 0, spaces.writeSize)
        spaces.append(listOf(1_000L), row(7), gpu)
        spaces.flush()
        assertEquals("a target batch is invisible to the active space", activeRows, spaces.size)
        assertEquals(1, spaces.writeSize)
        assertEquals("the active header was never relabelled", cpu.marker(), spaces.space()?.marker())
        assertEquals(1L, spaces.search(row(1), app.luma.core.ml.api.Scope.All, 1).idAt(0))
        assertNull("the target row is not an active row", spaces.activeVectorOf(1_000L))

        // Abort before publication: the active index is exactly what it was.
        spaces.bind(cpu, null)
        assertEquals(activeRows, spaces.size)
        assertEquals(cpu, spaces.space())
        assertEquals(1L, spaces.search(row(1), app.luma.core.ml.api.Scope.All, 1).idAt(0))
        spaces.close()

        // A restart with a misleading ledger hint (0) still reports the written rows.
        val reopened = VectorIndex(root, 256)
        reopened.recover(0)
        assertEquals(activeRows, reopened.size)
        assertEquals(cpu, reopened.space())
        assertTrue(reopened.vectorOf(1L) != null)
    }
}
