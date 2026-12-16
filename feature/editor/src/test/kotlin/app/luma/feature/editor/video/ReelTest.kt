package app.luma.feature.editor.video

import org.junit.Assert.*
import org.junit.Test

class ReelTest {
    private val a = ReelClip("content://a", "A", 6000, false, 400, 1900)
    private val b = ReelClip("content://b", "B", 3000, true)

    @Test
    fun moveAndRemovePreserveSourceAndTrimmedDuration() {
        val reel = Reel(listOf(a, b), 1, dip = true)
        assertEquals(4500L, reel.extraMs)
        assertEquals(Reel(listOf(b, a), 0, dip = true), reel.move(0, 2))
        assertEquals(reel, reel.remove(1))
        assertEquals(Reel(), reel.remove(0).remove(1))
        assertEquals(2, reel.move(1, 2).primaryIndex)
        assertFalse(reel.clipAudio(true, true))
        assertTrue(reel.clipAudio(false, false))
    }

    @Test
    fun undoAndRestoreKeepTrackOrderAndMusic() {
        val session = VideoEditSession(VideoEdit.initial(3000))
        val reel = Reel(listOf(a, b), 2, ReelMusic("content://song", "Song", 30, 10000))
        session.setTreatment(VideoTreatment(reel = reel))
        session.undo()
        assertFalse(session.hasChanges)
        session.redo()
        val draft =
            VideoEditDraft(
                fingerprint = "fp",
                startMs = 0,
                endMs = 3000,
                muted = false,
                treatment = session.edit.treatment,
            )
        assertEquals(reel, VideoDraftCodec.decode(VideoDraftCodec.encode(draft))!!.treatment.reel)
    }
}
