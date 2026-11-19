package app.luma.core.ml.models

import app.luma.core.ml.AllQualified
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class OcrAccelerationRetryTest {
    @Test
    fun rejectedGpuIsNotRecompiledOnEveryModelReload() {
        val policy =
            OcrAccelerationPolicy(
                DeviceProfile("arm64-v8a", 37, "Google", "Tensor G4", null, 0x30002),
                { EmbeddingBackend.Gpu },
                AllQualified,
                {},
            )
        val model = File("ocr-a.tflite")
        assertTrue(policy.gpuFor(model))
        policy.rejectGpu(model)
        repeat(5) { assertFalse(policy.gpuFor(model)) }
        assertTrue(policy.gpuFor(File("ocr-b.tflite")))
    }
}
