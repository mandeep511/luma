package app.luma.core.ml.models

import app.luma.core.ml.api.ResidencyLevel
import com.google.ai.edge.litertlm.Backend as LmBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The role split is wired, not projected: Index opens `vision=<accel>, text=Cpu` and Query opens
 * `text=<accel>, vision=Cpu`, parking one engine before the other exists. Two live handles would mean
 * two ~0.5 GB resident models; the counter here is the guard that the production path cannot do it.
 */
class EmbeddingRoleSwitchTest {
    @Test
    fun indexAndQuerySwitchRolesWithExactlyOneLiveEngine() {
        val engines = CountingEngines()
        val slot =
            EmbeddingGemmaSlot(
                tinySemanticPack(),
                gpuCapableResolver(),
                engines,
                portableArtifact = TINY_ARTIFACT,
            )
        slot.requestRole(EmbeddingRole.Index)
        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)

        assertEquals(EmbeddingRole.Index, slot.activeRole)
        assertEquals(1, engines.live)
        val indexConfig = engines.configs.single()
        assertTrue(indexConfig.backend is LmBackend.CPU)
        assertTrue(
            "vision must be the accelerated side",
            indexConfig.visionBackend is LmBackend.GPU,
        )

        slot.embedImage(byteArrayOf(1, 2, 3), EmbeddingRole.Index)
        assertEquals("no switch for the same role", 1, engines.configs.size)

        slot.requestRole(EmbeddingRole.Query)
        slot.embedText("black tshirt", EmbeddingRole.Query)
        assertEquals(2, engines.configs.size)
        val queryConfig = engines.configs.last()
        assertTrue(queryConfig.backend is LmBackend.GPU)
        assertTrue(
            "vision must be pinned to CPU for a query",
            queryConfig.visionBackend is LmBackend.CPU,
        )
        assertEquals(EmbeddingRole.Query, slot.activeRole)

        // Back to indexing: a third engine, still never two at once.
        slot.requestRole(EmbeddingRole.Index)
        slot.embedImage(byteArrayOf(4, 5, 6), EmbeddingRole.Index)
        assertEquals(3, engines.configs.size)
        assertEquals(1, engines.maxLive)
        assertEquals(1, engines.live)
    }

    @Test
    fun theIndexTextProbeUsesTheIndexEngineInsteadOfSwitchingRoles() {
        val engines = CountingEngines()
        val slot =
            EmbeddingGemmaSlot(
                tinySemanticPack(),
                gpuCapableResolver(),
                engines,
                portableArtifact = TINY_ARTIFACT,
            )
        slot.requestRole(EmbeddingRole.Index)
        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)

        // The "is this a screenshot?" probe runs in the index role: text is pinned to CPU there, so
        // it must not pay a park+reopen per batch.
        slot.embedText("a screenshot", EmbeddingRole.Index)
        assertEquals(1, engines.configs.size)
        assertEquals(EmbeddingRole.Index, slot.activeRole)
    }

    @Test
    fun aCacheDirectoryIsKeyedByThePrepMarker() {
        val engines = CountingEngines()
        val slot =
            EmbeddingGemmaSlot(
                tinySemanticPack(),
                gpuCapableResolver(),
                engines,
                portableArtifact = TINY_ARTIFACT,
            )
        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)
        val cache = engines.configs.single().cacheDir!!
        assertTrue(cache.endsWith(EmbeddingPrep.marker()))
        assertTrue(
            "a budget change must not reuse the old kernels",
            cache.contains("txt128-img70"),
        )
    }

    @Test
    fun anAcceleratorLossReportsTheIndexRole() {
        val engines = CountingEngines(failFirstGpuInvoke = true)
        val slot =
            EmbeddingGemmaSlot(
                tinySemanticPack(),
                gpuCapableResolver(),
                engines,
                portableArtifact = TINY_ARTIFACT,
            )
        var lost: Pair<EmbeddingRole, Throwable>? = null
        slot.onAcceleratorLost = { role, cause -> lost = role to cause }
        slot.requestRole(EmbeddingRole.Index)
        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)

        // The GPU invoke fails once; the slot finishes the item on CPU and reports the loss.
        val vector = slot.embedImage(byteArrayOf(1), EmbeddingRole.Index)
        assertEquals(4, vector.size)
        assertEquals(EmbeddingRole.Index, lost?.first)
        assertTrue(engines.maxLive <= 1)
        // The live plan is CPU-only now, so the corpus producer cannot pretend to be on the GPU.
        assertTrue(slot.activePlan.isCpuOnly)
    }

    @Test
    fun closingTheEngineClearsTheActiveRole() {
        val engines = CountingEngines()
        val slot =
            EmbeddingGemmaSlot(
                tinySemanticPack(),
                gpuCapableResolver(),
                engines,
                portableArtifact = TINY_ARTIFACT,
            )
        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)
        assertTrue(slot.activeRole != null)
        slot.stepDown(ResidencyLevel.Prepared)
        assertNull(slot.activeRole)
        assertEquals(0, engines.live)
        assertThrows(IllegalStateException::class.java) {
            slot.embedImage(byteArrayOf(1), EmbeddingRole.Index)
        }
    }
}
