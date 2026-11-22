package app.luma.designsystem.photo

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import app.luma.core.common.LumaError
import app.luma.core.model.PhotoAction
import app.luma.core.model.PhotoSpace
import app.luma.designsystem.R
import app.luma.designsystem.icons.LumaIcons
import java.text.NumberFormat

/**
 * The one place a photo action gets its words. A surface asks for the label, the confirmation or
 * the result message by action and space, so the grid and the viewer say the same thing and the
 * label always names the consequence ("Trash" outside Locked, "Delete from Locked" inside it).
 */
@Composable
fun photoActionLabel(action: PhotoAction, space: PhotoSpace): String =
    stringResource(photoActionLabelRes(action, space))

fun photoActionLabelRes(action: PhotoAction, space: PhotoSpace): Int =
    when (action) {
        PhotoAction.Share -> R.string.photo_action_share
        PhotoAction.Edit -> R.string.photo_action_edit
        PhotoAction.FindSimilar -> R.string.photo_action_find_similar
        PhotoAction.AddToCollection -> R.string.photo_action_add_to_collection
        PhotoAction.SelectText -> R.string.photo_action_select_text
        PhotoAction.MoveToLocked -> R.string.photo_action_move_to_locked
        PhotoAction.MoveOutOfLocked -> R.string.photo_action_move_out_of_locked
        PhotoAction.Delete ->
            when (space) {
                PhotoSpace.Library -> R.string.photo_action_trash
                PhotoSpace.Locked -> R.string.photo_action_delete_from_locked
            }
    }

fun photoActionIcon(action: PhotoAction, space: PhotoSpace): ImageVector =
    when (action) {
        PhotoAction.Share -> LumaIcons.Share
        PhotoAction.Edit -> LumaIcons.Adjust
        PhotoAction.FindSimilar -> LumaIcons.ImageQuery
        PhotoAction.AddToCollection -> LumaIcons.Collection
        PhotoAction.SelectText -> LumaIcons.TextSelect
        PhotoAction.MoveToLocked -> LumaIcons.Lock
        PhotoAction.MoveOutOfLocked -> LumaIcons.FolderFilled
        PhotoAction.Delete -> LumaIcons.Trash
    }

/** The confirmation title for [action], or null when it runs without asking. */
@Composable
fun photoActionConfirmTitle(action: PhotoAction, space: PhotoSpace, count: Int): String? {
    val number = NumberFormat.getInstance().format(count)
    val plural =
        when {
            action == PhotoAction.Delete && space == PhotoSpace.Library ->
                R.plurals.photo_action_trash_title
            action == PhotoAction.Delete && space == PhotoSpace.Locked ->
                R.plurals.photo_action_locked_delete_title
            action == PhotoAction.MoveOutOfLocked -> R.plurals.photo_action_move_out_title
            else -> return null
        }
    return androidx.compose.ui.res.pluralStringResource(plural, count, number)
}

@Composable
fun photoActionConfirmBody(action: PhotoAction, space: PhotoSpace): String? =
    when {
        action == PhotoAction.Delete && space == PhotoSpace.Library ->
            stringResource(R.string.photo_action_trash_body)
        action == PhotoAction.Delete && space == PhotoSpace.Locked ->
            stringResource(R.string.photo_action_locked_delete_body)
        action == PhotoAction.MoveOutOfLocked -> stringResource(R.string.photo_action_move_out_body)
        else -> null
    }

@Composable
fun photoActionConfirmLabel(action: PhotoAction, space: PhotoSpace): String? =
    stringResource(
        when {
            action == PhotoAction.Delete && space == PhotoSpace.Library ->
                R.string.photo_action_trash_confirm
            action == PhotoAction.Delete && space == PhotoSpace.Locked ->
                R.string.photo_action_locked_delete_confirm
            action == PhotoAction.MoveOutOfLocked -> R.string.photo_action_move_out_confirm
            else -> return null
        }
    )

/** A finished write, reduced to the sentence every surface shows for it. */
enum class PhotoActionMessage {
    Trashed,
    MovedToLocked,
    MovedOutOfLocked,
    DeletedFromLocked,
    NothingChanged,
    NothingMoved,
    VideosNotMoved,
}

fun photoActionMessage(
    res: Resources,
    message: PhotoActionMessage,
    count: Int,
): String {
    val number = NumberFormat.getInstance().format(count)
    return when (message) {
        PhotoActionMessage.Trashed ->
            res.getQuantityString(R.plurals.photo_action_msg_trashed, count, number)
        PhotoActionMessage.MovedToLocked ->
            res.getQuantityString(R.plurals.photo_action_msg_moved_in, count, number)
        PhotoActionMessage.MovedOutOfLocked ->
            res.getQuantityString(R.plurals.photo_action_msg_moved_out, count, number)
        PhotoActionMessage.DeletedFromLocked ->
            res.getQuantityString(R.plurals.photo_action_msg_deleted, count, number)
        PhotoActionMessage.NothingChanged ->
            res.getString(R.string.photo_action_msg_nothing_changed)
        PhotoActionMessage.NothingMoved -> res.getString(R.string.photo_action_msg_nothing_moved)
        PhotoActionMessage.VideosNotMoved -> res.getString(R.string.photo_action_msg_video_skipped)
    }
}

/** Plain-language copy for an expected write failure; the catalog is unchanged. */
fun photoActionErrorText(res: Resources, error: LumaError): String =
    res.getString(
        when (error) {
            LumaError.AccessRevoked -> R.string.photo_action_error_access
            LumaError.SourceUnavailable -> R.string.photo_action_error_source
            LumaError.NotFound -> R.string.photo_action_error_not_found
            LumaError.NoSpace -> R.string.photo_action_error_no_space
            is LumaError.Io -> R.string.photo_action_error_io
        }
    )
