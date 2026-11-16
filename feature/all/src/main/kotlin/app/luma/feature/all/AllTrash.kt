package app.luma.feature.all

import android.app.Activity
import android.content.IntentSender
import android.content.res.Resources
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.TrashRepository
import app.luma.core.data.api.WriteAttempt
import app.luma.core.model.MediaId
import app.luma.core.model.UndoToken
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaSnackbarResult
import app.luma.designsystem.component.LumaSnackbarTone
import java.text.NumberFormat
import kotlinx.coroutines.flow.Flow

/**
 * A MediaStore trash write that needs the system consent dialog. The screen launches
 * [intentSender] and reports the outcome with the same [ticket].
 */
class PendingConsent(public val intentSender: IntentSender, public val ticket: Long)

/** The outcome of one reversible trash command, before it becomes user-facing copy. */
internal sealed interface AllTrashResult {
    data class Done(val count: Int, val undo: UndoToken?) : AllTrashResult

    data class NeedsConsent(val request: PendingConsent) : AllTrashResult

    data class Failed(val error: LumaError) : AllTrashResult

    /** The user declined the system dialog: nothing changed, the selection stays. */
    data object Declined : AllTrashResult
}

/**
 * Wraps [TrashRepository]'s consent handshake for All. The system dialog can outlive a configuration
 * change, so the ViewModel keeps this object and the ticket identifies the operation on return.
 *
 * All never deletes permanently: [trash] always uses the reversible store (system trash or the
 * Gallery-managed mirror), and [undo] restores exactly what that token moved.
 */
internal class AllTrashController(private val trash: TrashRepository) {
    private val pending = HashMap<Long, Int>()

    /**
     * Trash size, for screens that must re-read the library when another page restores, empties or
     * permanently deletes. All does not own the trash rows, so it cannot assume it is the only
     * writer.
     */
    val trashCount: Flow<Int> = trash.observeCount()

    suspend fun trash(ids: List<MediaId>): AllTrashResult =
        when (val attempt = trash.trash(ids)) {
            is WriteAttempt.Completed -> AllTrashResult.Done(ids.size, attempt.value)
            is WriteAttempt.NeedsConsent -> {
                synchronized(pending) { pending[attempt.ticket] = ids.size }
                AllTrashResult.NeedsConsent(PendingConsent(attempt.intentSender, attempt.ticket))
            }
            is WriteAttempt.Failed -> AllTrashResult.Failed(attempt.error)
        }

    /** Completes the consent dialog opened for [ticket]. Always tells the repository. */
    suspend fun onConsent(ticket: Long, granted: Boolean): AllTrashResult {
        val count = synchronized(pending) { pending.remove(ticket) }
        val result = trash.onConsentResult(ticket, granted)
        if (count == null) return AllTrashResult.Failed(LumaError.NotFound)
        if (!granted) return AllTrashResult.Declined
        return when (result) {
            is WriteAttempt.Completed -> AllTrashResult.Done(count, result.value)
            is WriteAttempt.NeedsConsent -> {
                // A provider may chain a second request (per-item legacy deletes). Keep the count.
                synchronized(pending) { pending[result.ticket] = count }
                AllTrashResult.NeedsConsent(PendingConsent(result.intentSender, result.ticket))
            }
            is WriteAttempt.Failed -> AllTrashResult.Failed(result.error)
        }
    }

    suspend fun undo(token: UndoToken): Outcome<Unit> = trash.undo(token)
}

/**
 * One-shot feedback after a trash command. Reversible operations carry the token their Undo needs;
 * the screen only forwards the tap to `AllViewModel.undo`.
 */
internal sealed interface AllMessage {
    data class Trashed(val count: Int, val undo: UndoToken?) : AllMessage

    /** The system consent dialog was declined: nothing changed. */
    data object ConsentDeclined : AllMessage

    data class MovedToLocked(
        val count: Int,
        val skippedVideos: Int,
        val undo: UndoToken?,
    ) : AllMessage

    data class MovedOut(val count: Int) : AllMessage

    data class DeletedFromLocked(val count: Int) : AllMessage

    data object VideosNotMoved : AllMessage

    /**
     * A vault move failed and changed nothing. [LumaError.NoSpace] earns its own line because the
     * photo stays put for a reason the owner can act on (space), not because of a bug.
     */
    data class MoveFailed(val error: LumaError) : AllMessage

    data class Failed(val error: LumaError) : AllMessage
}

/** The snackbar copy a finished trash command earns; null while consent is still pending. */
internal fun AllTrashResult.toMessage(): AllMessage? =
    when (this) {
        is AllTrashResult.Done -> AllMessage.Trashed(count, undo)
        AllTrashResult.Declined -> AllMessage.ConsentDeclined
        is AllTrashResult.Failed -> AllMessage.Failed(error)
        is AllTrashResult.NeedsConsent -> null
    }

internal class RenderedMessage(
    val text: String,
    val actionLabel: String?,
    val tone: LumaSnackbarTone = LumaSnackbarTone.Neutral,
)

private fun Resources.plural(id: Int, n: Int): String =
    getQuantityString(id, n, NumberFormat.getInstance().format(n))

internal fun AllMessage.render(res: Resources): RenderedMessage =
    when (this) {
        is AllMessage.Trashed ->
            RenderedMessage(
                res.plural(R.plurals.all_msg_trashed, count),
                if (undo != null) res.getString(R.string.all_undo) else null,
            )
        AllMessage.ConsentDeclined ->
            RenderedMessage(res.getString(R.string.all_msg_consent_declined), null)
        is AllMessage.MovedToLocked ->
            RenderedMessage(
                res.plural(R.plurals.all_locked_msg_moved_in, count),
                if (undo != null) res.getString(R.string.all_undo) else null,
            )
        is AllMessage.MovedOut ->
            RenderedMessage(
                res.plural(R.plurals.all_locked_msg_moved_out, count),
                null,
            )
        is AllMessage.DeletedFromLocked ->
            RenderedMessage(res.plural(R.plurals.all_locked_msg_deleted, count), null)
        AllMessage.VideosNotMoved ->
            RenderedMessage(res.getString(R.string.all_locked_video_skipped), null)
        is AllMessage.MoveFailed ->
            RenderedMessage(
                res.getString(
                    if (error == LumaError.NoSpace) R.string.all_locked_move_no_space
                    else R.string.all_locked_move_failed
                ),
                null,
            )
        is AllMessage.Failed ->
            RenderedMessage(res.getString(error.messageRes()), null, LumaSnackbarTone.Error)
    }

/** Plain-language copy for expected failures (spec: smallest-scope recovery, never a dead end). */
internal fun LumaError.messageRes(): Int =
    when (this) {
        LumaError.AccessRevoked -> R.string.all_error_access
        LumaError.SourceUnavailable -> R.string.all_error_source
        LumaError.NotFound -> R.string.all_error_not_found
        LumaError.NoSpace -> R.string.all_error_no_space
        is LumaError.Io -> R.string.all_error_io
    }

/**
 * Shows [messages] in [snackbar], one at a time, and forwards Undo. Collecting in the screen keeps
 * the snackbar inside the screen's own lifetime.
 */
@Composable
internal fun CollectAllMessages(
    messages: Flow<AllMessage>,
    snackbar: LumaSnackbarHostState,
    onUndo: (AllMessage) -> Unit,
) {
    val resources = LocalContext.current.resources
    val currentUndo by rememberUpdatedState(onUndo)
    LaunchedEffect(messages, snackbar) {
        messages.collect { message ->
            val rendered = message.render(resources)
            val result = snackbar.show(rendered.text, rendered.actionLabel, rendered.tone)
            if (result == LumaSnackbarResult.ActionPerformed) currentUndo(message)
        }
    }
}

/**
 * Launches the system consent dialog for each [PendingConsent] and reports the result with the same
 * ticket. The ticket survives rotation while the dialog is up, so a result is never orphaned.
 */
@Composable
internal fun AllConsentEffect(
    requests: Flow<PendingConsent>,
    onResult: (ticket: Long, granted: Boolean) -> Unit,
) {
    var ticket by rememberSaveable { mutableLongStateOf(NO_TICKET) }
    val report by rememberUpdatedState(onResult)
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
            result ->
            val pending = ticket
            ticket = NO_TICKET
            if (pending != NO_TICKET) report(pending, result.resultCode == Activity.RESULT_OK)
        }
    LaunchedEffect(requests, launcher) {
        requests.collect { request ->
            ticket = request.ticket
            launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
        }
    }
}

private const val NO_TICKET = -1L
