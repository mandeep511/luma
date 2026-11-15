package app.luma.core.ml.models.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrWordBoxesTest {
    private val vocabulary = listOf("blank", "a", "b", "c", " ", ".")

    private fun probabilities(vararg ids: Int): FloatArray = probabilitiesFor(vocabulary.size, *ids)

    private fun probabilitiesFor(classes: Int, vararg ids: Int): FloatArray {
        val out = FloatArray(ids.size * classes)
        for (t in ids.indices) out[t * classes + ids[t]] = 0.9f
        return out
    }

    private val unitQuad = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)

    @Test
    fun bucketsOnTheSpaceTokenAndProjectsTheStepSpan() {
        // "ab c": a@0, b@1, space@2, c@3 over 4 steps.
        val result = OcrCtc.decode(probabilities(1, 2, 4, 3), 4, vocabulary.size, vocabulary)
        assertEquals("ab c", result.text)
        val words =
            OcrWordBoxes.build(result, vocabulary, steps = 4, timeScale = 1f, quad = unitQuad)
        assertEquals(2, words.size)
        assertEquals("ab", result.text.substring(words[0].start, words[0].end))
        assertEquals(0f, words[0].box.left, 0f)
        assertEquals(0.5f, words[0].box.right, 1e-6f)
        assertEquals("c", result.text.substring(words[1].start, words[1].end))
        assertEquals(0.75f, words[1].box.left, 1e-6f)
        assertEquals(1f, words[1].box.right, 1e-6f)
        assertEquals(0.9f, words[1].confidence, 1e-6f)
    }

    @Test
    fun rightPaddingCompressesTheWordSpan() {
        // "ab c" then blanks: the line occupies the first half of the recognizer's timesteps.
        val result =
            OcrCtc.decode(probabilities(1, 2, 4, 3, 0, 0, 0, 0), 8, vocabulary.size, vocabulary)
        val unpadded =
            OcrWordBoxes.build(result, vocabulary, steps = 8, timeScale = 1f, quad = unitQuad)
        assertEquals(0.25f, unpadded[0].box.right, 1e-6f)

        // timeScale 2 == only half the recognizer width carried the line: steps double.
        val padded =
            OcrWordBoxes.build(result, vocabulary, steps = 8, timeScale = 2f, quad = unitQuad)
        assertEquals(0.5f, padded[0].box.right, 1e-6f)
        assertEquals(1f, padded[1].box.right, 1e-6f)
    }

    @Test
    fun punctuationOnlyRunsAreNotWords() {
        // ". a": a punctuation token, a space, then a word.
        val result = OcrCtc.decode(probabilities(5, 4, 1), 3, vocabulary.size, vocabulary)
        val words =
            OcrWordBoxes.build(result, vocabulary, steps = 3, timeScale = 1f, quad = unitQuad)
        assertEquals(1, words.size)
        assertEquals("a", result.text.substring(words[0].start, words[0].end))
    }

    @Test
    fun aRotatedTallLineMapsWordsDownTheQuad() {
        val result = OcrCtc.decode(probabilities(1, 2, 4, 3), 4, vocabulary.size, vocabulary)
        // TL(0.4,0.1) TR(0.5,0.1) BR(0.5,0.9) BL(0.4,0.9): a tall line rotated before recognition.
        val tall = floatArrayOf(0.4f, 0.1f, 0.5f, 0.1f, 0.5f, 0.9f, 0.4f, 0.9f)
        val words =
            OcrWordBoxes.build(
                result,
                vocabulary,
                steps = 4,
                timeScale = 1f,
                quad = tall,
                rotated = true,
            )
        assertEquals(0.4f, words[0].box.left, 1e-6f)
        assertEquals(0.5f, words[0].box.right, 1e-6f)
        assertEquals(0.1f, words[0].box.top, 1e-6f)
        assertEquals(0.5f, words[0].box.bottom, 1e-6f)
        assertEquals(0.7f, words[1].box.top, 1e-6f)
        assertEquals(0.9f, words[1].box.bottom, 1e-6f)
    }

    @Test
    fun noSpaceTokenIsOneWordAndADegenerateQuadYieldsNone() {
        val noSpace = listOf("blank", "a", "b", "c")
        val flat = OcrCtc.decode(probabilitiesFor(noSpace.size, 1, 2), 2, noSpace.size, noSpace)
        val one = OcrWordBoxes.build(flat, noSpace, steps = 2, timeScale = 1f, quad = unitQuad)
        assertEquals(1, one.size)
        assertEquals("ab", flat.text.substring(one[0].start, one[0].end))

        val spaced = OcrCtc.decode(probabilities(1, 2), 2, vocabulary.size, vocabulary)
        val degenerate = floatArrayOf(0.4f, 0.4f, 0.4f, 0.4f, 0.4f, 0.4f, 0.4f, 0.4f)
        assertTrue(
            OcrWordBoxes.build(
                    spaced,
                    vocabulary,
                    steps = 2,
                    timeScale = 1f,
                    quad = degenerate,
                )
                .isEmpty()
        )
    }
}
