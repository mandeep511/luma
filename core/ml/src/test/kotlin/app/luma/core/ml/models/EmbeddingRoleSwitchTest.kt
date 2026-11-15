package app.luma.core.ml.models

import app.luma.core.ml.api.ResidencyLevel
import com.google.ai.edge.litertlm.Backend as LmBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One engine serves both roles. The old contract (Index opens vision+text, Query parks it and opens
 * `vision=Cpu`) cost a close+reopen on the first query of every search and another to resume
 * indexing — seconds, on the path a search has a 2.5 s budget for.
 *
 * The counter here is the guard that matters: two live handles would mean two ~0.5 GB resident
 * models, and the query path now *reuses* the producer's engine instead of building its own.
 */
class EmbeddingRoleSwitchTest {
    @Test
    fun indexAndQueryShareOneEngineAndNeverOpenTwo() {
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
        assertTrue(
            "an image embedding uses the main stage too, so it stays on the accelerator",
            indexConfig.backend is LmBackend.GPU,
        )
        assertTrue(
            "vision must be the accelerated side",
            indexConfig.visionBackend is LmBackend.GPU,
        )

        slot.embedImage(byteArrayOf(1, 2, 3), EmbeddingRole.Index)
        assertEquals("no switch for the same role", 1, engines.configs.size)

        // A query: same shape, so it encodes on the engine the producer already has open.
        slot.requestRole(EmbeddingRole.Query)
        slot.embedText("black tshirt", EmbeddingRole.Query)
        assertEquals("a query must not park and reopen the engine", 1, engines.configs.size)
        assertEquals(EmbeddingRole.Query, slot.activeRole)

        // Back to indexing: still the same engine, still never two at once.
        slot.requestRole(EmbeddingRole.Index)
        slot.embedImage(byteArrayOf(4, 5, 6), EmbeddingRole.Index)
        assertEquals("no reopen on the way back either", 1, engines.configs.size)
        assertEquals(1, engines.maxLive)
        assertEquals(1, engines.live)
    }

    @Test
    fun aCorpusBuiltOnCpuStillReopensTheEngineForAQueryOnTheAccelerator() {
        // The one case where a shape change is real: the active corpus is a CPU space, so the query
        // must be produced on CPU. It reopens once — never two engines, and the reopen is logged.
        val engines = CountingEngines()
        val slot =
            EmbeddingGemmaSlot(
                tinySemanticPack(),
                gpuCapableResolver(),
                engines,
                portableArtifact = TINY_ARTIFACT,
            )
        try {
            slot.querySpaceBackend = { ResolvedBackend.Cpu }
            slot.stepUp(ResidencyLevel.OnDisk)
            slot.stepUp(ResidencyLevel.Mapped)
            slot.embedImage(byteArrayOf(1), EmbeddingRole.Index)
            assertEquals(1, engines.configs.size)

            slot.embedText("black tshirt", EmbeddingRole.Query)
            assertEquals("the shape changed: exactly one reopen", 2, engines.configs.size)
            assertTrue(engines.configs.last().backend is LmBackend.CPU)
            assertEquals(1, engines.maxLive)
            assertEquals(1, engines.live)
        } finally {
            slot.querySpaceBackend = null
        }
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
        assertTrue(cache.contains(EmbeddingPrep.marker()))
        // An accelerated engine also keys the dtype: a kernel compiled for FP16 must not serve FLOAT32.
        assertTrue(cache.endsWith("-f32"))
        assertTrue(
            "a budget change must not reuse the old kernels",
            cache.contains("txt256-img70"),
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
