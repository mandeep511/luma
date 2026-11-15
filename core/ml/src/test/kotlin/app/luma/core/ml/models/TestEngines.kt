package app.luma.core.ml.models

import com.google.ai.edge.litertlm.Backend as LmBackend
import com.google.ai.edge.litertlm.BackendType
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.InputData
import java.io.File
import java.nio.file.Files

/**
 * Test double for the native engine. Counts live handles (so "never two engines" is asserted, not
 * assumed) and can fail the first accelerated invoke to exercise the fallback path.
 */
internal class CountingEngines(
    private val failFirstGpuInvoke: Boolean = false,
    /** How long one invoke takes. Non-zero makes bulk/query contention real instead of theoretical. */
    private val invokeMillis: Long = 0,
) : EmbeddingEngineFactory {
    val configs = ArrayList<EmbeddingEngineConfig>()
    var live = 0
        private set
    var maxLive = 0
        private set
    private var gpuInvokes = 0

    /** Invokes started and currently inside the fake native call (the preemption window). */
    val invokes = java.util.concurrent.atomic.AtomicInteger()
    private val inFlight = java.util.concurrent.atomic.AtomicInteger()

    fun invokesInFlight(): Int = inFlight.get()

    override fun create(config: EmbeddingEngineConfig): EmbeddingEngineHandle {
        configs += config
        live++
        maxLive = maxOf(maxLive, live)
        return object : EmbeddingEngineHandle {
            override fun initialize() = Unit

            override fun computeEmbedding(input: InputData): FloatArray {
                if (failFirstGpuInvoke && accelerated(config) && gpuInvokes++ == 0) {
                    throw IllegalStateException("GPU invoke failed")
                }
                invokes.incrementAndGet()
                inFlight.incrementAndGet()
                try {
                    if (invokeMillis > 0) Thread.sleep(invokeMillis)
                    return FloatArray(4) { 1f }
                } finally {
                    inFlight.decrementAndGet()
                }
            }

            override fun close() {
                live--
            }
        }
    }

    /** Either modality on the GPU: the index role pins text to CPU and accelerates vision. */
    private fun accelerated(config: EmbeddingEngineConfig): Boolean =
        config.backend is LmBackend.GPU || config.visionBackend is LmBackend.GPU
}

internal val TINY_ARTIFACT =
    PackFile(
        name = "tiny.litertlm",
        url = "https://example.invalid/tiny.litertlm",
        sha256 = "tiny-hash",
        bytes = 8,
    )

/** A verified kilobyte pack: never size a test fixture from the shipped 388 MB artifact. */
internal fun tinySemanticPack(): ModelPackManager {
    val root = Files.createTempDirectory("models").toFile()
    val pack =
        ModelPack(
            id = "search",
            displayName = "Search",
            files = listOf(TINY_ARTIFACT),
            license = "test",
        )
    val manager = ModelPackManager(root, listOf(pack)) { error("network is not used by a test") }
    val file = manager.fileFor(TINY_ARTIFACT)
    file.parentFile!!.mkdirs()
    file.writeBytes(ByteArray(TINY_ARTIFACT.bytes.toInt()) { 1 })
    File(file.parentFile, TINY_ARTIFACT.name + ".ok").writeText(TINY_ARTIFACT.sha256)
    return manager
}

/** CPU + GPU declared for both modalities, on a Tensor-class device profile. */
internal fun gpuCapableResolver(): EmbeddingBackendResolver =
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
        // Merged qualification contract: Auto uses an accelerator only after a parity pass.
        qualifications = app.luma.core.ml.AllQualified,
        log = {},
    )
