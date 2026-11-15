package app.luma.core.ml.models

import android.os.Build
import com.google.ai.edge.litertlm.BackendType
import com.google.ai.edge.litertlm.NpuBrand

/**
 * Official SoC-targeted EmbeddingGemma 2 text/vision models. Pins were read on 13 November 2026
 * from the publisher's Hugging Face API (including LFS SHA-256 and size):
 * https://huggingface.co/api/models/litert-community/embeddinggemma-2-text-vision-440m-litert-lm?blobs=true
 *
 * The generic [ModelCatalog.Semantic] file remains the portable GPU/CPU fallback. Compiled TPU
 * files must never be opened on a different SoC or treated as CPU models. Qualcomm and MediaTek
 * files exist upstream, but their separate platform runtime dependencies are not packaged yet.
 */
object SemanticAccelerators {
    private const val REPO = "litert-community/embeddinggemma-2-text-vision-440m-litert-lm"
    private const val REVISION = "538e6574db281b4fe17993a3212f10c73bd678c6"

    /** Android 17 QPR1 (26Q3). 26D1's minor level must be confirmed on the Pixel 11 build. */
    private const val ANDROID_17_QPR1_FULL = 37_0100

    private val tensorG5 =
        PackFile.hf(
            repo = REPO,
            revision = REVISION,
            path = "embeddinggemma-2-text-vision-440m_Google_Tensor_G5.litertlm",
            sha256 = "96cdbae7b3dd6fa0f829fef2d0dd5bafc0179890d9bafbfe972db852e818d758",
            bytes = 559_418_036,
        )

    private val tensorG6 =
        PackFile.hf(
            repo = REPO,
            revision = REVISION,
            path = "embeddinggemma-2-text-vision-440m_Google_Tensor_G6.litertlm",
            sha256 = "40e98aeed9ef08abfd91d5d309f64f4fa06195c513931e917bcf5ea41a910668",
            bytes = 513_166_004,
        )

    val files: List<PackFile> = listOf(tensorG5, tensorG6)

    /** Build reads are deferred until called, keeping catalog selection testable on the JVM. */
    fun current(): PackFile? = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@runCatching null
        val sdk = Build.VERSION.SDK_INT
        // Tensor SDK v2.1 documents Android 26Q3 (G5) / 26D1 (G6), not API 36. SDK_INT_FULL
        // distinguishes 36.0/36.1/37.x; a coarse API check would admit Android 16.
        @Suppress("NewApi")
        val sdkFull = if (sdk >= 36) Build.VERSION.SDK_INT_FULL else sdk * 10_000
        forDevice(
            socModel = Build.SOC_MODEL,
            sdkInt = sdk,
            sdkIntFull = sdkFull,
            isArm64 = Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a",
        )
    }
        .getOrNull()

    /** Select only exact known chip names, never a prefix such as "Tensor G60". */
    fun forDevice(
        socModel: String,
        sdkInt: Int,
        isArm64: Boolean,
        sdkIntFull: Int = sdkInt * 10_000,
    ): PackFile? {
        if (!isArm64 || sdkInt < 37 || sdkIntFull < ANDROID_17_QPR1_FULL) return null
        return when (socModel.lowercase().filter { it.isLetterOrDigit() }) {
            "tensorg5",
            "googletensorg5" -> tensorG5
            "tensorg6",
            "googletensorg6" -> tensorG6
            else -> null
        }
    }

    /**
     * These compiled files omit top-level backend_constraint/soc_name metadata. Supply their
     * catalog contract only after the caller verifies the actual file's hash and path. Equality
     * checks every pin field; a matching filename alone is never evidence of the target backend.
     */
    internal fun backendsFor(artifact: PackFile): ModelBackends? {
        val soc =
            when (artifact) {
                tensorG5 -> "Tensor_G5"
                tensorG6 -> "Tensor_G6"
                else -> return null
            }
        return ModelBackends(
            text = setOf(BackendType.NPU),
            vision = setOf(BackendType.NPU),
            npuBrand = NpuBrand.GOOGLE_TENSOR,
            socName = soc,
            visionEncoder = setOf(BackendType.NPU),
        )
    }
}
