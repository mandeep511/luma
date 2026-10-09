package app.luma.core.common

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Runs a blocking platform call that has its own cancellation hook (Android `CancellationSignal`, a
 * socket close, ...) so that cancelling the calling coroutine fires [onCancel] immediately, instead
 * of letting the call run to completion and discarding the result.
 *
 * [block] runs on the caller's dispatcher; call it from an IO context.
 */
public suspend fun <T> cancellableBlocking(onCancel: () -> Unit, block: () -> T): T =
    coroutineScope {
        val watcher =
            launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    onCancel()
                }
            }
        try {
            block()
        } finally {
            // Normal completion: dismiss the watcher. Its onCancel then fires on an already
            // finished call, which platform signals treat as a no-op.
            watcher.cancel()
        }
    }
