package app.luma.feature.editor

import app.luma.core.model.CommittedText
import app.luma.core.model.NormBox
import app.luma.core.model.OcrLine
import app.luma.feature.editor.data.CoverPlan
import app.luma.feature.editor.data.coverPlan
import app.luma.feature.editor.look.EditLooks
import app.luma.feature.editor.look.PhotoStats
import app.luma.feature.editor.look.backlightAuto
import app.luma.feature.editor.recipe.AdjustParam
import app.luma.feature.editor.recipe.EditHistory
import app.luma.feature.editor.recipe.RedactStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IndexedEditTest {
    private val line = OcrLine("address", NormBox(.1f, .2f, .7f, .25f), .08f)
    private val read = CommittedText("address", "v1", listOf(line, line))

    @Test
    fun evenWeakReadsGetOpaquePaddedCoversAndOneUndo() {
        val second = line.copy(box = NormBox(.9f, .4f, 1f, .8f))
        val plan = read.copy(lines = read.lines + second).coverPlan(400, 800) as CoverPlan.Ready
        assertEquals(2, plan.covers.size)
        val first = plan.covers.first()
        assertEquals(RedactStyle.Solid, first.style)
        assertEquals(.4f, first.cx, .0001f)
        assertEquals(.225f, first.cy, .0001f)
        assertTrue(first.w > .3f && first.w < .35f && first.h > .05f)
        assertTrue(plan.covers.last().h > .4f)
        val session = EditorSession(400, 800, EditHistory())
        assertEquals(2, session.addCovers(plan.covers))
        assertEquals(0, session.addCovers(plan.covers))
        session.undo()
        assertTrue(session.markup.isEmpty())
        session.redo()
        assertEquals(plan.covers, session.markup)
    }

    @Test
    fun legacyUnreadAndEmptyAreDistinctAndInvalidBatchesNeverPartiallyApply() {
        val legacy = read.copy(lines = emptyList())
        val empty = legacy.copy(text = "")
        val missing = listOf(null, legacy, empty).map { it.coverPlan(100, 200) }
        assertTrue(missing.all { it is CoverPlan.Unavailable })
        assertEquals(3, missing.distinct().size)
        val invalid = line.copy(box = NormBox(.6f, .2f, Float.NaN, .4f))
        for (batch in listOf(listOf(line, invalid), List(120) { line })) {
            assertTrue(read.copy(lines = batch).coverPlan(800, 400) is CoverPlan.Unavailable)
        }
    }

    @Test
    fun backlitPortraitAvoidsDarkeningShadowsAndPreservesBrightHighlights() {
        val scene = PhotoStats(.72f, .12f, .94f, .4f)
        val face = PhotoStats(.18f, .09f, .27f, .32f)
        val result = backlightAuto(scene, face)
        assertTrue(result.values[AdjustParam.Shadows] in 0.15f..0.28f)
        assertTrue(
            result.values[AdjustParam.Exposure] > EditLooks.auto(scene).values[AdjustParam.Exposure]
        )
        assertTrue(result.values[AdjustParam.Highlights] < 0f)
        assertEquals(EditLooks.auto(scene), backlightAuto(scene, scene))
        val dim = scene.copy(meanLuma = .38f, p90Luma = .55f)
        assertEquals(EditLooks.auto(dim), backlightAuto(dim, face))
    }
}
