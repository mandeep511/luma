package app.luma.core.data.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/** Pending catalog ids, not snapshots: each attempt resolves the latest visibility and revision. */
internal class AnalysisChangeQueue {
    private val pending = LinkedHashSet<Long>()
    private val batches = ArrayDeque<List<Long>>()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    fun offer(ids: List<Long>) {
        if (ids.isEmpty()) return
        synchronized(pending) {
            // Keep a failed batch separate from newer work: combining them could let one bad
            // source repeatedly poison a healthy photo that arrived during its retry delay.
            ids.filter { pending.add(it) }.chunked(BATCH_SIZE).forEach { batches.addLast(it) }
        }
        wake.trySend(Unit)
    }

    suspend fun collect(
        onFailure: (Exception) -> Unit,
        deliver: suspend (List<Long>) -> Unit,
    ) {
        for (signal in wake) {
            while (true) {
                // Remove before suspending: another edit of the same photo during delivery must
                // remain pending after this attempt succeeds.
                val batch =
                    synchronized(pending) {
                        batches.removeFirstOrNull()?.also { pending.removeAll(it.toSet()) }
                    }
                if (batch == null) break
                try {
                    withTimeout(DELIVERY_TIMEOUT_MS) { deliver(batch) }
                } catch (timeout: TimeoutCancellationException) {
                    offer(batch)
                    onFailure(timeout)
                    delay(RETRY_DELAY_MS)
                } catch (cancelled: CancellationException) {
                    offer(batch)
                    throw cancelled
                } catch (failure: Exception) {
                    // Requeue at the tail; a bad batch must not starve newer ids. One collector
                    // owns retries, so outages do not create a delayed coroutine per change.
                    offer(batch)
                    onFailure(failure)
                    delay(RETRY_DELAY_MS)
                }
            }
        }
    }

    private companion object {
        const val BATCH_SIZE = 256
        const val DELIVERY_TIMEOUT_MS = 30_000L
        const val RETRY_DELAY_MS = 1_000L
    }
}
