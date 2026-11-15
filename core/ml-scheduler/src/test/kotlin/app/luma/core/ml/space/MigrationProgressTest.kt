package app.luma.core.ml.space

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The drain contract: ordered batches, a durable cursor advanced only after the batch's vectors are
 * durable, and a crash between batches (or between the vectors and the cursor) that resumes the same
 * migration — never a second copy of a vector and never a skipped asset.
 */
class MigrationProgressTest {
    private val cpu =
        VectorSpace("embeddinggemma-2-tv-440m", "cpu", "e301f74d", "prep-v2-txt128-img70", 256)
    private val gpu = cpu.copy(backend = "gpu")

    /** The corpus: one row per asset id, overwritten rather than appended on replay. */
    private class Store {
        val rows = LinkedHashMap<Long, VectorSpace>()
        val writes = HashMap<Long, Int>()

        fun write(asset: Long, space: VectorSpace) {
            rows[asset] = space
            writes[asset] = (writes[asset] ?: 0) + 1
        }
    }

    @Test
    fun aCrashBetweenBatchesResumesTheSameMigration() {
        val dir = Files.createTempDirectory("migration").toFile()
        val store = Store()
        val batches = listOf(listOf(1L, 2L), listOf(3L, 4L), listOf(5L, 6L))

        // First process: persist the target, then drain one batch and die.
        val gate = SpaceGate(FileSpaceJournal.under(dir))
        gate.adopt(cpu)
        gate.beginMigration(gpu, "gpu-migration", totalBatches = batches.size.toLong())
        drain(gate, batches, store, crashAfterBatch = 1)

        // Second process: the cursor is durable, so the drain starts at batch 1, not 0.
        val reopened = SpaceGate(FileSpaceJournal.under(dir))
        val record = requireNotNull(reopened.record())
        assertEquals(SpaceState.Rebuilding, record.state)
        assertEquals("gpu-migration", record.migrationId)
        assertEquals(1L, record.completedBatches)
        val drained = drain(reopened, batches, store, crashAfterBatch = null)
        assertEquals(2, drained)

        val done = requireNotNull(reopened.complete())
        assertEquals(SpaceState.Active, done.state)
        assertEquals(gpu, done.active)
        assertEquals("every asset has exactly one row", 6, store.rows.size)
        assertTrue("all rows are in the target space", store.rows.values.all { it == gpu })
        assertTrue("no asset was written twice", store.writes.values.all { it == 1 })
        dir.deleteRecursively()
    }

    @Test
    fun aCrashAfterVectorsButBeforeTheCursorReplaysIdempotently() {
        val dir = Files.createTempDirectory("migration").toFile()
        val store = Store()
        val batch = listOf(7L, 8L, 9L)
        val gate = SpaceGate(FileSpaceJournal.under(dir))
        gate.adopt(cpu)
        gate.beginMigration(gpu, "gpu-migration", totalBatches = 2)

        // Vectors written, then the process dies before the cursor advances.
        for (asset in batch) store.write(asset, gpu)
        assertEquals(0L, gate.record()?.completedBatches)

        // The resumed process replays the same ordered batch; rows are overwritten, not duplicated.
        val reopened = SpaceGate(FileSpaceJournal.under(dir))
        drain(reopened, listOf(batch), store, crashAfterBatch = 1)
        assertEquals(3, store.rows.size)
        assertTrue(store.writes.values.all { it == 2 })
        assertEquals(gpu, store.rows[8L])
        dir.deleteRecursively()
    }

    @Test
    fun progressIsRefusedOutsideARebuild() {
        val gate = SpaceGate(MemorySpaceJournal())
        gate.adopt(cpu)
        val progress = MigrationProgress(gate)
        assertEquals(0L, progress.remaining())
        // Not rebuilding: the callback must not invent a cursor.
        assertEquals(cpu, progress.onBatchCommitted(10)?.active)
        assertEquals(0L, gate.record()?.completedBatches)
        assertThrows(IllegalArgumentException::class.java) {
            SpaceMigration.recordProgress(requireNotNull(gate.record()), 1)
        }
    }

    /**
     * Drain [batches] from the persisted cursor. [crashAfterBatch] simulates a process death after
     * that many batches of *this* run.
     */
    private fun drain(
        gate: SpaceGate,
        batches: List<List<Long>>,
        store: Store,
        crashAfterBatch: Int?,
    ): Int {
        val progress = MigrationProgress(gate)
        var start = (gate.record()?.completedBatches ?: 0L).toInt()
        var done = 0
        while (start < batches.size) {
            if (crashAfterBatch != null && done >= crashAfterBatch) break
            val batch = batches[start]
            // Vector + cursor: the vector is durable, then the cursor advances in the same step.
            for (asset in batch) store.write(asset, requireNotNull(gate.record()?.writeSpace))
            progress.onBatchCommitted(batch.size)
            start++
            done++
        }
        return done
    }
}
