package app.luma.core.ml.pipeline

import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrEngineTest {
    @Test
    fun densePageReusesFourBuffersInReadingOrderIncludingTail() {
        val seen = mutableSetOf<FloatArray>()
        val order = mutableListOf<Int>()
        withOcrBatches(63, 16) { start, count, buffers ->
            for (i in 0 until count) {
                seen.add(buffers[i])
                order.add(start + i)
            }
        }
        assertEquals((0 until 63).toList(), order)
        assertEquals(4, seen.size)
    }

    @Test
    fun cancellationReturnsEvenUnprocessedInputs() {
        val held = mutableSetOf<FloatArray>()
        val failure = runCatching {
            withOcrBatches(64, 37) { _, _, inputs ->
                held.addAll(inputs)
                throw CancellationException()
            }
        }
        assertTrue(failure.exceptionOrNull() is CancellationException)
        withOcrBatches(4, 37) { _, _, inputs -> assertEquals(held, inputs.toSet()) }
    }
}
