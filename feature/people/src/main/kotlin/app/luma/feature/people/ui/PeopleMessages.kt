package app.luma.feature.people.ui

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaSnackbarResult
import app.luma.designsystem.component.LumaSnackbarTone
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.people.R
import app.luma.feature.people.model.MessageKind
import app.luma.feature.people.model.PeopleCommands
import app.luma.feature.people.model.PeopleMessage
import java.text.NumberFormat
import kotlinx.coroutines.launch

/**
 * Shows every People message in [host], one at a time, and runs Undo when it's tapped. The host
 * holds the current message as one value; the screen content never reads it.
 *
 * [onClosed] runs after a message's snackbar leaves (Undo completed, dismissed or timed out). The
 * tag entry uses it to stay on screen for the Undo window instead of popping and cancelling it.
 */
@Composable
internal fun PeopleMessagesEffect(
    commands: PeopleCommands,
    host: LumaSnackbarHostState,
    onClosed: ((PeopleMessage) -> Unit)? = null,
) {
    val context = LocalContext.current
    val resources = context.resources
    val view = LocalView.current
    val haptics = LumaTheme.haptics
    val res = rememberUpdatedState(resources)
    val currentOnClosed = rememberUpdatedState(onClosed)
    LaunchedEffect(commands, host) {
        commands.messages.collect { message ->
            // Control outcomes are toasts, not snackbars: no action to offer, no row to cover.
            if (
                message.kind == MessageKind.IndexingFailed ||
                    message.kind == MessageKind.IndexingResumed
            ) {
                android.widget.Toast.makeText(
                        context,
                        message.text(res.value),
                        android.widget.Toast.LENGTH_SHORT,
                    )
                    .show()
                return@collect
            }
            // Commits that change identity confirm with a haptic (motion.md haptics table).
            if (message.kind == MessageKind.Merged || message.kind == MessageKind.Moved) {
                haptics.perform(view, LumaHapticEvent.Confirm)
            }
            // A newer message replaces a waiting one only after it has been seen: the host queues.
            launch {
                val result =
                    host.show(
                        message = message.text(res.value),
                        actionLabel =
                            if (message.undo != null) res.value.getString(R.string.people_undo)
                            else null,
                        tone =
                            if (
                                message.kind == MessageKind.Failed ||
                                    message.kind == MessageKind.UndoFailed
                            )
                                LumaSnackbarTone.Error
                            else LumaSnackbarTone.Neutral,
                    )
                val undo = message.undo
                if (result == LumaSnackbarResult.ActionPerformed && undo != null) {
                    // Complete the undo before a caller (the tag entry) may pop the ViewModel that
                    // owns the scope.
                    commands.undo(undo).join()
                }
                currentOnClosed.value?.invoke(message)
            }
        }
    }
}

internal fun PeopleMessage.text(r: Resources): String {
    val n = name
    val countText = NumberFormat.getIntegerInstance().format(count)
    return when (kind) {
        MessageKind.Named -> r.getString(R.string.people_msg_named, n.orEmpty())
        MessageKind.NameCleared -> r.getString(R.string.people_msg_name_cleared)
        MessageKind.Hidden ->
            if (n != null && this.count <= 1) r.getString(R.string.people_msg_hidden_named, n)
            else
                r.getQuantityString(
                    R.plurals.people_msg_hidden,
                    this.count.coerceAtLeast(1),
                    countText,
                )
        MessageKind.Unhidden ->
            if (n != null) r.getString(R.string.people_msg_unhidden_named, n)
            else r.getString(R.string.people_msg_unhidden)
        MessageKind.Merged ->
            if (n != null) r.getString(R.string.people_msg_merged_named, n)
            else r.getString(R.string.people_msg_merged)
        MessageKind.Moved ->
            if (n != null) r.getString(R.string.people_msg_moved_named, n)
            else r.getString(R.string.people_msg_moved)
        MessageKind.MovedToNew ->
            if (n != null) r.getString(R.string.people_msg_moved_new_named, n)
            else r.getString(R.string.people_msg_moved_new)
        MessageKind.Confirmed -> r.getString(R.string.people_msg_confirmed, n.orEmpty())
        MessageKind.NotThisPerson ->
            if (n != null) r.getString(R.string.people_msg_not_this_named, n)
            else r.getString(R.string.people_msg_not_this)
        MessageKind.Stranger -> r.getString(R.string.people_msg_stranger)
        MessageKind.NotAFace -> r.getString(R.string.people_msg_not_face)
        MessageKind.Tagged ->
            if (n != null) r.getString(R.string.people_msg_tagged_named, n)
            else r.getString(R.string.people_msg_tagged)
        MessageKind.SplitOff -> r.getString(R.string.people_msg_split)
        MessageKind.RemovedFromPerson ->
            r.getQuantityString(
                R.plurals.people_msg_removed,
                this.count.coerceAtLeast(1),
                countText,
            )
        MessageKind.MeSet ->
            if (n != null) r.getString(R.string.people_msg_me_set_named, n)
            else r.getString(R.string.people_msg_me_set)
        MessageKind.MeCleared -> r.getString(R.string.people_msg_me_cleared)
        MessageKind.CoverReset -> r.getString(R.string.people_msg_cover_reset)
        MessageKind.UndoFailed -> r.getString(R.string.people_msg_undo_failed)
        MessageKind.IndexingFailed -> r.getString(R.string.people_msg_indexing_failed)
        MessageKind.IndexingResumed -> r.getString(R.string.people_msg_indexing_resumed)
        MessageKind.Failed -> r.getString(R.string.people_msg_failed)
        MessageKind.NeedsConsent -> r.getString(R.string.people_msg_needs_consent)
    }
}
