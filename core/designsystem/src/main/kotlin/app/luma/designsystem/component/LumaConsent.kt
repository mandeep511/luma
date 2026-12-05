package app.luma.designsystem.component

import android.app.Activity
import android.content.IntentSender
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.Flow

/** One system dialog the photo-action layer needs the surface to launch. */
@Immutable
data class LumaConsentRequest(val intentSender: IntentSender, val ticket: Long)

/**
 * Launches the system consent dialog for each request (trash, permanent delete, a Locked source
 * delete) and reports the answer with the same ticket. The ticket is saveable while the dialog is
 * up, so rotation cannot orphan a result. One dialog at a time: the caller's channel queues the
 * rest.
 */
@Composable
fun LumaConsentEffect(
    requests: Flow<LumaConsentRequest>,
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
