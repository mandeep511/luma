package app.luma.feature.wardrobe.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import app.luma.designsystem.component.LumaSnackbarHostState
import app.luma.designsystem.component.LumaSnackbarResult
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * A one-shot notice for the screen's snackbar. [undo] runs when the action is tapped (Undo after
 * every reversible command); [settingsKey] instead asks the screen to open that setting ("Change"
 * on "Preview queued · waits for Wi-Fi").
 */
class WardrobeMessage(
    val text: String,
    val actionLabel: String? = null,
    val undo: (suspend () -> Unit)? = null,
    val settingsKey: String? = null,
    /** "View" on "Your Beach evening preview is ready". */
    val onView: (() -> Unit)? = null,
)

/**
 * A screen's message outbox. Buffered: messages sent while the screen is away are shown on return.
 */
class WardrobeMessages {
    internal val channel = Channel<WardrobeMessage>(Channel.BUFFERED)

    fun post(message: WardrobeMessage) {
        channel.trySend(message)
    }

    fun post(text: String) = post(WardrobeMessage(text))
}

/** Shows [messages] one at a time in [host]; actions run in the collector's scope. */
@Composable
fun CollectMessages(
    messages: WardrobeMessages,
    host: LumaSnackbarHostState,
    onOpenSettings: (String) -> Unit,
) {
    val openSettings = rememberUpdatedState(onOpenSettings)
    LaunchedEffect(messages, host) {
        for (m in messages.channel) {
            launch {
                val result = host.show(m.text, m.actionLabel)
                if (result == LumaSnackbarResult.ActionPerformed) {
                    m.undo?.invoke()
                    m.settingsKey?.let { openSettings.value(it) }
                    m.onView?.invoke()
                }
            }
                .join()
        }
    }
}
