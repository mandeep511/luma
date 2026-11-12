package app.luma.core.data.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentScoringTest {
    @Test
    fun physicalDocumentNeedsBothPositiveEvidenceAndSeparationFromScreenshots() {
        assertTrue(DocumentScoring.accept(score = 0.48f, margin = 0.12f))
        assertFalse("positive-looking screenshot, but equally close to ordinary photos", DocumentScoring.accept(0.48f, 0.01f))
        assertFalse("text in an ordinary photo is not enough", DocumentScoring.accept(0.25f, 0.20f))
        assertFalse(DocumentScoring.accept(Float.NaN, 0.2f))
        assertFalse(DocumentScoring.accept(0.5f, Float.NaN))
    }

    @Test
    fun aDetectedFaceVetoesADocumentLabel() {
        // A portrait can clear the text-probe threshold; the face is the deciding evidence.
        assertTrue(DocumentScoring.accept(score = 0.5f, margin = 0.15f, largestFaceArea = 0f))
        assertTrue(DocumentScoring.accept(0.5f, 0.15f, largestFaceArea = 0.01f))
        assertFalse(
            "a face covering >=2% of the frame is a people photo",
            DocumentScoring.accept(0.5f, 0.15f, largestFaceArea = 0.02f),
        )
        assertFalse(DocumentScoring.accept(0.5f, 0.15f, largestFaceArea = 0.25f))
    }

    @Test
    fun probesStaySpecificInsteadOfOneMushySentence() {
        assertEquals(2, DocumentScoring.POSITIVES.size)
        assertEquals(3, DocumentScoring.NEGATIVES.size)
        assertTrue(DocumentScoring.NEGATIVES.any { it.contains("portrait") })
    }

    @Test
    fun cosineUsesTheSharedEmbeddingDimensions() {
        val score = DocumentScoring.cosine(floatArrayOf(1f, 0f, 0f), floatArrayOf(0.5f, 0.5f, 1f))
        assertEquals(0.5f, score, 1e-6f)
    }
}
