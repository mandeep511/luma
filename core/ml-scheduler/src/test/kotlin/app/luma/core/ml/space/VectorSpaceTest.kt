package app.luma.core.ml.space

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pure space model: identity round-trip, the mixed-space refusal, and the migration states.
 * Ported from the acceleration-audit worktree; the one addition is the active-space pause (an
 * accelerator loss outside a migration), which must not invent a target space.
 */
class VectorSpaceTest {
    private val cpu =
        VectorSpace(
            producer = "embeddinggemma-2-tv-440m",
            backend = "cpu",
            model = "e301f74d",
            prep = "prep-v2-txt128-img70",
            dims = 256,
        )
    private val gpu = cpu.copy(backend = "gpu")

    @Test
    fun markerRoundTripsAndIncludesEveryComponent() {
        assertEquals(cpu, VectorSpace.parse(cpu.marker()))
        assertEquals("embeddinggemma-2-tv-440m|cpu|e301f74d|prep-v2-txt128-img70|256", cpu.marker())
        assertFalse(cpu == gpu)
        assertTrue(gpu.marker().contains("|gpu|"))
    }

    @Test
    fun everyFieldDistinguishesASpace() {
        val variants =
            listOf(
                cpu.copy(producer = "other"),
                cpu.copy(backend = "gpu"),
                cpu.copy(model = "deadbeef"),
                cpu.copy(prep = "prep-v2-txt64-img70"),
                cpu.copy(dims = 768),
            )
        for (variant in variants) {
            assertFalse("$variant must not equal $cpu", variant == cpu)
            assertThrows(MixedSpaceException::class.java) { SpaceGuard.requireSame(cpu, variant) }
        }
    }

    @Test
    fun activeSpaceAllowsOnlyItself() {
        val record = SpaceRecord(cpu)
        assertTrue(record.allowsSemantic(cpu))
        assertFalse(record.allowsSemantic(gpu))
        assertThrows(MixedSpaceException::class.java) {
            SpaceGuard.requireSemantic(record, gpu)
        }
        assertTrue(record.lexicalAllowed())
    }

    @Test
    fun migrationRefusesSemanticUntilPublishedButAcceptsTargetAppends() {
        val rebuilding = SpaceMigration.begin(SpaceRecord(cpu), gpu, "m1", totalBatches = 100)
        assertEquals(SpaceState.Rebuilding, rebuilding.state)
        assertFalse(rebuilding.allowsSemantic(gpu))
        // A drain does not black out search: the active corpus still answers.
        assertTrue(rebuilding.allowsSemantic(cpu))
        assertTrue(rebuilding.lexicalAllowed())
        // Only the target may be written while building; the old space is closed for appends.
        assertEquals(gpu, rebuilding.writeSpace)
        SpaceGuard.requireAppend(rebuilding, gpu)
        assertThrows(MixedSpaceException::class.java) {
            SpaceGuard.requireAppend(rebuilding, cpu)
        }

        val progressed = SpaceMigration.recordProgress(rebuilding, 60)
        assertEquals(60L, progressed.completedBatches)
        val resumed = SpaceMigration.resume(SpaceMigration.pause(progressed))
        assertEquals(SpaceState.Rebuilding, resumed.state)
    }

    @Test
    fun completionPublishesOnlyTheTarget() {
        val rebuilding = SpaceMigration.begin(SpaceRecord(cpu), gpu, "m1", totalBatches = 1)
        val done = SpaceMigration.complete(SpaceMigration.recordProgress(rebuilding, 1))
        assertEquals(SpaceState.Active, done.state)
        assertEquals(gpu, done.active)
        assertTrue(done.allowsSemantic(gpu))
        assertFalse(done.allowsSemantic(cpu))
    }

    @Test
    fun pausedMigrationNeverSwitchesSpace() {
        val rebuilding = SpaceMigration.begin(SpaceRecord(cpu), gpu, "m1")
        val paused = SpaceMigration.pause(rebuilding)
        assertEquals(SpaceState.Paused, paused.state)
        // A paused *target* leaves the cpu corpus producible and searchable.
        assertTrue(paused.allowsSemantic(cpu))
        assertFalse(paused.allowsSemantic(gpu))
        // Resume keeps the *same* migration; a new one would restart the corpus.
        val resumed = SpaceMigration.resume(paused)
        assertEquals(SpaceState.Rebuilding, resumed.state)
        assertEquals("m1", resumed.migrationId)
        assertEquals(gpu, resumed.target)
    }

    @Test
    fun pausingTheActiveSpaceDoesNotInventATarget() {
        val paused = SpaceMigration.pause(SpaceRecord(cpu))
        assertEquals(SpaceState.Paused, paused.state)
        assertEquals(null, paused.target)
        // A paused *target* leaves the cpu corpus producible and searchable.
        assertTrue(paused.allowsSemantic(cpu))
        val resumed = SpaceMigration.resume(paused)
        assertEquals(SpaceState.Active, resumed.state)
        assertTrue(resumed.allowsSemantic(cpu))
        assertThrows(SpacePausedException::class.java) { SpaceGuard.requireAppend(paused, cpu) }
    }

    @Test
    fun cancelRestoresTheOldActiveSpace() {
        val rebuilding = SpaceMigration.begin(SpaceRecord(cpu), gpu, "m1")
        val cancelled = SpaceMigration.cancel(rebuilding)
        assertEquals(SpaceState.Active, cancelled.state)
        assertEquals(cpu, cancelled.active)
        assertTrue(cancelled.allowsSemantic(cpu))
    }

    @Test
    fun targetMustDifferFromActive() {
        assertThrows(IllegalArgumentException::class.java) {
            SpaceMigration.begin(SpaceRecord(cpu), cpu, "m1")
        }
    }

    @Test
    fun aRebuildingRecordAlwaysNamesItsTargetAndMigration() {
        assertThrows(IllegalArgumentException::class.java) {
            SpaceRecord(active = cpu, target = null, state = SpaceState.Rebuilding, migrationId = "m")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SpaceRecord(active = cpu, target = gpu, state = SpaceState.Rebuilding, migrationId = null)
        }
    }
}
