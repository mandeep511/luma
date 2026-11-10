package app.luma.feature.editor.data

import app.luma.core.model.NormBox
import app.luma.feature.editor.recipe.CropMath
import app.luma.feature.editor.recipe.Geometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameSuggestionMathTest {
    private val w = 4000
    private val h = 3000

    private fun face(l: Float, t: Float, size: Float = 0.06f) =
        FrameSubject(NormBox(l, t, l + size, t + size * 4f / 3f), SubjectKind.Face, 0.9f)

    @Test
    fun noSubjectsAndNoHorizonSuggestNothing() {
        assertTrue(
            FrameSuggestionMath.suggest(FrameAnalysis.Empty, w, h, Geometry(), null).isEmpty()
        )
    }

    @Test
    fun keepEveryoneContainsEveryFaceAtTheLockedRatio() {
        val faces = listOf(face(0.2f, 0.3f), face(0.45f, 0.35f), face(0.6f, 0.3f))
        val s =
            FrameSuggestionMath.suggest(FrameAnalysis(faces), w, h, Geometry(), lockedRatio = 1f)
        val keep = s.first { it.kind == SuggestionKind.KeepEveryone }
        val box = CropMath.fromNorm(keep.geometry.crop, w.toFloat(), h.toFloat())
        assertEquals(1f, box.w / box.h, 0.01f)
        for (f in faces) {
            assertTrue(f.box.left * w >= box.cx - box.w / 2f - 1f)
            assertTrue(f.box.right * w <= box.cx + box.w / 2f + 1f)
        }
        assertTrue(CropMath.fits(box, 0f, w.toFloat(), h.toFloat()))
    }

    @Test
    fun aSingleFaceOffersNoKeepEveryone() {
        val s =
            FrameSuggestionMath.suggest(
                FrameAnalysis(listOf(face(0.3f, 0.3f))),
                w,
                h,
                Geometry(),
                null,
            )
        assertTrue(s.none { it.kind == SuggestionKind.KeepEveryone })
        assertTrue(s.any { it.kind == SuggestionKind.Subject })
    }

    @Test
    fun compositionLevelsAMeasuredHorizon() {
        val s =
            FrameSuggestionMath.suggest(
                FrameAnalysis(emptyList(), horizonTiltDegrees = -2.5f),
                w,
                h,
                Geometry(),
                null,
            )
        val c = s.single { it.kind == SuggestionKind.Composition }
        assertEquals(2.5f, c.geometry.straighten, 1e-4f)
    }

    @Test
    fun lowConfidenceSubjectsAreIgnored() {
        val weak = FrameSubject(NormBox(0.3f, 0.3f, 0.4f, 0.45f), SubjectKind.Face, 0.2f)
        assertTrue(
            FrameSuggestionMath.suggest(FrameAnalysis(listOf(weak, weak)), w, h, Geometry(), null)
                .isEmpty()
        )
    }
}
