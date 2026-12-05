package app.luma.core.data.ml

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.retryWhen

/** Reconnect a result subscription without treating a transport handoff as a committed cursor. */
internal fun <T> Flow<T>.recoveringMlUpdates(label: String): Flow<T> = flow {
    emitAll(this@recoveringMlUpdates)
    // Production streams are long-lived. Completion is a disconnected subscription, not
    // proof that no later analysis will arrive. Cold recollection replays safely.
    throw IllegalStateException("$label result subscription ended")
}
    .retryWhen { cause, attempt ->
        if (cause is CancellationException) throw cause
        Log.w("LumaIndex", "$label result subscription will reconnect", cause)
        delay(((attempt + 1).coerceAtMost(30)) * 1_000L)
        true
    }

/** A result page is acknowledged only after its catalog transaction succeeds. */
internal suspend fun retryMlCommit(label: String, commit: suspend () -> Unit) {
    var failures = 0
    while (true) {
        try {
            commit()
            return
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            failures = (failures + 1).coerceAtMost(30)
            Log.w("LumaIndex", "$label catalog commit will retry", failure)
            delay(failures * 1_000L)
        }
    }
}
