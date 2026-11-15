package app.luma.core.ml.models

import app.luma.core.ml.api.ResidencyLevel
import com.google.ai.edge.litertlm.Backend as LmBackend
import com.google.ai.edge.litertlm.BackendType
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.InputData
import com.google.ai.edge.litertlm.NpuBrand
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddingBackendTest {
    private val model = File("embeddinggemma-test.litertlm")

    private fun profile(
        abi: String = "arm64-v8a",
        sdk: Int = 37,
        manufacturer: String = "Google",
        soc: String = "Tensor G6",
        nativeDir: String? = null,
        gles: Int = 0x30002,
    ) = DeviceProfile(abi, sdk, manufacturer, soc, nativeDir, gles)

    private fun resolver(
        requested: EmbeddingBackend = EmbeddingBackend.Auto,
        declared: ModelBackends?,
        device: DeviceProfile = profile(),
    ) =
        EmbeddingBackendResolver(
            requested = { requested },
            device = device,
            probe = LmModelProbe { declared },
            runtimeNpuProbe = null,
            log = {},
        )

    @Test
    fun autoUsesGpuTextAndKeepsThePinnedModelsCpuOnlyVision() {
        // The shipped file declares CPU+GPU text but a CPU-constrained vision adapter.
        val plan =
            resolver(
                    declared =
                        ModelBackends(
                            text = setOf(BackendType.CPU, BackendType.GPU),
                            vision = setOf(BackendType.CPU),
                        )
                )
                .resolve(model)

        assertEquals(ResolvedBackend.Gpu, plan.text)
        assertEquals(ResolvedBackend.Cpu, plan.vision)
    }

    @Test
    fun aCpuOnlyVisionAdapterDoesNotVetoAGpuCapableEncoder() {
        // The shipped container has an 11.8 KB CPU-constrained adapter beside a 5.2 MB encoder that
        // declares CPU+GPU. Collapsing the two sections (last wins) forced vision to CPU forever.
        val plan =
            resolver(
                    declared =
                        ModelBackends(
                            text = setOf(BackendType.CPU, BackendType.GPU),
                            vision = setOf(BackendType.CPU, BackendType.GPU),
                            visionEncoder = setOf(BackendType.CPU, BackendType.GPU),
                            visionAdapter = setOf(BackendType.CPU),
                        )
                )
                .resolve(model)

        assertEquals(ResolvedBackend.Gpu, plan.vision)
        assertEquals(ResolvedBackend.Gpu, plan.text)
    }

    @Test
    fun anExplicitCpuRequestKeepsTheVisionEncoderOnCpu() {
        val plan =
            resolver(
                    requested = EmbeddingBackend.Cpu,
                    declared =
                        ModelBackends(
                            text = setOf(BackendType.CPU, BackendType.GPU),
                            vision = setOf(BackendType.CPU, BackendType.GPU),
                            visionEncoder = setOf(BackendType.CPU, BackendType.GPU),
                            visionAdapter = setOf(BackendType.CPU),
                        )
                )
                .resolve(model)

        assertEquals(ResolvedBackend.Cpu, plan.vision)
    }

    @Test
    fun autoPrefersNpuWhenModelRuntimeAndDispatchLibraryAgree() {
        val dir = Files.createTempDirectory("npu-libs").toFile()
        File(dir, "libLiteRtDispatch_GoogleTensor.so").writeBytes(byteArrayOf(0))

        val plan =
            resolver(
                    declared =
                        ModelBackends(
                            text =
                                setOf(
                                    BackendType.CPU,
                                    BackendType.GPU,
                                    BackendType.NPU,
                                ),
                            vision =
                                setOf(
                                    BackendType.CPU,
                                    BackendType.GPU,
                                    BackendType.NPU,
                                ),
                            npuBrand = NpuBrand.GOOGLE_TENSOR,
                        ),
                    device = profile(nativeDir = dir.absolutePath),
                )
                .resolve(model)

        assertEquals(ResolvedBackend.Npu, plan.text)
        assertEquals(ResolvedBackend.Npu, plan.vision)
    }

    @Test
    fun npuRequestFallsBackToGpuWhenNoDispatchLibraryIsPackaged() {
        val plan =
            resolver(
                    requested = EmbeddingBackend.Npu,
                    declared =
                        ModelBackends(
                            text = setOf(BackendType.CPU, BackendType.GPU, BackendType.NPU),
                            vision = setOf(BackendType.CPU, BackendType.GPU, BackendType.NPU),
                            npuBrand = NpuBrand.GOOGLE_TENSOR,
                        ),
                )
                .resolve(model)

        assertEquals(ResolvedBackend.Gpu, plan.text)
        assertEquals(ResolvedBackend.Gpu, plan.vision)
        assertTrue(plan.reason.contains("NPU rejected"))
    }

    @Test
    fun explicitCpuNeverUsesAnAccelerator() {
        val plan =
            resolver(
                    requested = EmbeddingBackend.Cpu,
                    declared =
                        ModelBackends(
                            text = setOf(BackendType.CPU, BackendType.GPU, BackendType.NPU),
                            vision = setOf(BackendType.CPU, BackendType.GPU, BackendType.NPU),
                        ),
                )
                .resolve(model)

        assertTrue(plan.isCpuOnly)
    }

    @Test
    fun unreadableMetadataDegradesToCpu() {
        val plan =
            EmbeddingBackendResolver(
                    requested = { EmbeddingBackend.Auto },
                    device = profile(),
                    probe = LmModelProbe { null },
                    runtimeNpuProbe = null,
                    log = {},
                )
                .resolve(model)
        assertTrue(plan.isCpuOnly)
        assertTrue(plan.reason.contains("unreadable"))
    }

    @Test
    fun lowGlesVersionRejectsGpu() {
        val plan =
            resolver(
                    declared =
                        ModelBackends(
                            text = setOf(BackendType.CPU, BackendType.GPU),
                            vision = setOf(BackendType.CPU, BackendType.GPU),
                        ),
                    device = profile(gles = 0x0002_0000),
                )
                .resolve(model)
        assertTrue(plan.isCpuOnly)
    }

    @Test
    fun headerReaderRejectsANonLiteRTLmFile() {
        val file = Files.createTempFile("not-a-model", ".litertlm").toFile()
        file.writeText("this is not a model")
        assertNull(LiteRtLmHeader.read(file))
    }

    @Test
    fun gpuInitFailureReopensOnCpuAndKeepsEmbedding() {
        val packs = verifiedSemanticPack()
        val engines = FakeEngines(failGpuInit = true)
        val backends =
            resolver(
                declared =
                    ModelBackends(
                        text = setOf(BackendType.CPU, BackendType.GPU),
                        vision = setOf(BackendType.CPU, BackendType.GPU),
                    )
            )
        val slot = EmbeddingGemmaSlot(packs, backends, engines)

        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)

        val vector = slot.embedText("hello")
        assertEquals(4, vector.size)
        assertTrue("the first attempt asked for the accelerator", engines.configs.size >= 2)
        assertTrue(
            "the index engine requests GPU vision",
            engines.configs[0].visionBackend is LmBackend.GPU,
        )
        assertTrue(
            "the reopen after the failure is CPU-only",
            engines.configs[1].backend is LmBackend.CPU &&
                engines.configs[1].visionBackend is LmBackend.CPU,
        )
        assertTrue(backends.plan.isCpuOnly)
    }

    @Test
    fun gpuInvokeFailureDegradesToCpuAndRetriesTheImage() {
        val packs = verifiedSemanticPack()
        val engines = FakeEngines(failFirstGpuInvoke = true)
        val backends =
            resolver(
                declared =
                    ModelBackends(
                        text = setOf(BackendType.CPU, BackendType.GPU),
                        vision = setOf(BackendType.CPU, BackendType.GPU),
                    )
            )
        val slot = EmbeddingGemmaSlot(packs, backends, engines)

        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)

        val vector = slot.embedImage(byteArrayOf(1, 2, 3))
        assertNotNull(vector)
        assertEquals(4, vector.size)
        assertEquals(2, engines.configs.size)
        assertTrue(engines.configs[1].backend is LmBackend.CPU)
        assertTrue(backends.plan.isCpuOnly)
    }

    private fun verifiedSemanticPack(): ModelPackManager {
        val root = Files.createTempDirectory("models").toFile()
        val manager = ModelPackManager(root)
        val artifact = ModelCatalog.Semantic
        val file = manager.fileFor(artifact)
        file.parentFile!!.mkdirs()
        RandomAccessFile(file, "rw").use { it.setLength(artifact.bytes) }
        File(file.parentFile, artifact.name + ".ok").writeText(artifact.sha256)
        return manager
    }

    private class FakeEngines(
        private val failGpuInit: Boolean = false,
        private val failFirstGpuInvoke: Boolean = false,
    ) : EmbeddingEngineFactory {
        val configs = ArrayList<EmbeddingEngineConfig>()
        private var failedInvoke = false

        /**
         * An engine is accelerated when *either* modality is on the GPU: the index role pins text
         * to CPU and runs vision on the accelerator, so `backend` alone is no longer the signal.
         */
        private fun accelerated(config: EmbeddingEngineConfig): Boolean =
            config.backend is LmBackend.GPU || config.visionBackend is LmBackend.GPU

        override fun create(config: EmbeddingEngineConfig): EmbeddingEngineHandle {
            configs += config
            if (failGpuInit && accelerated(config)) {
                throw IllegalStateException("GPU backend unavailable")
            }
            return object : EmbeddingEngineHandle {
                override fun initialize() = Unit

                override fun computeEmbedding(inputs: List<InputData>): FloatArray {
                    if (failFirstGpuInvoke && !failedInvoke && accelerated(config)) {
                        failedInvoke = true
                        throw IllegalStateException("GPU invoke failed")
                    }
                    return FloatArray(4) { 1f }
                }

                override fun close() = Unit
            }
        }
    }
}
