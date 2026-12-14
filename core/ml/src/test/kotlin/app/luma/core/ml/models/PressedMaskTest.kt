package app.luma.core.ml.models

import org.junit.Assert.assertTrue
import org.junit.Test

class PressedMaskTest {
    @Test
    fun prefersWholeSubjectOverDetailAndRejectsUnrelatedIslands() {
        val masks = FloatArray(300) { -4f }
        masks[55] = 4f
        for (y in 3..7) for (x in 3..7) masks[100 + y * 10 + x] = 4f
        masks[101] = 4f
        masks[102] = -0.01f
        masks[123] = -0.2f
        masks[201] = 4f
        val result = selectPressedMask(masks, 10, floatArrayOf(.9f, .85f, .99f), .55f, .55f)
        assertTrue(result.logits[33] > 0)
        assertTrue(result.logits[1] < 0)
        assertTrue(result.logits[2] < -1f)
        assertTrue(result.logits[23] == -0.2f)
    }

    @Test
    fun backgroundWrappingTheFrameIsNotASubject() {
        val mask = FloatArray(100) { if (it in 40..59) -4f else 4f }
        for (i in 40..59) if (i % 10 in listOf(0, 9)) mask[i] = 4f
        assertTrue(selectPressedMask(mask, 10, null, .1f, .1f).logits.all { it < 0 })
    }
}
