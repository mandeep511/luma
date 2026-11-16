package app.luma.core.data.action

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.TrashRepository
import app.luma.core.data.api.VaultRepository
import app.luma.core.data.api.VaultRestoreReport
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
 * The one write path both surfaces use. These tests pin the consequences that must not drift: trash
 * is reversible and keeps its token, consent grant/deny completes the same operation, a Locked
 * delete is permanent, and an unknown ticket is an error rather than a silent success.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhotoActionRunnerTest {
    private val context: Context by lazy { RuntimeEnvironment.getApplication() }
    private val trash = FakeTrash()
    private val vault = FakeVault()
    private val runner = PhotoActionRunner(trash, vault)

    @Test
    fun trashReachesTheRepositoryOnceAndKeepsItsUndoToken() = runTest {
        val ids = listOf(MediaId(4), MediaId(9))
        trash.trashAttempt = { WriteAttempt.Completed(UndoToken(31)) }

        val outcome = runner.trash(ids)

        assertEquals(PhotoActionOutcome.Trashed(2, UndoToken(31)), outcome)
        assertEquals(listOf(ids), trash.trashed)
    }

    @Test
    fun aTrashConsentGrantCompletesTheSameOperation() = runTest {
        trash.trashAttempt = { consent(ticket = 7) }
        val pending = runner.trash(listOf(MediaId(2), MediaId(3)))
        assertEquals(7L, (pending as PhotoActionOutcome.NeedsConsent).request.ticket)

        trash.consentAttempt = WriteAttempt.Completed(UndoToken(44))
        val done = runner.onConsent(ticket = 7, granted = true)

        assertEquals(PhotoActionOutcome.Trashed(2, UndoToken(44)), done)
        assertEquals(listOf(7L to true), trash.consentResults)
    }

    @Test
    fun aDeclinedConsentChangesNothingAndTellsTheRepository() = runTest {
        trash.trashAttempt = { consent(ticket = 8) }
        runner.trash(listOf(MediaId(1)))

        val result = runner.onConsent(ticket = 8, granted = false)

        assertEquals(PhotoActionOutcome.Declined, result)
        assertEquals(listOf(8L to false), trash.consentResults)
    }

    @Test
    fun anUnknownTicketIsAnErrorRatherThanASilentSuccess() = runTest {
        assertEquals(PhotoActionOutcome.Failed(LumaError.NotFound), runner.onConsent(99, true))
    }

    @Test
    fun moveInReturnsTheMovedCountAndUndo() = runTest {
        vault.moveInAttempt = {
            WriteAttempt.Completed(app.luma.core.data.api.VaultMoveResult(1, 0, UndoToken(12)))
        }

        val outcome = runner.moveToLocked(listOf(MediaId(5)))

        assertEquals(PhotoActionOutcome.MovedToLocked(1, 0, UndoToken(12)), outcome)
    }

    @Test
    fun aRefusedMoveIsAMoveFailureNotAGenericWriteFailure() = runTest {
        vault.moveInAttempt = { WriteAttempt.Failed(LumaError.NoSpace) }

        val outcome = runner.moveToLocked(listOf(MediaId(5)))

        assertEquals(PhotoActionOutcome.MoveFailed(LumaError.NoSpace), outcome)
    }

    @Test
    fun aThrownMoveIsNamedRatherThanLost() = runTest {
        vault.moveInAttempt = { throw IllegalStateException("writer unavailable") }

        val outcome = runner.moveToLocked(listOf(MediaId(5)))

        assertTrue(outcome is PhotoActionOutcome.MoveFailed)
    }

    @Test
    fun moveInConsentGrantCompletesThroughTheVault() = runTest {
        vault.moveInAttempt = { consent(ticket = 21) }
        val pending = runner.moveToLocked(listOf(MediaId(5)))
        assertEquals(21L, (pending as PhotoActionOutcome.NeedsConsent).request.ticket)

        vault.moveConsentAttempt = {
            WriteAttempt.Completed(app.luma.core.data.api.VaultMoveResult(1, 0, UndoToken(13)))
        }
        val done = runner.onConsent(ticket = 21, granted = true)

        assertEquals(PhotoActionOutcome.MovedToLocked(1, 0, UndoToken(13)), done)
        assertEquals(listOf(21L to true), vault.moveConsentResults)
    }

    @Test
    fun moveOutAndLockedDeleteAreTerminal() = runTest {
        vault.moveOutResult = Outcome.Success(2)
        vault.deleteResult = Outcome.Success(2)

        assertEquals(
            PhotoActionOutcome.MovedOutOfLocked(2),
            runner.moveOutOfLocked(listOf(MediaId(1))),
        )
        assertEquals(
            PhotoActionOutcome.DeletedFromLocked(2),
            runner.deleteFromLocked(listOf(MediaId(1), MediaId(2))),
        )
    }

    @Test
    fun undoForwardsTheExactTokens() = runTest {
        assertTrue(runner.undoTrash(UndoToken(77)) is Outcome.Success)
        assertTrue(runner.undoVault(UndoToken(78)) is Outcome.Success)
        assertEquals(listOf(UndoToken(77)), trash.undone)
        assertEquals(listOf(UndoToken(78)), vault.undone)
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

    private class FakeVault : VaultRepository {
        var moveInAttempt: () -> WriteAttempt<app.luma.core.data.api.VaultMoveResult> = {
            WriteAttempt.Completed(app.luma.core.data.api.VaultMoveResult(1, 0, UndoToken(2)))
        }
        var moveConsentAttempt: () -> WriteAttempt<app.luma.core.data.api.VaultMoveResult> = {
            WriteAttempt.Completed(app.luma.core.data.api.VaultMoveResult(1, 0, UndoToken(3)))
        }
        var moveOutResult: Outcome<Int> = Outcome.Success(0)
        var deleteResult: Outcome<Int> = Outcome.Success(0)
        val moveConsentResults = mutableListOf<Pair<Long, Boolean>>()
        val undone = mutableListOf<UndoToken>()

        override fun observeCount(): Flow<Int> = emptyFlow()

        override suspend fun moveIn(
            ids: List<MediaId>
        ): WriteAttempt<app.luma.core.data.api.VaultMoveResult> = moveInAttempt()

        override suspend fun onMoveConsent(
            ticket: Long,
            granted: Boolean,
        ): WriteAttempt<app.luma.core.data.api.VaultMoveResult> {
            moveConsentResults += ticket to granted
            return moveConsentAttempt()
        }

        override suspend fun moveOut(ids: List<MediaId>): Outcome<Int> = moveOutResult

        override suspend fun delete(ids: List<MediaId>): Outcome<Int> = deleteResult

        override suspend fun undo(token: UndoToken): Outcome<Unit> {
            undone += token
            return Outcome.Success(Unit)
        }

        override suspend fun prepareShare(ids: List<MediaId>): Outcome<List<String>> =
            Outcome.Success(emptyList())

        override suspend fun purgeShareCache() = Unit

        override suspend fun restoreAll(): VaultRestoreReport =
            VaultRestoreReport(0, 0, 0, emptyList())

        override suspend fun recover() = Unit
    }
}
