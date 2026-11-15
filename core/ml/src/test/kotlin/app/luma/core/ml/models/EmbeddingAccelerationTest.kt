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

    @Test
    fun referenceInitOutOfMemoryDoesNotLeaveAHotSlotPermanentlyUnprepared() {
        val (slot, resolver) = slot(floatArrayOf(1f, 0f), failCpuInitOnce = true)
        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)
        try {
            slot.embedText("query")
            fail("expected reference init memory failure")
        } catch (_: OutOfMemoryError) {
            // The failed native handle must be closed; the lease still owns a prepared slot.
        }
        assertArrayEquals(floatArrayOf(1f, 0f), slot.embedText("retry"), 0f)
        assertTrue(resolver.plan.isCpuOnly)
    }

    @Test
    fun parityProtectsTheStoredPrefixEvenWhenMatchingTailDominates() {
        val cpu = FloatArray(768) { if (it == 0) 0.01f else if (it >= 256) 1f else 0f }
        val gpu = cpu.copyOf().apply { this[0] = -0.01f }
        val (slot, resolver) = slot(gpu, cpu)
        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)
        assertArrayEquals(cpu, slot.embedImage(byteArrayOf(1)), 0f)
        assertTrue(resolver.plan.isCpuOnly)
    }

    @Test
    fun rejectedTargetIsNotRetriedOnEveryResidencyReopen() {
        val root = TestFs.dir("npu-recovery")
        val portable = TestFs.artifact("portable.litertlm")
        val target = TestFs.artifact("target-npu.litertlm")
        val pack = ModelPack("search", "search pack", listOf(portable.file, target.file), "MIT")
        val packs = ModelPackManager(root, listOf(pack)) { error("no download") }
        for (artifact in listOf(portable, target)) TestFs.verify(packs, artifact)
        val libs = File(root, "libs").apply { mkdirs() }
        File(libs, "libLiteRtDispatch_GoogleTensor.so").writeText("dispatch")
        val resolver =
            EmbeddingBackendResolver(
                requested = { EmbeddingBackend.Auto },
                device = DeviceProfile("arm64-v8a", 37, "Google", "Tensor G6", libs.path, 0x30002),
                probe =
                    LmModelProbe { file ->
                        if (file.name == target.file.name)
                            ModelBackends(
                                text = setOf(BackendType.NPU),
                                vision = setOf(BackendType.NPU),
                                npuBrand = NpuBrand.GOOGLE_TENSOR,
                                socName = "Tensor_G6",
                                visionEncoder = setOf(BackendType.NPU),
                            )
                        else
                            ModelBackends(
                                setOf(BackendType.CPU, BackendType.GPU),
                                setOf(BackendType.CPU, BackendType.GPU),
                            )
                    },
                runtimeNpuProbe = null,
                qualifications = AllQualified,
                log = {},
            )
        val configs = mutableListOf<EmbeddingEngineConfig>()
        val engines = EmbeddingEngineFactory { config ->
            configs += config
            object : EmbeddingEngineHandle {
                override fun initialize() = Unit

                override fun computeEmbedding(inputs: List<InputData>) =
                    if (config.backend is Backend.NPU) floatArrayOf(0f, 1f)
                    else floatArrayOf(1f, 0f)

                override fun close() = Unit
            }
        }
        val slot =
            EmbeddingGemmaSlot(
                packs,
                resolver,
                engines,
                acceleratorArtifact = target.file,
                portableArtifact = portable.file,
            )
        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)
        assertArrayEquals(floatArrayOf(1f, 0f), slot.embedText("query"), 0f)
        assertTrue(resolver.plan.isCpuOnly)
        assertEquals(portable.file.name, File(configs.last().modelPath!!).name)
        slot.stepDown(ResidencyLevel.Prepared)
        slot.stepUp(ResidencyLevel.Mapped)
        assertEquals(1, configs.count { it.backend is Backend.NPU })
        assertTrue(configs.last().backend is Backend.CPU)
    }

    @Test
    fun divergentAcceleratorReturnsPortableVectorAndKeepsCpuSession() {
        val (slot, resolver) = slot(floatArrayOf(0f, 1f))
        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)
        assertArrayEquals(floatArrayOf(1f, 0f), slot.embedText("query"), 0f)
        assertTrue(resolver.plan.isCpuOnly)
        assertArrayEquals(floatArrayOf(1f, 0f), slot.embedImage(byteArrayOf(1)), 0f)
    }

    @Test
    fun nonFiniteAcceleratorNeverPublishesInvalidVector() {
        val (slot, resolver) = slot(floatArrayOf(Float.NaN, 1f))
        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)
        assertArrayEquals(floatArrayOf(1f, 0f), slot.embedImage(byteArrayOf(1)), 0f)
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

                override fun computeEmbedding(inputs: List<InputData>): FloatArray {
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
