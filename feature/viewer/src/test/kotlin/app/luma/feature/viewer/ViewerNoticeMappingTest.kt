package app.luma.feature.viewer

import app.luma.core.common.LumaError
import app.luma.core.data.action.PhotoActionOutcome
import app.luma.core.model.UndoToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The viewer's half of the action consequence: a reversible trash or move must offer Undo with the
 * exact token, a permanent Locked delete must not, and a refused write changes nothing.
 */
class ViewerNoticeMappingTest {
    @Test
    fun trashShowsUndoWithTheTrashToken() {
        val notice = PhotoActionOutcome.Trashed(1, UndoToken(31)).toViewerNotice()!!

        assertEquals(NoticeKind.Trashed, notice.kind)
        assertEquals(UndoRef.Trash(UndoToken(31)), notice.undo)
        assertTrue(PhotoActionOutcome.Trashed(1, UndoToken(31)).removedFromOrigin())
    }

    @Test
    fun moveToLockedShowsUndoWithTheVaultToken() {
        val notice = PhotoActionOutcome.MovedToLocked(1, 0, UndoToken(44)).toViewerNotice()!!

        assertEquals(NoticeKind.MovedToLocked, notice.kind)
        assertEquals(UndoRef.Vault(UndoToken(44)), notice.undo)
        assertTrue(PhotoActionOutcome.MovedToLocked(1, 0, null).removedFromOrigin())
    }

    @Test
    fun aLockedDeleteIsPermanentAndHasNoUndo() {
        val notice = PhotoActionOutcome.DeletedFromLocked(1).toViewerNotice()!!

        assertEquals(NoticeKind.DeletedFromLocked, notice.kind)
        assertNull(notice.undo)
        assertTrue(PhotoActionOutcome.DeletedFromLocked(1).removedFromOrigin())
    }

    @Test
    fun aSkippedVideoChangesNothing() {
        val outcome = PhotoActionOutcome.MovedToLocked(0, 1, null)

        assertEquals(NoticeKind.VideosNotMoved, outcome.toViewerNotice()!!.kind)
        assertFalse(outcome.removedFromOrigin())
    }

    @Test
    fun aDeclinedConsentSaysNothingChangedAndKeepsThePhoto() {
        val outcome = PhotoActionOutcome.Declined

        assertEquals(NoticeKind.NothingChanged, outcome.toViewerNotice()!!.kind)
        assertFalse(outcome.removedFromOrigin())
    }

    @Test
    fun anExpectedFailureCarriesItsErrorAndKeepsThePhoto() {
        val outcome = PhotoActionOutcome.Failed(LumaError.NoSpace)
        val notice = outcome.toViewerNotice()!!

        assertEquals(NoticeKind.Failed, notice.kind)
        assertEquals(LumaError.NoSpace, notice.error)
        assertFalse(outcome.removedFromOrigin())
    }

    @Test
    fun aRefusedMoveIsTheOneVaultMoveFailureNotice() {
        val outcome = PhotoActionOutcome.MoveFailed(LumaError.NoSpace)
        val notice = outcome.toViewerNotice()!!

        assertEquals(NoticeKind.VaultMoveFailed, notice.kind)
        assertEquals(LumaError.NoSpace, notice.error)
        assertFalse(outcome.removedFromOrigin())
    }
}
