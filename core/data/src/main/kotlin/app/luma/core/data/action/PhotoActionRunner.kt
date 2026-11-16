package app.luma.core.data.action

import android.content.IntentSender
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.TrashRepository
import app.luma.core.data.api.VaultRepository
import app.luma.core.data.api.WriteAttempt
import app.luma.core.model.MediaId
import app.luma.core.model.UndoToken
import kotlinx.coroutines.CancellationException

/** A system consent dialog the surface must launch for [ticket]. */
class PhotoConsentRequest(val intentSender: IntentSender, val ticket: Long)

/**
 * The one execution path for the photo actions that write. The grid batch bar and the viewer both
 * call this, so trash, Move to Locked and Move out of Locked cannot diverge in consent handling,
 * cancellation or the Undo token they return.
 *
 * [TrashRepository] and [VaultRepository] own the writes and their crash-safe state; this class
 * only owns the small in-memory bookkeeping a configuration change needs: which pending ticket
 * belonged to which operation and how many photos it covered. A process death loses that map just
 * as the repositories lose their own pending tickets; the catalog is reconciled on the next sync.
 *
 * Threading: main-safe (the repositories do their I/O off the main thread). Every method returns at
 * once when called from a coroutine; expected failures are outcomes, cancellation propagates.
 */
class PhotoActionRunner(
    private val trash: TrashRepository,
    private val vault: VaultRepository,
) {
    private sealed interface Pending {
        val count: Int

        class Trash(override val count: Int) : Pending

        class MoveIn(override val count: Int) : Pending
    }

    private val pending = HashMap<Long, Pending>()

    /** Trash [ids] reversibly. The result carries the token Undo needs. */
    suspend fun trash(ids: List<MediaId>): PhotoActionOutcome {
        val outcome =
            when (val attempt = trash.trash(ids)) {
                is WriteAttempt.Completed -> PhotoActionOutcome.Trashed(ids.size, attempt.value)
                is WriteAttempt.NeedsConsent -> {
                    synchronized(pending) { pending[attempt.ticket] = Pending.Trash(ids.size) }
                    PhotoActionOutcome.NeedsConsent(
                        PhotoConsentRequest(attempt.intentSender, attempt.ticket)
                    )
                }
                is WriteAttempt.Failed -> PhotoActionOutcome.Failed(attempt.error)
            }
        log("trash", ids, outcome)
        return outcome
    }

    /** A Locked permanent delete. Never undoable; the surface confirms it first. */
    suspend fun deleteFromLocked(ids: List<MediaId>): PhotoActionOutcome {
        val outcome =
            try {
                when (val result = vault.delete(ids)) {
                    is Outcome.Success -> PhotoActionOutcome.DeletedFromLocked(result.value)
                    is Outcome.Failure -> PhotoActionOutcome.Failed(result.error)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                PhotoActionOutcome.Failed(vaultFailure(t))
            }
        log("delete-locked", ids, outcome)
        return outcome
    }

    /** A move into Locked, including the source-delete consent handshake. */
    suspend fun moveToLocked(ids: List<MediaId>): PhotoActionOutcome {
        val outcome =
            try {
                when (val attempt = vault.moveIn(ids)) {
                    is WriteAttempt.Completed -> attempt.value.toOutcome()
                    is WriteAttempt.NeedsConsent -> {
                        synchronized(pending) { pending[attempt.ticket] = Pending.MoveIn(ids.size) }
                        PhotoActionOutcome.NeedsConsent(
                            PhotoConsentRequest(attempt.intentSender, attempt.ticket)
                        )
                    }
                    is WriteAttempt.Failed -> PhotoActionOutcome.MoveFailed(attempt.error)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                // A move that could not land (a starved catalog writer, a full disk) is a failure,
                // not a no-op: say so once and leave the photo exactly where it was.
                PhotoActionOutcome.MoveFailed(vaultFailure(t))
            }
        log("move-in", ids, outcome)
        return outcome
    }

    /** A move out of Locked. The surface confirms it first. */
    suspend fun moveOutOfLocked(ids: List<MediaId>): PhotoActionOutcome {
        val outcome =
            try {
                when (val result = vault.moveOut(ids)) {
                    is Outcome.Success -> PhotoActionOutcome.MovedOutOfLocked(result.value)
                    is Outcome.Failure -> PhotoActionOutcome.MoveFailed(result.error)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                PhotoActionOutcome.MoveFailed(vaultFailure(t))
            }
        log("move-out", ids, outcome)
        return outcome
    }

    /** The user answered the system dialog opened for [ticket]. Always tells the repository. */
    suspend fun onConsent(ticket: Long, granted: Boolean): PhotoActionOutcome {
        val operation =
            synchronized(pending) { pending.remove(ticket) }
                ?: return PhotoActionOutcome.Failed(LumaError.NotFound).also {
                    log("consent-unknown", emptyList(), it)
                }
        val outcome =
            when (operation) {
                is Pending.Trash -> {
                    val attempt = trash.onConsentResult(ticket, granted)
                    if (!granted)
                        return PhotoActionOutcome.Declined.also {
                            log("trash-declined", emptyList(), it)
                        }
                    when (attempt) {
                        is WriteAttempt.Completed ->
                            PhotoActionOutcome.Trashed(operation.count, attempt.value)
                        is WriteAttempt.NeedsConsent -> {
                            // A provider may chain a second request (per-item legacy deletes).
                            synchronized(pending) {
                                pending[attempt.ticket] = Pending.Trash(operation.count)
                            }
                            PhotoActionOutcome.NeedsConsent(
                                PhotoConsentRequest(attempt.intentSender, attempt.ticket)
                            )
                        }
                        is WriteAttempt.Failed -> PhotoActionOutcome.Failed(attempt.error)
                    }
                }
                is Pending.MoveIn ->
                    try {
                        when (val attempt = vault.onMoveConsent(ticket, granted)) {
                            is WriteAttempt.Completed ->
                                if (!granted) PhotoActionOutcome.Declined
                                else attempt.value.toOutcome()
                            is WriteAttempt.NeedsConsent -> {
                                synchronized(pending) { pending[attempt.ticket] = operation }
                                PhotoActionOutcome.NeedsConsent(
                                    PhotoConsentRequest(attempt.intentSender, attempt.ticket)
                                )
                            }
                            is WriteAttempt.Failed ->
                                PhotoActionOutcome.MoveFailed(attempt.error)
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        PhotoActionOutcome.MoveFailed(vaultFailure(t))
                    }
            }
        log("consent", emptyList(), outcome)
        return outcome
    }

    suspend fun undoTrash(token: UndoToken): Outcome<Unit> = trash.undo(token)

    suspend fun undoVault(token: UndoToken): Outcome<Unit> = vault.undo(token)

    /**
     * One line per write, so a device walk can read what happened without a debugger. Deliberately
     * ids and counts only: no pixels, no titles, no paths.
     */
    private fun log(action: String, ids: List<MediaId>, outcome: PhotoActionOutcome) {
        val detail =
            when (outcome) {
                is PhotoActionOutcome.Trashed ->
                    "trashed=${outcome.count} undo=${outcome.undo != null}"
                is PhotoActionOutcome.MovedToLocked ->
                    "moved=${outcome.moved} skipped=${outcome.skippedVideos} undo=${outcome.undo != null}"
                is PhotoActionOutcome.MovedOutOfLocked -> "movedOut=${outcome.moved}"
                is PhotoActionOutcome.DeletedFromLocked -> "deleted=${outcome.deleted}"
                is PhotoActionOutcome.NeedsConsent ->
                    "needsConsent ticket=${outcome.request.ticket}"
                PhotoActionOutcome.Declined -> "declined"
                is PhotoActionOutcome.MoveFailed ->
                    "moveFailed=${outcome.error::class.simpleName}"
                is PhotoActionOutcome.Failed -> "failed=${outcome.error::class.simpleName}"
            }
        android.util.Log.i(TAG, "$action ids=${ids.size} -> $detail")
    }

    private fun app.luma.core.data.api.VaultMoveResult.toOutcome(): PhotoActionOutcome =
        PhotoActionOutcome.MovedToLocked(moved, skippedVideos, undo)

    /** A move that could not land is a named failure, never a silent no-op. */
    private fun vaultFailure(t: Throwable): LumaError =
        when {
            t is android.database.sqlite.SQLiteFullException -> LumaError.NoSpace
            t.message?.contains("SQLITE_FULL", ignoreCase = true) == true -> LumaError.NoSpace
            t.message?.contains("disk is full", ignoreCase = true) == true -> LumaError.NoSpace
            else -> LumaError.Io(t.message)
        }

    private companion object {
        const val TAG = "LumaActions"
    }
}

/** The terminal (or consent-pending) result of one photo action. */
sealed interface PhotoActionOutcome {
    data class Trashed(val count: Int, val undo: UndoToken?) : PhotoActionOutcome

    data class MovedToLocked(
        val moved: Int,
        val skippedVideos: Int,
        val undo: UndoToken?,
    ) : PhotoActionOutcome

    data class MovedOutOfLocked(val moved: Int) : PhotoActionOutcome

    data class DeletedFromLocked(val deleted: Int) : PhotoActionOutcome

    data class NeedsConsent(val request: PhotoConsentRequest) : PhotoActionOutcome

    /** The user declined the system dialog: nothing changed. */
    data object Declined : PhotoActionOutcome

    data class MoveFailed(val error: LumaError) : PhotoActionOutcome

    data class Failed(val error: LumaError) : PhotoActionOutcome
}
