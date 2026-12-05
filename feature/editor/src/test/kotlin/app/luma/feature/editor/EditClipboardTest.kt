package app.luma.feature.editor

import app.luma.feature.editor.recipe.AdjustParam
import app.luma.feature.editor.recipe.EditHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Copy/paste is the batch workflow: one photo's light, colour and detail land on the next photo as
 * a single undo step, and nothing about a crop or a markup stroke crosses over.
 */
class EditClipboardTest {
    private fun session() = EditorSession(srcW = 400, srcH = 300, initial = EditHistory())

    @Test
    fun pastingCarriesEveryAdjustmentAndIsOneUndoStep() {
        val source = session()
        source.beginManipulation()
        source.setAdjust(AdjustParam.Exposure, 0.4f)
        source.setAdjust(AdjustParam.Whites, -0.3f)
        source.setAdjust(AdjustParam.Vibrance, 0.25f)
        source.endManipulation()
        val copied = source.adjustmentsSnapshot()

        val target = session()
        assertFalse(target.history.canUndo)
        target.applyAdjustments(copied)
        assertEquals(0.4f, target.adjust(AdjustParam.Exposure), 0f)
        assertEquals(-0.3f, target.adjust(AdjustParam.Whites), 0f)
        assertEquals(0.25f, target.adjust(AdjustParam.Vibrance), 0f)

        target.undo()
        assertEquals(0f, target.adjust(AdjustParam.Exposure), 0f)
        assertEquals(0f, target.adjust(AdjustParam.Whites), 0f)
        assertEquals(0f, target.adjust(AdjustParam.Vibrance), 0f)
    }

    @Test
    fun pastingTheSameValuesAddsNoHistoryStep() {
        val source = session()
        source.beginManipulation()
        source.setAdjust(AdjustParam.Contrast, 0.2f)
        source.endManipulation()
        val copied = source.adjustmentsSnapshot()

        val target = session()
        target.applyAdjustments(copied)
        val afterFirst = target.history
        target.applyAdjustments(copied)
        assertTrue(afterFirst === target.history)
    }

    @Test
    fun copyingNeutralEditsLeavesNothingToPaste() {
        val clipboard = EditClipboard()
        val neutral = session()
        clipboard.copy(neutral.adjustmentsSnapshot(), "neutral.jpg")
        assertNull(clipboard.adjustments)
        assertNull(clipboard.sourceName)
        assertFalse(clipboard.hasEdits)
    }

    @Test
    fun copiedEditsRememberTheirSource() {
        val clipboard = EditClipboard()
        val source = session()
        source.beginManipulation()
        source.setAdjust(AdjustParam.Warmth, 0.15f)
        source.endManipulation()
        clipboard.copy(source.adjustmentsSnapshot(), "beach.jpg")
        assertTrue(clipboard.hasEdits)
        assertEquals("beach.jpg", clipboard.sourceName)
        assertEquals(0.15f, clipboard.adjustments!![AdjustParam.Warmth], 0f)
    }
}
