package app.luma.core.ml.models

import app.luma.core.ml.api.ResidencyLevel
import com.google.ai.edge.litertlm.ActivationDataType
import com.google.ai.edge.litertlm.Backend as LmBackend
import com.google.ai.edge.litertlm.BackendType
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.InputData
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The production engine is opened with the pinned prep budgets, and a failed reopen can recover.
 */
class EmbeddingConfigTest {
    @Test
    fun engineConfigPinsTextAndVisionBudgets() {
        val engines = FakeEngines()
        val slot = EmbeddingGemmaSlot(tinyPack(), resolver(), engines, portableArtifact = TINY)

        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)

        val config = engines.configs.single()
        assertEquals(
            EmbeddingPrep.MAX_INPUT_LENGTH.toLong(),
            config.maxInputLength!!.toLong(),
        )
        assertEquals(
            EmbeddingPrep.VISION_TOKENS_PER_IMAGE.toLong(),
            config.visionTokensPerImage!!.toLong(),
        )
        // FLOAT16 is forbidden by the model card (activation range), so every accelerated engine
        // must ask for FLOAT32 explicitly: `null` resolves to FLOAT16 on GPU.
        assertEquals(ActivationDataType.FLOAT32, config.activationDataType)
        assertTrue(config.cacheDir!!.contains(EmbeddingPrep.marker()))
    }

    @Test
    fun aCpuOnlyEngineKeepsTheModelDefaultDtype() {
        val engines = FakeEngines()
        val cpuOnly =
            EmbeddingBackendResolver(
                requested = { EmbeddingBackend.Cpu },
                device =
                    DeviceProfile(
                        abi = "arm64-v8a",
                        sdkInt = 37,
                        socManufacturer = "Google",
                        socModel = "Tensor G4",
                        nativeLibraryDir = null,
                        glEsVersion = 0x30002,
                    ),
                probe = LmModelProbe { ModelBackends(setOf(BackendType.CPU), setOf(BackendType.CPU)) },
                runtimeNpuProbe = null,
                log = {},
            )
        val slot = EmbeddingGemmaSlot(tinyPack(), cpuOnly, engines, portableArtifact = TINY)
        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)
        // The dtype only selects GPU activation buffers; a CPU engine keeps the model default.
        assertNull(engines.configs.single().activationDataType)
    }

    @Test
    fun prepMarkerNamesBothBudgets() {
        assertEquals("prep-v2-txt256-img70", EmbeddingPrep.marker())
        assertNotEquals(EmbeddingPrep.marker(), EmbeddingPrep.marker(maxInputLength = 64))
        assertNotEquals(EmbeddingPrep.marker(), EmbeddingPrep.marker(visionTokensPerImage = 140))
    }

    @Test
    fun bothRolesResolveToOneEngineShape() {
        val both =
            BackendPlan(
                requested = EmbeddingBackend.Auto,
                text = ResolvedBackend.Gpu,
                vision = ResolvedBackend.Gpu,
                reason = "test",
            )
        // Role pinning is the identity now: a text query encodes on the corpus producer's engine
        // instead of building a `vision=Cpu` engine (a close + open on the search path).
        assertEquals(both.shape, both.pinnedTo(EmbeddingRole.Index).shape)
        assertEquals(both.shape, both.pinnedTo(EmbeddingRole.Query).shape)
        // The projection is a plan only: the resolver's live plan is untouched.
        assertEquals(ResolvedBackend.Gpu, both.text)
        assertEquals(ResolvedBackend.Gpu, both.vision)
        assertEquals(EmbeddingRole.Index, roleFor(vision = true))
        assertEquals(EmbeddingRole.Query, roleFor(vision = false))
        // The *space* still follows the role: a query's text stage follows the active corpus.
        assertEquals("gpu", both.spaceFor(EmbeddingRole.Query, vision = false, 256).backend)
    }

    @Test
    fun aFailedCpuReopenIsRetriedInsteadOfBrickingTheLease() {
        val engines = FakeEngines()
        val backends = resolver()
        val slot = EmbeddingGemmaSlot(tinyPack(), backends, engines, portableArtifact = TINY)

        slot.stepUp(ResidencyLevel.OnDisk)
        slot.stepUp(ResidencyLevel.Mapped)

        engines.failNextCpuOpen = true
        try {
            slot.embedImage(byteArrayOf(1, 2, 3))
            throw AssertionError("the first invoke should fail while the CPU reopen is failing")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("cpu open failed"))
        }

        // The lease must recover on the next item, not stay `not prepared` forever.
        val vector = slot.embedImage(byteArrayOf(4, 5, 6))
        assertEquals(4, vector.size)
        assertTrue(backends.plan.isCpuOnly)
    }

    private fun resolver(): EmbeddingBackendResolver =
        EmbeddingBackendResolver(
            requested = { EmbeddingBackend.Auto },
            device =
                DeviceProfile(
                    abi = "arm64-v8a",
                    sdkInt = 37,
                    socManufacturer = "Google",
                    socModel = "Tensor G4",
                    nativeLibraryDir = null,
                    glEsVersion = 0x30002,
                ),
            probe =
                LmModelProbe {
                    ModelBackends(
                        text = setOf(BackendType.CPU, BackendType.GPU),
                        vision = setOf(BackendType.CPU, BackendType.GPU),
                    )
                },
            runtimeNpuProbe = null,
            qualifications = app.luma.core.ml.AllQualified,
            log = {},
        )

    private fun tinyPack(): ModelPackManager {
        val root = Files.createTempDirectory("models").toFile()
        val pack =
            ModelPack(
                id = "search",
                displayName = "Search",
                files = listOf(TINY),
                license = "test",
            )
        val manager =
            ModelPackManager(root, listOf(pack)) {
                error("network is not used by this test")
            }
        val file = manager.fileFor(TINY)
        file.parentFile!!.mkdirs()
        file.writeBytes(ByteArray(TINY.bytes.toInt()) { 1 })
        File(file.parentFile, TINY.name + ".ok").writeText(TINY.sha256)
        return manager
    }

    private class FakeEngines(private val failFirstGpuInvoke: Boolean = true) :
        EmbeddingEngineFactory {
        val configs = ArrayList<EmbeddingEngineConfig>()
        var failNextCpuOpen = false
        private var gpuInvokes = 0

        /** Either modality on the GPU: the index role pins text to CPU and accelerates vision. */
        private fun accelerated(config: EmbeddingEngineConfig): Boolean =
            config.backend is LmBackend.GPU || config.visionBackend is LmBackend.GPU

        override fun create(config: EmbeddingEngineConfig): EmbeddingEngineHandle {
            if (config.backend is LmBackend.CPU && failNextCpuOpen) {
                failNextCpuOpen = false
                throw IllegalStateException("cpu open failed")
            }
            configs += config
            return object : EmbeddingEngineHandle {
                override fun initialize() = Unit

                override fun computeEmbedding(input: InputData): FloatArray {
                    if (failFirstGpuInvoke && accelerated(config) && gpuInvokes++ == 0) {
                        throw IllegalStateException("GPU invoke failed")
                    }
                    return FloatArray(4) { 1f }
                }

                override fun close() = Unit
            }
        }
    }

    private companion object {
        val TINY =
            PackFile(
                name = "tiny.litertlm",
                url = "https://example.invalid/tiny.litertlm",
                sha256 = "tiny-hash",
                bytes = 8,
            )
    }
}
