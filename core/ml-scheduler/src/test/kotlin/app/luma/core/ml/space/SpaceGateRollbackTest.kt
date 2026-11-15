package app.luma.core.ml.space

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rollback half of a migration must be as real as the forward half. These tests cover the
 * decisions the `:ml` host makes around a migration: publication is one idempotent write, an
 * unstarted migration restores the old space, an explicit undo restores the old corpus, and a
 * damaged journal never decodes to a default identity.
 */
class SpaceGateRollbackTest {
    private val cpu =
        VectorSpace(
            producer = "embeddinggemma-2-tv-440m",
            backend = "cpu",
            model = "e301f74d",
            prep = "prep-v2-txt128-img70",
            dims = 256,
        )
    private val gpu = cpu.copy(backend = "gpu")

    /** Counts durable writes so "one atomic publication" is asserted, not assumed. */
    private class CountingJournal : SpaceJournal {
        var writes = 0
            private set
        private var record: SpaceRecord? = null

        override fun read(): SpaceRecord? = record

        override fun write(record: SpaceRecord) {
            writes++
            this.record = record
        }
    }

    @Test
    fun publicationIsOneDurableWriteAndIdempotent() {
        val journal = CountingJournal()
        val gate = SpaceGate(journal)
        gate.adopt(cpu)
        val beforePublish = journal.writes
        gate.beginMigration(gpu, "gpu-1")
        val rebuilding = journal.writes

        val published = requireNotNull(gate.complete())
        assertEquals("one write is the publication boundary", rebuilding + 1, journal.writes)
        assertEquals(gpu, published.active)
        assertEquals(SpaceState.Active, published.state)

        // A second SPACE_COMPLETE is a no-op: same record, no write, still the same space.
        val again = requireNotNull(gate.complete())
        assertEquals(published, again)
        assertEquals(rebuilding + 1, journal.writes)
        assertEquals(beforePublish + 2, journal.writes)
    }

    @Test
    fun anUnstartedMigrationRollsBackButAStartedOneDoesNot() {
        val journal = CountingJournal()
        val gate = SpaceGate(journal)
        gate.adopt(cpu)
        gate.beginMigration(gpu, "gpu-1")

        // Crash before any durable target batch: nothing of the target exists, so restore.
        val restored = requireNotNull(gate.rollbackUnstartedMigration())
        assertEquals(SpaceState.Active, restored.state)
        assertEquals(cpu, restored.active)
        assertTrue(gate.allowsSemantic(cpu))
        gate.requireAppend(cpu)

        // A migration that produced a batch is not silently rolled back: the operator decides.
        gate.beginMigration(gpu, "gpu-2")
        gate.recordProgress(1)
        assertNull(gate.rollbackUnstartedMigration())
        assertEquals(SpaceState.Rebuilding, gate.state())

        // Once active there is nothing to roll back either.
        gate.cancel()
        assertNull(gate.rollbackUnstartedMigration())
    }

    @Test
    fun undoRestoresTheOldSpaceAndForgetsTheTarget() {
        val gate = SpaceGate(CountingJournal())
        gate.adopt(cpu)
        gate.beginMigration(gpu, "gpu-1")
        gate.recordProgress(3)
        // While rebuilding, the *target* is never searchable but the active space still is: search
        // answers from the complete old corpus for the whole drain (query encoder pinned to it).
        assertTrue(gate.allowsSemantic(cpu))
        assertFalse(gate.allowsSemantic(gpu))

        val restored = requireNotNull(gate.cancel())
        assertEquals(SpaceState.Active, restored.state)
        assertEquals(cpu, restored.active)
        assertNull(restored.target)
        assertNull(restored.migrationId)
        assertTrue(gate.allowsSemantic(cpu))
        assertFalse(gate.allowsSemantic(gpu))
        gate.requireAppend(cpu)
        assertEquals("the restored write token is the old space", cpu.marker(), gate.writeToken())
    }

    @Test
    fun aCorruptJournalNeverDecodesToDefaults() {
        // Blank is "no record", never a space.
        assertNull(SpaceRecordCodec.decode(""))
        assertNull(SpaceRecordCodec.decode("   \n\t\n"))

        val malformed =
            listOf(
                "v=1\n", // version only
                "v=1\nactive=embeddinggemma-2-tv-440m|cpu\n", // truncated marker
                "v=1\nactive=prod|cpu|e301f74d|prep-v2-txt128-img70|256\nstate=Active\n",
                "v=2\nactive=prod|cpu|e301f74d|prep-v2-txt128-img70|256\nstate=Active\n" +
                    "target=-\nmigration=-\ncompleted=0\ntotal=0\n",
                "nonsense",
                "v=1\nactive=prod|cpu|e301f74d|prep-v2-txt128-img70|256\nstate=Rebuilding\n" +
                    "target=-\nmigration=-\ncompleted=0\ntotal=0\n",
                "v=1\nactive=prod|cpu|e301f74d|prep-v2-txt128-img70|256\nstate=Active\n" +
                    "target=-\nmigration=-\ncompleted=x\ntotal=0\n",
            )
        for (payload in malformed) {
            assertThrows(
                "malformed payload must throw, not decode: ${payload.take(48)}",
                IllegalArgumentException::class.java,
            ) { SpaceRecordCodec.decode(payload) }
        }

        // Every truncation of a real record is rejected, except dropping the final newline.
        val record =
            SpaceRecord(
                active = cpu,
                target = gpu,
                state = SpaceState.Rebuilding,
                migrationId = "gpu-1",
                completedBatches = 4,
                totalBatches = 9,
            )
        val full = SpaceRecordCodec.encode(record)
        val withoutTrailingNewline = full.trimEnd('\n')
        for (cut in 1 until full.length) {
            val partial = full.substring(0, cut)
            if (partial.isBlank()) continue
            if (partial == withoutTrailingNewline) {
                assertEquals(
                    "a complete record without its last newline is valid",
                    record,
                    SpaceRecordCodec.decode(partial),
                )
            } else {
                assertThrows(
                    "truncated at $cut must not decode",
                    IllegalArgumentException::class.java,
                ) { SpaceRecordCodec.decode(partial) }
            }
        }
    }
}
