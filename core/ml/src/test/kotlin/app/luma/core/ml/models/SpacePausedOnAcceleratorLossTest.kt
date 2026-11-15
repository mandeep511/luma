package app.luma.core.ml.models

import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.space.MemorySpaceJournal
import app.luma.core.ml.space.SpaceGate
import app.luma.core.ml.space.SpacePausedException
import app.luma.core.ml.space.SpaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Requirement: when the accelerator disappears mid-run the space is paused, not continued on CPU.
 * The slot reports the loss with the role that owned it, and the gate refuses both appends and
 * ranking until the same backend is available again.
 */
class SpacePausedOnAcceleratorLossTest {
    private val gpu = EmbeddingPrep.space(backend = "gpu", dims = 256)

    @Test
    fun aGpuIndexLossPausesTheSpaceAndRefusesCpuAppends() {
        val gate = SpaceGate(MemorySpaceJournal())
        gate.adopt(gpu)
        gate.requireAppend(gpu)

        val engines = CountingEngines(failFirstGpuInvoke = true)
        val slot =
            EmbeddingGemmaSlot(
                tinySemanticPack(),
                gpuCapableResolver(),
                engines,
                portableArtifact = TINY_ARTIFACT,
            )
        slot.onAcceleratorLost = { role, _ ->
            if (role == EmbeddingRole.Index) gate.pause()
        }
        slot.requestRole(EmbeddingRole.Index)
        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)

        // The first GPU invoke fails and the slot finishes this item on CPU — but the corpus is no
        // longer producible, so the space must be paused by the time the vector comes back.
        slot.embedImage(byteArrayOf(1), EmbeddingRole.Index)

        assertEquals(SpaceState.Paused, gate.state())
        assertFalse(gate.allowsSemantic(gpu))
        assertThrows(SpacePausedException::class.java) { gate.requireAppend(gpu) }
        // The CPU fallback space is not the active one either: it can never be appended.
        val cpu = EmbeddingPrep.space(backend = "cpu", dims = 256)
        assertThrows(SpacePausedException::class.java) { gate.requireAppend(cpu) }
    }

    @Test
    fun aQueryLossDoesNotStopAHealthyDrain() {
        val gate = SpaceGate(MemorySpaceJournal())
        gate.adopt(gpu)
        val engines = CountingEngines()
        val slot =
            EmbeddingGemmaSlot(
                tinySemanticPack(),
                gpuCapableResolver(),
                engines,
                portableArtifact = TINY_ARTIFACT,
            )
        slot.onAcceleratorLost = { role, _ ->
            if (role == EmbeddingRole.Index) gate.pause()
        }
        slot.requestRole(EmbeddingRole.Query)
        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)
        slot.embedText("dog", EmbeddingRole.Query)

        // No loss happened; the space stays active and writable for indexing.
        assertEquals(SpaceState.Active, gate.state())
        gate.requireAppend(gpu)
        assertTrue(gate.allowsSemantic(gpu))
    }
}
