package app.luma.feature.all

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.TrashRepository
import app.luma.core.data.api.WriteAttempt
import app.luma.core.model.MediaId
import app.luma.core.model.TrashItem
import app.luma.core.model.UndoToken
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The reversible trash handshake for All: every selected id reaches the repository once, failures
 * are reported instead of swallowed, consent grant/deny completes the same operation, and Undo
 * forwards the exact token.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AllTrashControllerTest {
    private val context: Context by lazy { RuntimeEnvironment.getApplication() }
    private val trash = FakeTrash()

    @Test
    fun everySelectedIdReachesTheTrashRepositoryOnce() = runTest {
        val ids = listOf(MediaId(4), MediaId(9), MediaId(12))
        trash.trashAttempt = { WriteAttempt.Completed(UndoToken(31)) }

        val result = AllTrashController(trash).trash(ids)

        assertEquals(AllTrashResult.Done(3, UndoToken(31)), result)
        assertEquals(listOf(ids), trash.trashed)
    }

    @Test
    fun aFailedWriteIsReportedTruthfully() = runTest {
        trash.trashAttempt = { WriteAttempt.Failed(LumaError.NoSpace) }

        val result = AllTrashController(trash).trash(listOf(MediaId(1)))

        assertEquals(AllTrashResult.Failed(LumaError.NoSpace), result)
    }

    @Test
    fun consentGrantCompletesTheSameOperationWithItsUndoToken() = runTest {
        val controller = AllTrashController(trash)
        trash.trashAttempt = { consent(ticket = 7) }

        val pending = controller.trash(listOf(MediaId(2), MediaId(3)))
        assertEquals(7L, (pending as AllTrashResult.NeedsConsent).request.ticket)

        trash.consentAttempt = WriteAttempt.Completed(UndoToken(44))
        val done = controller.onConsent(ticket = 7, granted = true)

        assertEquals(AllTrashResult.Done(2, UndoToken(44)), done)
        assertEquals(listOf(7L to true), trash.consentResults)
    }

    @Test
    fun consentDenialRestoresTheSelectionAndChangesNothing() = runTest {
        val controller = AllTrashController(trash)
        trash.trashAttempt = { consent(ticket = 8) }
        controller.trash(listOf(MediaId(1)))

        val result = controller.onConsent(ticket = 8, granted = false)

        assertEquals(AllTrashResult.Declined, result)
        assertEquals(listOf(8L to false), trash.consentResults)
    }

    @Test
    fun anUnknownTicketIsAnErrorRatherThanASilentSuccess() = runTest {
        val result = AllTrashController(trash).onConsent(ticket = 99, granted = true)

        assertEquals(AllTrashResult.Failed(LumaError.NotFound), result)
    }

    @Test
    fun undoForwardsTheExactToken() = runTest {
        val controller = AllTrashController(trash)

        val outcome = controller.undo(UndoToken(77))

        assertTrue(outcome is Outcome.Success)
        assertEquals(listOf(UndoToken(77)), trash.undone)
    }

    private fun consent(ticket: Long): WriteAttempt.NeedsConsent {
        val pending = PendingIntent.getActivity(context, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)
        return WriteAttempt.NeedsConsent(pending.intentSender, ticket)
    }

    private class FakeTrash : TrashRepository {
        var trashAttempt: (List<MediaId>) -> WriteAttempt<UndoToken> = {
            WriteAttempt.Completed(UndoToken(1))
        }
        var consentAttempt: WriteAttempt<UndoToken?> = WriteAttempt.Completed(null)
        val trashed = mutableListOf<List<MediaId>>()
        val consentResults = mutableListOf<Pair<Long, Boolean>>()
        val undone = mutableListOf<UndoToken>()

        override fun observeTrash(): Flow<List<TrashItem>> = emptyFlow()

        override fun observeCount(): Flow<Int> = emptyFlow()

        override suspend fun trash(ids: List<MediaId>): WriteAttempt<UndoToken> {
            trashed += ids
            return trashAttempt(ids)
        }

        override suspend fun restore(ids: List<MediaId>): WriteAttempt<Unit> =
            WriteAttempt.Completed(Unit)

        override suspend fun deleteForever(ids: List<MediaId>): WriteAttempt<Unit> =
            WriteAttempt.Completed(Unit)

        override suspend fun empty(): WriteAttempt<Unit> = WriteAttempt.Completed(Unit)

        override suspend fun onConsentResult(
            ticket: Long,
            granted: Boolean,
        ): WriteAttempt<UndoToken?> {
            consentResults += ticket to granted
            return consentAttempt
        }

        override suspend fun undo(token: UndoToken): Outcome<Unit> {
            undone += token
            return Outcome.Success(Unit)
        }
    }
}
