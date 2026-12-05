package app.luma.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import app.luma.core.common.LumaError
import app.luma.core.model.UndoToken
import app.luma.designsystem.R
import app.luma.designsystem.photo.PhotoActionMessage
import app.luma.designsystem.photo.photoActionErrorText
import app.luma.designsystem.photo.photoActionMessage
import kotlinx.coroutines.flow.Flow

/**
 * One finished photo write, reduced to the sentence every surface shows for it. [undoIsVault]
 * routes the token to the Locked undo rather than the trash undo; the runner, not the surface,
 * decides what the action was.
 */
@Immutable
data class LumaPhotoFeedback(
    val message: PhotoActionMessage? = null,
    val count: Int = 0,
    val undo: UndoToken? = null,
    val undoIsVault: Boolean = false,
    val error: LumaError? = null,
)

/**
 * Shows photo-action feedback in the surface's own snackbar deck and forwards Undo. Every surface
 * that can trash, move or delete uses this one reader, so the words and the tone cannot drift.
 */
@Composable
fun LumaPhotoFeedbackEffect(
    feedback: Flow<LumaPhotoFeedback>,
    snackbar: LumaSnackbarHostState,
    onUndo: (token: UndoToken, vault: Boolean) -> Unit,
) {
    val resources = LocalContext.current.resources
    val currentUndo by rememberUpdatedState(onUndo)
    LaunchedEffect(feedback, snackbar) {
        feedback.collect { notice ->
            val error = notice.error
            val text =
                if (error != null) photoActionErrorText(resources, error)
                else photoActionMessage(resources, notice.message ?: return@collect, notice.count)
            val result =
                snackbar.show(
                    message = text,
                    actionLabel =
                        if (notice.undo != null)
                            resources.getString(R.string.photo_action_undo)
                        else null,
                    tone =
                        if (error != null) LumaSnackbarTone.Error else LumaSnackbarTone.Neutral,
                )
            if (result == LumaSnackbarResult.ActionPerformed) {
                notice.undo?.let { currentUndo(it, notice.undoIsVault) }
            }
        }
    }
}
