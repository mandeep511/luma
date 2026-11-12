package app.luma.feature.folders

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import app.luma.core.common.LumaError
import app.luma.core.model.UndoToken
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaSnackbarResult
import app.luma.designsystem.component.LumaSnackbarTone
import java.text.NumberFormat
import kotlinx.coroutines.flow.Flow

/**
 * One-shot feedback a ViewModel wants shown as a snackbar. Reversible operations carry what their
 * Undo needs; the screen only forwards the tap to [FolderMessageSource.undo].
 */
public sealed interface FolderMessage {
    public data class Excluded(val folderId: Long, val name: String) : FolderMessage

    public data class CollectionCreated(val name: String) : FolderMessage

    public data class Trashed(val count: Int, val undo: UndoToken?) : FolderMessage

    public data class Restored(val count: Int) : FolderMessage

    public data class DeletedForever(val count: Int) : FolderMessage

    public data object TrashEmptied : FolderMessage

    public data class AddedToCollection(val count: Int, val name: String, val undo: UndoToken) :
        FolderMessage

    public data class RemovedFromCollection(val count: Int, val name: String, val undo: UndoToken) :
        FolderMessage

    public data class CollectionDeleted(val name: String, val undo: UndoToken) : FolderMessage

    /** [undoable] is true when the controller can reverse it (origin known, destination allows). */
    public data class Moved(
        val count: Int,
        val destination: String,
        val copy: Boolean,
        val undoable: Boolean,
    ) : FolderMessage

    /** The system consent dialog was declined: nothing changed and the selection is kept. */
    public data object ConsentDeclined : FolderMessage

    public data class Failed(val error: LumaError) : FolderMessage
}

/** Implemented by the ViewModels that emit [FolderMessage]s. */
public interface FolderMessageSource {
    public val messages: Flow<FolderMessage>

    /** The user tapped Undo on [message]. Runs on the ViewModel scope. */
    public fun undo(message: FolderMessage)
}

internal class RenderedMessage(
    val text: String,
    val actionLabel: String?,
    val tone: LumaSnackbarTone = LumaSnackbarTone.Neutral,
)

private fun Resources.plural(id: Int, n: Int): String =
    getQuantityString(id, n, NumberFormat.getInstance().format(n))

/**
 * Whether the operation can be reversed from the snackbar. A reversible message always offers Undo,
 * so the shared host keeps its full window (`LumaDurations.SNACKBAR_UNDO_VISIBLE`, 6 s, stretched
 * to the accessibility timeout) and the action stays reachable. Nothing is indefinite.
 */
internal val FolderMessage.isReversible: Boolean
    get() =
        when (this) {
            is FolderMessage.Excluded,
            is FolderMessage.AddedToCollection,
            is FolderMessage.RemovedFromCollection,
            is FolderMessage.CollectionDeleted -> true
            is FolderMessage.Trashed -> undo != null
            is FolderMessage.Moved -> undoable
            else -> false
        }

internal fun FolderMessage.render(res: Resources): RenderedMessage {
    val undo = res.getString(R.string.folders_undo)
    return when (this) {
        is FolderMessage.Excluded ->
            RenderedMessage(res.getString(R.string.folders_msg_excluded, name), undo)
        is FolderMessage.CollectionCreated ->
            RenderedMessage(res.getString(R.string.folders_msg_collection_created, name), null)
        is FolderMessage.Trashed ->
            RenderedMessage(
                res.plural(R.plurals.folders_msg_trashed, count),
                if (isReversible) undo else null,
            )
        is FolderMessage.Restored ->
            RenderedMessage(res.plural(R.plurals.folders_msg_restored, count), null)
        is FolderMessage.DeletedForever ->
            RenderedMessage(res.plural(R.plurals.folders_msg_deleted_forever, count), null)
        FolderMessage.TrashEmptied ->
            RenderedMessage(res.getString(R.string.folders_msg_trash_emptied), null)
        is FolderMessage.AddedToCollection ->
            RenderedMessage(
                res.getQuantityString(
                    R.plurals.folders_msg_added_to_collection,
                    count,
                    NumberFormat.getInstance().format(count),
                    name,
                ),
                undo,
            )
        is FolderMessage.RemovedFromCollection ->
            RenderedMessage(
                res.getQuantityString(
                    R.plurals.folders_msg_removed_from_collection,
                    count,
                    NumberFormat.getInstance().format(count),
                    name,
                ),
                undo,
            )
        is FolderMessage.CollectionDeleted ->
            RenderedMessage(res.getString(R.string.folders_msg_collection_deleted, name), undo)
        is FolderMessage.Moved ->
            RenderedMessage(
                res.getQuantityString(
                    if (copy) R.plurals.folders_msg_copied else R.plurals.folders_msg_moved,
                    count,
                    NumberFormat.getInstance().format(count),
                    destination,
                ),
                if (isReversible) undo else null,
            )
        FolderMessage.ConsentDeclined ->
            RenderedMessage(res.getString(R.string.folders_msg_consent_declined), null)
        is FolderMessage.Failed ->
            RenderedMessage(res.getString(error.messageRes()), null, LumaSnackbarTone.Error)
    }
}

/** Plain-language copy for expected failures (spec: smallest-scope recovery, never a dead end). */
internal fun LumaError.messageRes(): Int =
    when (this) {
        LumaError.AccessRevoked -> R.string.folders_error_access
        LumaError.SourceUnavailable -> R.string.folders_error_source
        LumaError.NotFound -> R.string.folders_error_not_found
        LumaError.NoSpace -> R.string.folders_error_no_space
        is LumaError.Io -> R.string.folders_error_io
    }

/**
 * Shows [source]'s messages in [snackbar], one at a time (the host queues), and forwards Undo.
 * Collecting here (not in a ViewModel) keeps the snackbar in the screen's own lifetime.
 */
@Composable
internal fun CollectMessages(source: FolderMessageSource, snackbar: LumaSnackbarHostState) {
    val resources = LocalContext.current.resources
    val currentSource by rememberUpdatedState(source)
    LaunchedEffect(source, snackbar) {
        source.messages.collect { message ->
            val rendered = message.render(resources)
            val result = snackbar.show(rendered.text, rendered.actionLabel, rendered.tone)
            if (result == LumaSnackbarResult.ActionPerformed) currentSource.undo(message)
        }
    }
}
