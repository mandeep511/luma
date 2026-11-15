package app.luma.core.ml.space

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The gate is the single place that decides "may this vector be appended" and "may this query be
 * ranked". These tests are the contract the runtime and the catalog both depend on.
 */
class SpaceGateTest {
    private val cpu =
        VectorSpace(
            producer = "embeddinggemma-2-tv-440m",
            backend = "cpu",
            model = "e301f74d",
            prep = "prep-v2-txt128-img70",
            dims = 256,
        )
    private val gpu = cpu.copy(backend = "gpu")
    private val journal = MemorySpaceJournal()

    @Test
    fun adoptionIsOnceAndExistingRecordWins() {
        val gate = SpaceGate(journal)
        assertNull(gate.record())
        assertThrows(SpacePausedException::class.java) { gate.requireAppend(cpu) }

        assertEquals(cpu, gate.adopt(cpu).active)
        // A second adoption with a different space must not relabel the corpus.
        assertEquals(cpu, gate.adopt(gpu).active)
        assertEquals(SpaceState.Active, gate.state())
    }

    @Test
    fun appendsAreAcceptedOnlyInTheWriteSpace() {
        val gate = SpaceGate(journal)
        gate.adopt(cpu)
        gate.requireAppend(cpu)
        assertThrows(MixedSpaceException::class.java) { gate.requireAppend(gpu) }

        gate.beginMigration(gpu, "m1")
        // While rebuilding, new rows belong to the target — and only to the target.
        gate.requireAppend(gpu)
        assertThrows(MixedSpaceException::class.java) { gate.requireAppend(cpu) }
        // Search keeps answering from the active space while the target drains; the target itself
        // is never rankable before publication.
        gate.requireSemantic(cpu)
        assertThrows(MixedSpaceException::class.java) { gate.requireSemantic(gpu) }
    }

    @Test
    fun publishingIsTheOnlyWayToRankTheNewSpace() {
        val gate = SpaceGate(journal)
        gate.adopt(cpu)
        gate.beginMigration(gpu, "m1")
        assertFalse(gate.allowsSemantic(gpu))
        val published = requireNotNull(gate.complete())
        assertEquals(gpu, published.active)
        assertTrue(gate.allowsSemantic(gpu))
        assertFalse(gate.allowsSemantic(cpu))
        // The previous space is now a non-writable target for appends.
        assertThrows(MixedSpaceException::class.java) { gate.requireAppend(cpu) }
    }

    @Test
    fun acceleratorLossPausesAndResumesTheSameSpace() {
        val gate = SpaceGate(journal)
        gate.adopt(gpu)
        gate.pause()
        assertEquals(SpaceState.Paused, gate.state())
        // Nothing may be appended or ranked while paused, on any backend.
        assertThrows(SpacePausedException::class.java) { gate.requireAppend(gpu) }
        assertFalse(gate.allowsSemantic(gpu))

        gate.resume()
        assertEquals(SpaceState.Active, gate.state())
        gate.requireAppend(gpu)
        assertTrue(gate.allowsSemantic(gpu))
    }

    @Test
    fun recordProgressIsMonotonicAndDurable() {
        val dir = Files.createTempDirectory("space").toFile()
        val file = FileSpaceJournal.under(dir)
        val gate = SpaceGate(file)
        gate.adopt(cpu)
        gate.beginMigration(gpu, "m1", totalBatches = 10)
        gate.recordProgress(3)
        gate.recordProgress(2) // a stale callback must not move the cursor backwards
        // A fresh gate over the same directory (a process restart) sees the durable cursor.
        val reopened = SpaceGate(FileSpaceJournal.under(dir))
        assertEquals(3L, reopened.record()?.completedBatches)
        assertEquals("m1", reopened.record()?.migrationId)
        assertEquals(gpu, reopened.record()?.target)
        dir.deleteRecursively()
    }

    @Test
    fun corruptRecordFailsClosedInsteadOfAdoptingANewSpace() {
        val dir = Files.createTempDirectory("space").toFile()
        val file = FileSpaceJournal.under(dir)
        file.write(SpaceRecord(active = cpu))
        File(dir, FileSpaceJournal.DIRECTORY).resolve(FileSpaceJournal.NAME).writeText("nonsense")
        val gate = SpaceGate(FileSpaceJournal.under(dir))
        assertThrows(IllegalStateException::class.java) { gate.record() }
        dir.deleteRecursively()
    }
}
