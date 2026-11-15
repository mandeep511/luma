package app.luma.core.ml.pipeline

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Overlaps the next image's preparation with the current invoke, preserving input order.
 *
 * A rendezvous channel retains no queued images: the producer can prepare one future image, then
 * waits for the consumer before preparing another. Preparation and consumption still own their
 * scheduler quanta; this helper never acquires a lane or invokes a model itself. Structured
 * concurrency waits for an in-flight preparation quantum before returning to the lease owner.
 */
internal suspend fun <I, P, O> mapWithEmbeddingPrefetch(
    items: List<I>,
    prepare: suspend (I) -> P,
    consume: suspend (I, Result<P>) -> O,
): List<O> = coroutineScope {
    val ready = Channel<Pair<I, Result<P>>>(Channel.RENDEZVOUS)
    val producer = launch {
        try {
            for (item in items) {
                val prepared =
                    try {
                        Result.success(prepare(item))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (oom: OutOfMemoryError) {
                        // The consumer retains the existing per-item OOM recovery policy.
                        Result.failure(oom)
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                ready.send(item to prepared)
            }
        } catch (error: Throwable) {
            // Child cancellation alone does not cancel its parent. Preserve the reason for the
            // receiver too, particularly a scheduler checkpoint or consent change during decode.
            ready.close(error)
            throw error
        } finally {
            ready.close()
        }
    }
    try {
        val results = ArrayList<O>(items.size)
        for ((item, prepared) in ready) results += consume(item, prepared)
        results
    } finally {
        producer.cancel()
        ready.cancel()
    }
}
