package app.luma.feature.editor.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoEditStateTest {
    private val clip = VideoEdit.initial(durationMs = 30_000L, frameStepMs = 33L)

    @Test
    fun initialCoversTheWholeClip() {
        assertTrue(clip.isFullClip)
        assertFalse(clip.isEdited)
        assertEquals(30_000L, clip.selectionMs)
    }

    @Test
    fun startClampsToTheMinimumSelection() {
        val e = clip.withStart(29_990L)
        assertEquals(29_800L, e.startMs)
        assertEquals(30_000L, e.endMs)
        assertEquals(VideoEdit.MinSelectionMs, e.selectionMs)
    }

    @Test
    fun endClampsToTheMinimumSelection() {
        val e = clip.withStart(5_000L).withEnd(5_001L)
        assertEquals(5_200L, e.endMs)
        assertEquals(5_000L, e.startMs)
    }

    @Test
    fun boundsNeverLeaveTheClip() {
        assertEquals(0L, clip.withStart(-1_000L).startMs)
        assertEquals(30_000L, clip.withEnd(99_000L).endMs)
    }

    @Test
    fun nudgeMovesOneMeasuredFrame() {
        val e = clip.withStart(1_000L).nudgeStart(2).nudgeEnd(-3)
        assertEquals(1_066L, e.startMs)
        assertEquals(29_901L, e.endMs)
    }

    @Test
    fun releaseSnapUsesTheFrameGrid() {
        val e = VideoEdit.clamp(30_000L, 33L, 1_010L, 29_990L, false).snapped()
        assertEquals(1_023L, e.startMs)
        assertEquals(29_997L, e.endMs)
    }

    @Test
    fun muteIsIndependentOfTheRange() {
        val e = clip.withMuted(true)
        assertTrue(e.muted)
        assertTrue(e.isEdited)
        assertTrue(e.isFullClip)
    }

    @Test
    fun historyUndoAndRedoRestoreExactRanges() {
        var h = VideoEditHistory(clip)
        h = h.push(clip.withStart(2_000L))
        h = h.push(h.present.withEnd(10_000L))
        assertEquals(2_000L, h.present.startMs)
        assertEquals(10_000L, h.present.endMs)
        h = h.undo()
        assertEquals(2_000L, h.present.startMs)
        assertEquals(30_000L, h.present.endMs)
        h = h.undo()
        assertEquals(0L, h.present.startMs)
        assertFalse(h.canUndo)
        h = h.redo()
        assertEquals(2_000L, h.present.startMs)
        h = h.redo()
        assertEquals(10_000L, h.present.endMs)
    }

    @Test
    fun pushingAnIdenticalEditDoesNotCreateAStep() {
        val h = VideoEditHistory(clip).push(clip)
        assertFalse(h.canUndo)
    }

    @Test
    fun sessionCommitsOneStepPerHandleDrag() {
        val session = VideoEditSession(clip)
        session.beginTrim()
        session.previewStart(990L)
        session.previewStart(1_980L)
        session.previewEnd(11_880L)
        session.endTrim()
        assertEquals(1, session.history.past.size)
        assertEquals(1_980L, session.edit.startMs)
        assertEquals(11_880L, session.edit.endMs)
        session.undo()
        assertEquals(0L, session.edit.startMs)
        assertEquals(30_000L, session.edit.endMs)
    }

    @Test
    fun draggingOneHandleDoesNotNudgeTheUntouchedEdge() {
        val session = VideoEditSession(clip)
        session.beginTrim()
        session.previewStart(1_010L)
        session.endTrim()
        assertEquals(1_023L, session.edit.startMs)
        assertEquals(30_000L, session.edit.endMs)
    }

    @Test
    fun resetReturnsToFullClipAndClearsMute() {
        val session = VideoEditSession(clip.withStart(3_000L).withMuted(true))
        session.reset()
        assertTrue(session.edit.isFullClip)
        assertFalse(session.edit.muted)
    }

    @Test
    fun clampRepairsAStoredDraftAgainstAShorterClip() {
        val e = VideoEdit.clamp(10_000L, 33L, 9_000L, 30_000L, true)
        assertEquals(9_000L, e.startMs)
        assertEquals(10_000L, e.endMs)
        assertTrue(e.muted)
    }

    @Test
    fun draftCodecRoundTripsAndRejectsNewerVersions() {
        val draft =
            VideoEditDraft(fingerprint = "fp:1", startMs = 1_200L, endMs = 8_400L, muted = true)
        assertEquals(draft, VideoDraftCodec.decode(VideoDraftCodec.encode(draft)))
        assertNull(
            VideoDraftCodec.decode(
                "{\"v\":99,\"fingerprint\":\"x\",\"startMs\":0,\"endMs\":1,\"muted\":false}"
            )
        )
        assertNull(VideoDraftCodec.decode("not json"))
    }
}
