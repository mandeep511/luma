package app.luma.core.ml.models.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrCtcTest {
    private val vocabulary = listOf("blank", "a", "b", "c", " ")

    /** One-hot 0.9 at the requested ids, zero elsewhere: argmax is unambiguous. */
    private fun probabilities(vararg ids: Int): FloatArray {
        val classes = vocabulary.size
        val out = FloatArray(ids.size * classes)
        for (t in ids.indices) out[t * classes + ids[t]] = 0.9f
        return out
    }

    @Test
    fun collapsesAdjacentRepeatsAndDropsBlank() {
        val decoded = OcrCtc.decode(probabilities(1, 1, 0, 2, 2, 1), 6, 5, vocabulary)
        assertEquals("aba", decoded.text)
        assertEquals(3, decoded.tokens.size)
        assertEquals(0.9f, decoded.confidence!!, 1e-6f)
    }

    @Test
    fun aBlankBetweenRepeatsKeepsBothCharacters() {
        val decoded = OcrCtc.decode(probabilities(1, 0, 1), 3, 5, vocabulary)
        assertEquals("aa", decoded.text)
    }

    @Test
    fun spacesAndTrailingSpaceAreKeptUntrimmed() {
        val decoded = OcrCtc.decode(probabilities(1, 4, 2, 4), 4, 5, vocabulary)
        assertEquals("a b ", decoded.text)
        // Steps and probabilities survive for word boxes: a@0, space@1, b@2, space@3.
        assertEquals(listOf(1, 4, 2, 4), decoded.tokens.toList())
        assertEquals(listOf(0, 1, 2, 3), decoded.tokenSteps.toList())
        assertEquals(0.9f, decoded.tokenProbabilities[0], 1e-6f)
    }

    @Test
    fun emptySelectionHasUndefinedConfidence() {
        val decoded = OcrCtc.decode(probabilities(0, 0, 0), 3, 5, vocabulary)
        assertEquals("", decoded.text)
        assertTrue(decoded.isEmpty)
        assertNull(decoded.confidence)
        assertTrue(decoded.tokenSteps.isEmpty())
        assertTrue(decoded.tokenProbabilities.isEmpty())
    }

    @Test
    fun nonFiniteProbabilitiesNeverWin() {
        val classes = vocabulary.size
        val probs = FloatArray(classes)
        probs[0] = Float.NaN
        probs[1] = 0.4f
        val decoded = OcrCtc.decode(probs, 1, classes, vocabulary)
        assertEquals("a", decoded.text)
    }
}
