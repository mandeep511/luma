package app.luma.feature.editor.recipe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EditHistoryTest {
    private fun step(turns: Int) =
        EditStep(recipe = EditRecipe(geometry = Geometry(quarterTurns = turns)))

    private fun adjust(v: Float) =
        EditStep(
            recipe = EditRecipe(adjustments = Adjustments.Neutral.with(AdjustParam.Exposure, v))
        )

    @Test
    fun pushUndoRedoOrder() {
        val s0 = EditStep()
        val h0 = EditHistory.startingAt(s0)
        assertFalse(h0.canUndo)
        assertFalse(h0.canRedo)

        val h3 = h0.push(step(1)).push(step(2)).push(step(3))
        assertEquals(step(3), h3.present)
        assertEquals(listOf(s0, step(1), step(2)), h3.past)
        assertTrue(h3.canUndo)

        val u1 = h3.undo()
        assertEquals(step(2), u1.present)
        assertEquals(listOf(step(3)), u1.future)
        val u2 = u1.undo()
        assertEquals(step(1), u2.present)
        assertEquals(listOf(step(2), step(3)), u2.future)
        assertTrue(u2.canRedo)

        val r1 = u2.redo()
        assertEquals(step(2), r1.present)
        assertEquals(listOf(step(3)), r1.future)
        assertEquals(listOf(s0, step(1)), r1.past)
        val r2 = r1.redo()
        assertEquals(h3, r2)
    }

    @Test
    fun pushingAnEqualStepIsANoOp() {
        val h = EditHistory().push(adjust(0.5f))
        assertSame(h, h.push(adjust(0.5f)))
        // Equal by value, not identity.
        val same =
            EditStep(
                EditRecipe(
                    adjustments =
                        Adjustments.of(FloatArray(Adjustments.Count).also { it[0] = 0.5f })
                )
            )
        assertSame(h, h.push(same))
    }

    @Test
    fun pushClearsRedo() {
        val h = EditHistory().push(step(1)).push(step(2)).undo()
        assertTrue(h.canRedo)
        val p = h.push(step(3))
        assertFalse(p.canRedo)
        assertEquals(step(3), p.present)
        assertEquals(listOf(EditStep(), step(1)), p.past)
    }

    @Test
    fun limitCapsThePastKeepingTheNewest() {
        var h = EditHistory(limit = 3)
        for (i in 1..6) h = h.push(adjust(i / 10f))
        assertEquals(3, h.past.size)
        assertEquals(listOf(adjust(0.3f), adjust(0.4f), adjust(0.5f)), h.past)
        assertEquals(adjust(0.6f), h.present)
        // Undo stops at the cap.
        repeat(5) { h = h.undo() }
        assertEquals(adjust(0.3f), h.present)
        assertFalse(h.canUndo)
        assertEquals(3, h.future.size)
    }

    @Test
    fun defaultLimit() {
        var h = EditHistory()
        for (i in 1..150) h = h.push(adjust(i / 1000f))
        assertEquals(EditHistory.DefaultLimit, h.past.size)
    }

    @Test
    fun undoOrRedoOnEmptyHistoryIsANoOp() {
        val h = EditHistory()
        assertSame(h, h.undo())
        assertSame(h, h.redo())
        val pushed = h.push(step(1))
        assertSame(pushed, pushed.redo())
        val undone = pushed.undo()
        assertSame(undone, undone.undo())
    }

    @Test
    fun aspectIsPartOfTheStep() {
        val a = EditStep(aspect = AspectChoice(RatioPreset.Square))
        val h = EditHistory().push(a)
        assertTrue(h.canUndo)
        assertEquals(AspectChoice(), h.undo().present.aspect)
    }
}
