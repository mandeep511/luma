package app.luma.core.ml.pipeline

import app.luma.core.ml.models.ResolvedBackend
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.QuantumKind
import app.luma.core.ml.scheduler.QuantumSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddingLanesTest {
    @Test
    fun acceleratedInvokeCannotBypassItsGovernorUsingCpuAdmission() {
        for ((backend, actualLane) in
            listOf(ResolvedBackend.Gpu to Lane.Gpu, ResolvedBackend.Npu to Lane.Npu)) {
            for (cpuLane in listOf(Lane.CpuBig, Lane.CpuLittle)) {
                val lanes = embeddingLanes(backend, cpuLane, 123L)
                val quantum = QuantumSpec(QuantumKind.Invoke, lanes, "embed.image")
                assertEquals(1, lanes.size)
                assertTrue(quantum.allows(actualLane))
                assertEquals(123L, quantum.predictedOn(actualLane))
                assertFalse(quantum.allows(Lane.CpuBig))
                assertFalse(quantum.allows(Lane.CpuLittle))
            }
        }
    }

    @Test
    fun cpuFallbackUsesOnlyTheCallersCpuLane() {
        for (cpuLane in listOf(Lane.CpuBig, Lane.CpuLittle)) {
            val lanes = embeddingLanes(ResolvedBackend.Cpu, cpuLane, 456L)
            val quantum = QuantumSpec(QuantumKind.Invoke, lanes, "embed.text")
            assertEquals(1, lanes.size)
            assertTrue(quantum.allows(cpuLane))
            assertEquals(456L, quantum.predictedOn(cpuLane))
            assertFalse(quantum.allows(Lane.Gpu))
            assertFalse(quantum.allows(Lane.Npu))
        }
    }
}
