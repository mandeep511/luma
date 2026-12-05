package app.luma.feature.all

import android.app.Activity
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
import app.luma.core.data.action.PhotoActionOutcome
import app.luma.core.data.action.PhotoConsentRequest
import app.luma.core.model.UndoToken
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaSnackbarResult
import app.luma.designsystem.component.LumaSnackbarTone
import app.luma.designsystem.photo.PhotoActionMessage
import app.luma.designsystem.photo.photoActionErrorText
import app.luma.designsystem.photo.photoActionMessage
import kotlinx.coroutines.flow.Flow

/**
 * One-shot feedback after a photo write. Reversible operations carry the token their Undo needs;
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

    /** A new collection was written; Undo removes the collection, never the photos. */
    data class CollectionCreated(
        val id: app.luma.core.model.CollectionId,
        val name: String,
        val count: Int,
    ) : AllMessage

    data class AddedToCollection(
        val count: Int,
        val name: String,
        val undo: UndoToken?,
    ) : AllMessage

    /** The action found nothing left to do (already moved/deleted elsewhere). */
    data object NothingMoved : AllMessage

    data object VideosNotMoved : AllMessage

    /**
     * A vault move failed and changed nothing. [LumaError.NoSpace] earns its own line because the
     * photo stays put for a reason the owner can act on (space), not because of a bug.
     */
    data class MoveFailed(val error: LumaError) : AllMessage

    data class Failed(val error: LumaError) : AllMessage
}

/** The snackbar a finished write earns; null while consent is still pending. */
internal fun PhotoActionOutcome.toMessage(): AllMessage? =
    when (this) {
        is PhotoActionOutcome.Trashed -> AllMessage.Trashed(count, undo)
        is PhotoActionOutcome.MovedToLocked ->
            when {
                moved == 0 && skippedVideos > 0 -> AllMessage.VideosNotMoved
                moved == 0 -> AllMessage.NothingMoved
                else -> AllMessage.MovedToLocked(moved, skippedVideos, undo)
            }
        is PhotoActionOutcome.MovedOutOfLocked ->
            if (moved == 0) AllMessage.NothingMoved else AllMessage.MovedOut(moved)
        is PhotoActionOutcome.DeletedFromLocked ->
            if (deleted == 0) AllMessage.NothingMoved else AllMessage.DeletedFromLocked(deleted)
        PhotoActionOutcome.Declined -> AllMessage.ConsentDeclined
        is PhotoActionOutcome.MoveFailed -> AllMessage.MoveFailed(error)
        is PhotoActionOutcome.Failed -> AllMessage.Failed(error)
        is PhotoActionOutcome.NeedsConsent -> null
    }

internal class RenderedMessage(
    val text: String,
    val actionLabel: String?,
    val tone: LumaSnackbarTone = LumaSnackbarTone.Neutral,
)

internal fun AllMessage.render(res: Resources): RenderedMessage =
    when (this) {
        is AllMessage.Trashed ->
            RenderedMessage(
                photoActionMessage(res, PhotoActionMessage.Trashed, count),
                if (undo != null) res.getString(app.luma.designsystem.R.string.photo_action_undo)
                else null,
            )
        AllMessage.ConsentDeclined ->
            RenderedMessage(
                photoActionMessage(res, PhotoActionMessage.NothingChanged, 0),
                null,
            )
        is AllMessage.MovedToLocked ->
            RenderedMessage(
                photoActionMessage(res, PhotoActionMessage.MovedToLocked, count),
                if (undo != null) res.getString(app.luma.designsystem.R.string.photo_action_undo)
                else null,
            )
        is AllMessage.MovedOut ->
            RenderedMessage(
                photoActionMessage(res, PhotoActionMessage.MovedOutOfLocked, count),
                null,
            )
        is AllMessage.DeletedFromLocked ->
            RenderedMessage(
                photoActionMessage(res, PhotoActionMessage.DeletedFromLocked, count),
                null,
            )
        is AllMessage.CollectionCreated ->
            RenderedMessage(
                res.getString(
                    R.string.create_collection_created,
                    name,
                    res.getQuantityString(R.plurals.all_count, count, count),
                ),
                res.getString(app.luma.designsystem.R.string.photo_action_undo),
            )
        is AllMessage.AddedToCollection ->
            RenderedMessage(
                res.getString(
                    R.string.create_added_to_collection,
                    res.getQuantityString(R.plurals.all_count, count, count),
                    name,
                ),
                if (undo != null) res.getString(app.luma.designsystem.R.string.photo_action_undo)
                else null,
            )
        AllMessage.NothingMoved ->
            RenderedMessage(
                photoActionMessage(res, PhotoActionMessage.NothingMoved, 0),
                null,
            )
        AllMessage.VideosNotMoved ->
            RenderedMessage(
                photoActionMessage(res, PhotoActionMessage.VideosNotMoved, 0),
                null,
            )
        is AllMessage.MoveFailed ->
            RenderedMessage(
                res.getString(
                    if (error == LumaError.NoSpace) R.string.all_locked_move_no_space
                    else R.string.all_locked_move_failed
                ),
                null,
            )
        is AllMessage.Failed ->
            RenderedMessage(photoActionErrorText(res, error), null, LumaSnackbarTone.Error)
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
 * Launches the system consent dialog for each [PhotoConsentRequest] (`createTrashRequest`,
 * `createDeleteRequest` and the vault's source delete) and reports the result with the same ticket.
 * The ticket survives rotation while the dialog is up, so a result is never orphaned. One dialog at
 * a time: the ViewModel's channel queues the rest.
 */
@Composable
internal fun AllConsentEffect(
    requests: Flow<PhotoConsentRequest>,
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
