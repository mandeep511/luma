package app.luma.core.ml.models

import com.google.ai.edge.litertlm.ActivationDataType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The debug engine-shape override must be a projection on top of role pinning, must survive into the
 * prep marker (a compiled cache and a vector space are only valid for one shape), and must leave
 * production untouched when it is not set.
 */
class EmbeddingConfigOverrideTest {
    @After
    fun reset() {
        EmbeddingConfigOverride.clear()
    }

    private val both =
        BackendPlan(
            requested = EmbeddingBackend.Auto,
            text = ResolvedBackend.Gpu,
            vision = ResolvedBackend.Gpu,
            reason = "test",
        )

    @Test
    fun productionShapeIsExactlyTheRolePin() {
        assertFalse(EmbeddingConfigOverride.isSet)
        assertEquals(EmbeddingPrep.marker(), "prep-v2-txt256-img70")
        assertEquals(both.pinnedTo(EmbeddingRole.Index), both.effectiveFor(EmbeddingRole.Index))
        assertEquals(both.pinnedTo(EmbeddingRole.Query), both.effectiveFor(EmbeddingRole.Query))
        assertNull(EmbeddingConfigOverride.activationDataType())
    }

    @Test
    fun theOverrideReplacesThePinnedStageNotTheRoleProjection() {
        EmbeddingConfigOverride.set(text = ResolvedBackend.Gpu, vision = null, dtype = null)
        val index = both.effectiveFor(EmbeddingRole.Index)
        // The debug shape is the point: text can leave the resolved value, vision keeps it.
        assertEquals(ResolvedBackend.Gpu, index.text)
        assertEquals(ResolvedBackend.Gpu, index.vision)
        // A null override field keeps what the plan resolved: a CPU-only vision stays CPU.
        val cpuVision =
            BackendPlan(EmbeddingBackend.Auto, ResolvedBackend.Gpu, ResolvedBackend.Cpu, "t")
        assertEquals(ResolvedBackend.Cpu, cpuVision.effectiveFor(EmbeddingRole.Index).vision)
        // Roles share one shape, so the same override applies to both: a query is not a second
        // engine shape any more.
        assertEquals(ResolvedBackend.Gpu, both.effectiveFor(EmbeddingRole.Query).vision)
        assertEquals(ResolvedBackend.Gpu, both.effectiveFor(EmbeddingRole.Query).text)
    }

    @Test
    fun eachShapeGetsItsOwnSpaceAndCacheKey() {
        val plain = EmbeddingPrep.marker()
        EmbeddingConfigOverride.set(text = ResolvedBackend.Gpu, vision = null, dtype = null)
        val textGpu = EmbeddingPrep.marker()
        assertEquals("prep-v2-txt256-img70#dbg-txtgpu", textGpu)
        assertTrue(textGpu != plain)

        EmbeddingConfigOverride.set(
            text = ResolvedBackend.Gpu,
            vision = ResolvedBackend.Gpu,
            dtype = ActivationDataType.FLOAT32,
        )
        val f32 = EmbeddingPrep.marker()
        assertEquals("prep-v2-txt256-img70#dbg-txtgpu-visgpu-dfloat32", f32)
        assertTrue(f32 != textGpu)
        // The whole identity, not only the marker string: an accelerated space carries its dtype.
        assertEquals(f32 + "-f32", EmbeddingPrep.space(backend = "gpu", dims = 256).prep)
        assertEquals(f32, EmbeddingPrep.space(backend = "cpu", dims = 256).prep)

        EmbeddingConfigOverride.clear()
        assertEquals(plain, EmbeddingPrep.marker())
    }

    @Test
    fun aChangeBumpsTheGenerationSoAnOpenEngineKnowsItIsStale() {
        val first = EmbeddingConfigOverride.set(ResolvedBackend.Gpu, null, null)
        val second = EmbeddingConfigOverride.set(ResolvedBackend.Gpu, null, null)
        val cleared = EmbeddingConfigOverride.clear()
        assertTrue(second.generation > first.generation)
        assertTrue(cleared.generation > second.generation)
        assertFalse(cleared.isSet)
    }
}
