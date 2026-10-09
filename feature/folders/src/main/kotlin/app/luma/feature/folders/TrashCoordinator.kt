package app.luma.feature.folders

import android.content.IntentSender
import app.luma.core.common.LumaError
import app.luma.core.data.api.TrashRepository
import app.luma.core.data.api.WriteAttempt
import app.luma.core.model.MediaId
import app.luma.core.model.UndoToken

/**
 * A MediaStore write that needs the system consent dialog. The screen launches [intentSender] with
 * `StartIntentSenderForResult` and reports the outcome with the same [ticket].
 */
public class PendingConsent(public val intentSender: IntentSender, public val ticket: Long)

internal enum class TrashOp {
    Trash,
    Restore,
    DeleteForever,
    Empty,
}

internal sealed interface TrashResult {
    data class Done(val op: TrashOp, val count: Int, val undo: UndoToken?) : TrashResult

    data class NeedsConsent(val request: PendingConsent) : TrashResult

    data class Failed(val error: LumaError) : TrashResult

    /** The user declined the system dialog: nothing changed, the selection stays. */
    data object Declined : TrashResult
}

/**
 * Wraps [TrashRepository]'s consent flow once, for every screen that trashes or restores. It
 * remembers which operation a ticket belongs to so the result can be reported after the system
 * dialog returns (the dialog can outlive a configuration change; the ViewModel keeps this).
 */
internal class TrashCoordinator(private val trash: TrashRepository) {
    private class Pending(val op: TrashOp, val count: Int)

    private val pending = HashMap<Long, Pending>()

    suspend fun trash(ids: List<MediaId>): TrashResult =
        trash.trash(ids).toResult(TrashOp.Trash, ids.size) { it }

    suspend fun restore(ids: List<MediaId>): TrashResult =
        trash.restore(ids).toResult(TrashOp.Restore, ids.size) { null }

    suspend fun deleteForever(ids: List<MediaId>): TrashResult =
        trash.deleteForever(ids).toResult(TrashOp.DeleteForever, ids.size) { null }

    suspend fun empty(count: Int): TrashResult =
        trash.empty().toResult(TrashOp.Empty, count) { null }

    /** Completes a consent request. Always tells the repository, so it can drop its own state. */
    suspend fun onConsent(ticket: Long, granted: Boolean): TrashResult {
        val op = synchronized(pending) { pending.remove(ticket) }
        val result = trash.onConsentResult(ticket, granted)
        if (op == null) return TrashResult.Failed(LumaError.NotFound)
        if (!granted) return TrashResult.Declined
        return result.toResult(op.op, op.count) { it }
    }

    suspend fun undo(token: UndoToken) = trash.undo(token)

    private fun <T> WriteAttempt<T>.toResult(
        op: TrashOp,
        count: Int,
        undoOf: (T) -> UndoToken?,
    ): TrashResult =
        when (this) {
            is WriteAttempt.Completed -> TrashResult.Done(op, count, undoOf(value))
            is WriteAttempt.NeedsConsent -> {
                synchronized(pending) { pending[ticket] = Pending(op, count) }
                TrashResult.NeedsConsent(PendingConsent(intentSender, ticket))
            }
            is WriteAttempt.Failed -> TrashResult.Failed(error)
        }
}

/** The snackbar a finished (or failed) trash operation earns; null while consent is pending. */
internal fun TrashResult.toMessage(): FolderMessage? =
    when (this) {
        is TrashResult.Done ->
            when (op) {
                TrashOp.Trash -> FolderMessage.Trashed(count, undo)
                TrashOp.Restore -> FolderMessage.Restored(count)
                TrashOp.DeleteForever -> FolderMessage.DeletedForever(count)
                TrashOp.Empty -> FolderMessage.TrashEmptied
            }
        is TrashResult.Failed -> FolderMessage.Failed(error)
        TrashResult.Declined -> FolderMessage.ConsentDeclined
        is TrashResult.NeedsConsent -> null
    }
