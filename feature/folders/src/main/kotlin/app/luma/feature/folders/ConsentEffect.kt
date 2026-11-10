package app.luma.feature.folders

import android.app.Activity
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
import kotlinx.coroutines.flow.Flow

/**
 * Launches the system consent dialog for each [PendingConsent] (`createTrashRequest` and friends)
 * and reports the result with the same ticket. The ticket survives rotation while the dialog is up,
 * so a result is never orphaned. One dialog at a time: the ViewModel's channel queues the rest.
 *
 * A declined dialog is reported as `granted = false`, which restores the interactive state and the
 * selection (research: no endless dialog retries).
 */
@Composable
internal fun ConsentEffect(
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
