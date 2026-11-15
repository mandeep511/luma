package app.luma.core.ml.models

import app.luma.core.ml.AllQualified
import app.luma.core.ml.TestFs
import app.luma.core.ml.api.ResidencyLevel
import com.google.ai.edge.litertlm.Backend as LmBackend
import com.google.ai.edge.litertlm.BackendType
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.InputData
import com.google.ai.edge.litertlm.NpuBrand
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        qualifications: EmbeddingQualificationStore = AllQualified,
    ) =
        EmbeddingBackendResolver(
            requested = { requested },
            device = device,
            probe = LmModelProbe { declared },
            runtimeNpuProbe = null,
            qualifications = qualifications,
            log = {},
        )

    @Test
    fun autoWithoutPersistedQualificationStaysCpu() {
        val plan =
            resolver(
                    declared =
                        ModelBackends(
                            text = setOf(BackendType.CPU, BackendType.GPU),
                            vision = setOf(BackendType.CPU, BackendType.GPU),
                        ),
                    qualifications = EmbeddingQualificationStore.None,
                )
                .resolve(model)

        assertEquals(ResolvedBackend.Cpu, plan.text)
        assertEquals(ResolvedBackend.Cpu, plan.vision)
        assertTrue(plan.reason.contains("unqualified"))
    }

    @Test
    fun autoUsesOnlyTheQualifiedModality() {
        val visionOnly =
            object : EmbeddingQualificationStore {
                override fun isQualified(model: File, backend: ResolvedBackend, vision: Boolean) =
                    vision

                override fun recordPass(
                    model: File,
                    backend: ResolvedBackend,
                    vision: Boolean,
                    fullCosine: Double,
                    storedCosine: Double,
                ) = Unit

                override fun recordFailure(
                    model: File,
                    backend: ResolvedBackend,
                    vision: Boolean,
                ) = Unit

                override fun hasCurrentPass() = true
            }
        val plan =
            resolver(
                    declared =
                        ModelBackends(
                            text = setOf(BackendType.CPU, BackendType.GPU),
                            vision = setOf(BackendType.CPU, BackendType.GPU),
                        ),
                    qualifications = visionOnly,
                )
                .resolve(model)

        assertEquals(ResolvedBackend.Cpu, plan.text)
        assertEquals(ResolvedBackend.Gpu, plan.vision)
    }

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
        assertTrue(plan.supportsSelectedBackends)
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
                        ),
                )
                .resolve(model)

        assertEquals(ResolvedBackend.Cpu, plan.vision)
    }

    @Test
    fun autoPrefersNpuWhenModelRuntimeAndDispatchLibraryAgree() {
        val dir = TestFs.dir("npu-libs")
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
                            socName = "Tensor_G6",
                        ),
                    device = profile(nativeDir = dir.absolutePath),
                )
                .resolve(model)

        assertEquals(ResolvedBackend.Npu, plan.text)
        assertEquals(ResolvedBackend.Npu, plan.vision)
    }

    @Test
    fun tensorG5BundleCannotRunOnTensorG6() {
        val plan = npuPlan(modelSoc = "Tensor_G5")
        assertEquals(ResolvedBackend.Gpu, plan.text)
        assertEquals(ResolvedBackend.Gpu, plan.vision)
        assertTrue(plan.reason.contains("SoC"))
    }

    @Test
    fun tensorNpuRequiresAndroid16EvenWhenTheLibraryIsPresent() {
        val plan = npuPlan(sdk = 35)
        assertEquals(ResolvedBackend.Gpu, plan.text)
        assertTrue(plan.reason.contains("API=35"))
    }

    @Test
    fun tensorNpuRejectsAQualcommDispatchLibrary() {
        val plan = npuPlan(dispatch = "libLiteRtDispatch_Qualcomm.so")
        assertEquals(ResolvedBackend.Gpu, plan.text)
        assertTrue(plan.reason.contains("dispatch", ignoreCase = true))
    }

    @Test
    fun tensorNpuRejectsAnUnknownTargetSoc() {
        val plan = npuPlan(modelSoc = null)
        assertEquals(ResolvedBackend.Gpu, plan.text)
    }

    @Test
    fun tensorNpuRequiresArm64() {
        val plan = npuPlan(abi = "armeabi-v7a")
        assertTrue(plan.isCpuOnly)
        assertTrue(plan.reason.contains("ABI=armeabi-v7a"))
    }

    @Test
    fun tensorBundleCannotRunOnAQualcommPhone() {
        val plan = npuPlan(manufacturer = "Qualcomm", deviceSoc = "SM8750")
        assertEquals(ResolvedBackend.Gpu, plan.text)
        assertTrue(plan.reason.contains("vendor", ignoreCase = true))
    }

    @Test
    fun equivalentTensorSocSpellingsAreAccepted() {
        val plan = npuPlan(modelSoc = "Google_Tensor_G6", deviceSoc = "Tensor G6")
        assertEquals(ResolvedBackend.Npu, plan.text)
    }

    @Test
    fun changingTheRequestedBackendInvalidatesTheCachedPlan() {
        var requested = EmbeddingBackend.Cpu
        val backends =
            EmbeddingBackendResolver(
                requested = { requested },
                device = profile(),
                probe =
                    LmModelProbe {
                        ModelBackends(
                            text = setOf(BackendType.CPU, BackendType.GPU),
                            vision = setOf(BackendType.CPU, BackendType.GPU),
                        )
                    },
                runtimeNpuProbe = null,
                log = {},
            )
        assertTrue(backends.resolve(model).isCpuOnly)
        requested = EmbeddingBackend.Gpu
        assertEquals(ResolvedBackend.Gpu, backends.resolve(model).vision)
    }

    @Test
    fun unavailableNpuOnlyBundleRequiresAPortableFileInsteadOfCpuExecution() {
        val plan =
            resolver(
                    declared =
                        ModelBackends(
                            text = setOf(BackendType.NPU),
                            vision = setOf(BackendType.NPU),
                            npuBrand = NpuBrand.GOOGLE_TENSOR,
                            socName = "Tensor_G6",
                        )
                )
                .resolve(model)

        assertTrue(plan.isCpuOnly)
        assertFalse(plan.supportsSelectedBackends)
    }

    @Test
    fun npuFailureOnATargetedFileCannotClaimCpuCompatibility() {
        val dir = TestFs.dir("npu-libs")
        File(dir, "libLiteRtDispatch_GoogleTensor.so").writeBytes(byteArrayOf(0))
        val backends =
            resolver(
                declared =
                    ModelBackends(
                        text = setOf(BackendType.NPU),
                        vision = setOf(BackendType.NPU),
                        npuBrand = NpuBrand.GOOGLE_TENSOR,
                        socName = "Tensor_G6",
                    ),
                device = profile(nativeDir = dir.absolutePath),
            )
        assertTrue(backends.resolve(model).supportsSelectedBackends)
        backends.noteFallback(IllegalStateException("NPU load failed"))
        assertFalse(backends.plan.supportsSelectedBackends)
    }

    @Test
    fun runtimeCanConfirmATargetSocMissingFromTheHeader() {
        val dir = TestFs.dir("npu-libs")
        File(dir, "libLiteRtDispatch_GoogleTensor.so").writeBytes(byteArrayOf(0))
        val plan =
            EmbeddingBackendResolver(
                    requested = { EmbeddingBackend.Auto },
                    device = profile(nativeDir = dir.absolutePath),
                    probe =
                        LmModelProbe {
                            ModelBackends(
                                text = setOf(BackendType.NPU),
                                vision = setOf(BackendType.NPU),
                            )
                        },
                    runtimeNpuProbe = {
                        ModelBackends(
                            text = setOf(BackendType.NPU),
                            vision = setOf(BackendType.NPU),
                            npuBrand = NpuBrand.GOOGLE_TENSOR,
                            socName = "Tensor_G6",
                        )
                    },
                    qualifications = AllQualified,
                    log = {},
                )
                .resolve(model)
        assertEquals(ResolvedBackend.Npu, plan.vision)
        assertTrue(plan.supportsSelectedBackends)
    }

    private fun npuPlan(
        modelSoc: String? = "Tensor_G6",
        sdk: Int = 37,
        manufacturer: String = "Google",
        deviceSoc: String = "Tensor G6",
        dispatch: String = "libLiteRtDispatch_GoogleTensor.so",
        abi: String = "arm64-v8a",
    ): BackendPlan {
        val dir = TestFs.dir("npu-libs")
        File(dir, dispatch).writeBytes(byteArrayOf(0))
        return resolver(
                declared =
                    ModelBackends(
                        text = setOf(BackendType.CPU, BackendType.GPU, BackendType.NPU),
                        vision = setOf(BackendType.CPU, BackendType.GPU, BackendType.NPU),
                        npuBrand = NpuBrand.GOOGLE_TENSOR,
                        socName = modelSoc,
                    ),
                device =
                    profile(
                        abi = abi,
                        sdk = sdk,
                        manufacturer = manufacturer,
                        soc = deviceSoc,
                        nativeDir = dir.absolutePath,
                    ),
            )
            .resolve(model)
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
        assertFalse(plan.supportsSelectedBackends)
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
        val file = TestFs.file("not-a-model", ".litertlm")
        file.writeText("this is not a model")
        assertNull(LiteRtLmHeader.read(file))
    }

    @Test
    fun gpuInitFailureReopensOnCpuAndKeepsEmbedding() {
        val fixture = verifiedSemanticPack()
        val engines = FakeEngines(failGpuInit = true)
        val backends =
            resolver(
                declared =
                    ModelBackends(
                        text = setOf(BackendType.CPU, BackendType.GPU),
                        vision = setOf(BackendType.CPU, BackendType.GPU),
                    )
            )
        val slot =
            EmbeddingGemmaSlot(
                fixture.packs,
                backends,
                engines,
                acceleratorArtifact = null,
                portableArtifact = fixture.portable,
            )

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
        val fixture = verifiedSemanticPack()
        val engines = FakeEngines(failFirstGpuInvoke = true)
        val backends =
            resolver(
                declared =
                    ModelBackends(
                        text = setOf(BackendType.CPU, BackendType.GPU),
                        vision = setOf(BackendType.CPU, BackendType.GPU),
                    )
            )
        val slot =
            EmbeddingGemmaSlot(
                fixture.packs,
                backends,
                engines,
                acceleratorArtifact = null,
                portableArtifact = fixture.portable,
            )

        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)

        val vector = slot.embedImage(byteArrayOf(1, 2, 3))
        assertNotNull(vector)
        assertEquals(4, vector.size)
        assertEquals(2, engines.configs.size)
        assertTrue(engines.configs[1].backend is LmBackend.CPU)
        assertTrue(backends.plan.isCpuOnly)
    }

    private class SemanticFixture(val packs: ModelPackManager, val portable: PackFile)

    /**
     * A verified pack the size of a few kilobytes. The shipped artifact is 388 MB and `setLength`
     * allocates it for real; tests only need `isVerified` to be true, never the weights.
     */
    private fun verifiedSemanticPack(): SemanticFixture {
        val artifact = TestFs.artifact("embeddinggemma-fixture.litertlm")
        val pack = ModelPack("test", "test pack", listOf(artifact.file), "MIT")
        val manager = ModelPackManager(TestFs.dir("models"), listOf(pack)) { error("no download") }
        TestFs.verify(manager, artifact)
        return SemanticFixture(manager, artifact.file)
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

                override fun computeEmbedding(input: InputData): FloatArray {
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
