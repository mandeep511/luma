package app.luma.core.ml.models

import java.io.File

/**
 * PP-OCR accelerator admission. OCR has no AOT Tensor artifact in this build, so NPU is never
 * selected: an explicit NPU request falls back to CPU and says so. GPU is allowed only on a
 * GPU-capable device and, for `Auto`, only after a persisted parity pass for the exact model.
 */
internal class OcrAccelerationPolicy(
    private val device: DeviceProfile,
    private val requested: () -> EmbeddingBackend,
    private val qualifications: EmbeddingQualificationStore,
    private val log: (String) -> Unit = { android.util.Log.i("LumaBackend", it) },
) {
    private val rejected = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun rejectGpu(model: File) {
        rejected += embeddingModelIdentity(model)
    }

    fun gpuFor(model: File): Boolean {
        if (embeddingModelIdentity(model) in rejected) return false
        val request = requested()
        val gpu =
            when (request) {
                EmbeddingBackend.Cpu -> false
                EmbeddingBackend.Gpu -> device.gpuCapable
                EmbeddingBackend.Auto ->
                    device.gpuCapable &&
                        qualifications.isQualified(model, ResolvedBackend.Gpu, vision = false)
                EmbeddingBackend.Npu -> {
                    log("ocr NPU unsupported (no AOT OCR artifact); CPU stays active")
                    false
                }
            }
        log(
            "ocr backend model=${model.name} requested=${request.name.lowercase()} " +
                "gpu=$gpu capable=${device.gpuCapable}"
        )
        return gpu
    }
}

/** Tensor parity used by the first OCR invoke before a GPU result is allowed to be published. */
internal data class OcrParity(
    val cosine: Double,
    val maxAbs: Float,
    val argmaxEqual: Boolean? = null,
) {
    fun passes(text: Boolean): Boolean =
        cosine >= 0.999 && maxAbs <= 0.02f && (!text || argmaxEqual == true)
}

internal fun ocrTensorParity(
    accelerated: FloatArray,
    reference: FloatArray,
    steps: Int = 0,
    classes: Int = 0,
): OcrParity {
    if (accelerated.size != reference.size || accelerated.isEmpty()) {
        return OcrParity(-1.0, Float.POSITIVE_INFINITY, false)
    }
    var dot = 0.0
    var aa = 0.0
    var bb = 0.0
    var maxAbs = 0f
    for (i in accelerated.indices) {
        val a = accelerated[i]
        val b = reference[i]
        if (!a.isFinite() || !b.isFinite()) {
            return OcrParity(-1.0, Float.POSITIVE_INFINITY, false)
        }
        dot += a.toDouble() * b
        aa += a.toDouble() * a
        bb += b.toDouble() * b
        maxAbs = maxOf(maxAbs, kotlin.math.abs(a - b))
    }
    val cosine = if (aa > 0.0 && bb > 0.0) dot / kotlin.math.sqrt(aa * bb) else -1.0
    val argmaxEqual =
        if (steps > 0 && classes > 0 && accelerated.size == steps * classes) {
            (0 until steps).all { step ->
                val base = step * classes
                var bestA = 0
                var bestB = 0
                for (c in 1 until classes) {
                    if (accelerated[base + c] > accelerated[base + bestA]) bestA = c
                    if (reference[base + c] > reference[base + bestB]) bestB = c
                }
                bestA == bestB
            }
        } else null
    return OcrParity(cosine, maxAbs, argmaxEqual)
}
