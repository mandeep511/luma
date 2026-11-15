package app.luma.core.ml.models

import app.luma.core.ml.AllQualified
import app.luma.core.ml.TestFs
import app.luma.core.ml.api.ResidencyLevel
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.BackendType
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.InputData
import com.google.ai.edge.litertlm.NpuBrand
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class EmbeddingAccelerationTest {
    @Test
    fun firstImageReportsCalibrationCostSeparatelyFromWarmInference() {
        val (slot, _) = slot(floatArrayOf(1f, 0f))
        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)
        assertTrue(slot.imageCalibrationPending)
        slot.embedImage(byteArrayOf(1))
        assertFalse(slot.imageCalibrationPending)
    }

    @Test
    fun invokeFallbackInitOutOfMemoryIsRetryable() {
        val (slot, resolver) =
            slot(
                floatArrayOf(1f, 0f),
                failCpuInitOnce = true,
                failGpuInvokeOnce = true,
            )
        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)
        try {
            slot.embedImage(byteArrayOf(1))
            fail("expected fallback init memory failure")
        } catch (_: OutOfMemoryError) {}
        assertArrayEquals(floatArrayOf(1f, 0f), slot.embedText("retry"), 0f)
        assertTrue(resolver.plan.isCpuOnly)
    }


    private fun slot(
        gpuVector: FloatArray,
        cpuVector: FloatArray = floatArrayOf(1f, 0f),
        failCpuInitOnce: Boolean = false,
        failGpuInvokeOnce: Boolean = false,
    ): Pair<EmbeddingGemmaSlot, EmbeddingBackendResolver> {
        val portable = TestFs.artifact("embeddinggemma-fixture.litertlm")
        val pack = ModelPack("test", "test pack", listOf(portable.file), "MIT")
        val packs =
            ModelPackManager(TestFs.dir("acceleration"), listOf(pack)) { error("no download") }
        TestFs.verify(packs, portable)
        val resolver =
            EmbeddingBackendResolver(
                requested = { EmbeddingBackend.Auto },
                device = DeviceProfile("arm64-v8a", 37, "Google", "Tensor G4", null, 0x30002),
                probe =
                    LmModelProbe {
                        ModelBackends(
                            setOf(BackendType.CPU, BackendType.GPU),
                            setOf(BackendType.CPU, BackendType.GPU),
                        )
                    },
                runtimeNpuProbe = null,
                qualifications = AllQualified,
                log = {},
            )
        var live = false
        var cpuInitFailed = false
        var gpuInvokeFailed = false
        val engines = EmbeddingEngineFactory { config: EmbeddingEngineConfig ->
            check(!live) { "must release previous native engine before loading another" }
            live = true
            object : EmbeddingEngineHandle {
                override fun initialize() {
                    if (failCpuInitOnce && !cpuInitFailed && config.backend is Backend.CPU) {
                        cpuInitFailed = true
                        throw OutOfMemoryError("reference init")
                    }
                }

                override fun computeEmbedding(input: InputData): FloatArray {
                    if (failGpuInvokeOnce && !gpuInvokeFailed && config.backend is Backend.GPU) {
                        gpuInvokeFailed = true
                        throw IllegalStateException("accelerator invoke failure")
                    }
                    return if (config.backend is Backend.CPU && config.visionBackend is Backend.CPU)
                        cpuVector
                    else gpuVector
                }

                override fun close() {
                    live = false
                }
            }
        }
        return EmbeddingGemmaSlot(
            packs,
            resolver,
            engines,
            acceleratorArtifact = null,
            portableArtifact = portable.file,
        ) to resolver
    }
}
