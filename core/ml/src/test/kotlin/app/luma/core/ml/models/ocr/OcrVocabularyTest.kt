package app.luma.core.ml.models.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrVocabularyTest {
    @Test
    fun parsesThePinnedShapeWithEscapesAndSurrogatePairs() {
        val json = """["blank","a","\"","\\","\u0041","\uD83D\uDE00","\n"," "]"""
        val vocabulary = OcrVocabulary.parse(json)
        assertEquals(8, vocabulary.size)
        assertEquals("blank", vocabulary[0])
        assertEquals("\"", vocabulary[2])
        assertEquals("\\", vocabulary[3])
        assertEquals("A", vocabulary[4])
        assertEquals("😀", vocabulary[5])
        assertEquals("\n", vocabulary[6])
        assertEquals(" ", vocabulary[7])
        assertTrue(OcrVocabulary.isValid(vocabulary))
    }

    @Test
    fun shapeCheckRejectsAVocabularyWithoutBlankFirstAndSpaceLast() {
        assertFalse(OcrVocabulary.isValid(listOf("a", " ")))
        assertFalse(OcrVocabulary.isValid(listOf("blank", "a", "b")))
        assertTrue(OcrVocabulary.isValid(listOf("blank", "a", " ")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMalformedJson() {
        OcrVocabulary.parse("""{"tokens": ["blank", " "]}""")
    }
}
