package app.luma.core.ml.pipeline

import kotlinx.coroutines.delay

/**
 * The corpus producer's side of query priority.
 *
 * A query takes the one embedding engine at a fair turn (see `EmbeddingPriority`), but it can only
 * be served at an **item boundary**: a native invoke is never cancelled, because closing an engine
 * with an invoke in flight can kill the process. So this class is asked two questions per batch —
 * "may this batch start?" and "may this item's invoke start?" — and it answers from the engine's own
 * "a query is waiting" flag.
 *
 * Both answers leave the corpus consistent: an item that was never started is never appended, and
 * the runtime releases it (`commit` releases every claimed item with no outcome) so it is claimed
 * again later. Persisted items are kept — re-doing a valid invoke is strictly more expensive than
 * keeping it.
 *
 * Waiting is bounded: a query that hangs (or a burst of them) must never stop the corpus from
 * draining. After [YIELD_NANOS] the batch proceeds regardless.
 */
internal class QueryYield(
    private val queryWaiting: () -> Boolean,
    private val onYield: (String) -> Unit = { android.util.Log.i("LumaIndex", it) },
    /** Bounded so a stuck query can never stop the corpus; overridable for the test of that rule. */
    private val yieldNanos: Long = 8_000_000_000L,
) {
    /** Items this batch handed to the item body. */
    var processed: Int = 0
        private set

    /** True once this batch stopped early for a query. */
    var yielded: Boolean = false
        private set

    /**
     * Polled before each item's decode/invoke. Returns true when the batch must stop here, with
     * [processed] items already done; the caller flushes and returns them, and never fabricates an
     * outcome for the items it did not reach.
     */
    fun stopBeforeItem(total: Int): Boolean {
        if (!queryWaiting()) {
            processed++
            return false
        }
        if (!yielded) {
            yielded = true
            onYield(
                "bulk yielded to a query after $processed/$total items " +
                    "(row stays pending; re-claimed after the encode)"
            )
        }
        return true
    }

    /**
     * Polled before a batch starts. A query that is already waiting is served first, so a batch is
     * not claimed just to be abandoned; the wait is bounded so indexing always resumes.
     */
    suspend fun awaitClear(node: String) {
        if (!queryWaiting()) return
        onYield("$node waits for a query encode before starting a batch")
        val started = System.nanoTime()
        while (queryWaiting() && System.nanoTime() - started < yieldNanos) {
            delay(POLL_MILLIS)
        }
    }

    private companion object {
        const val POLL_MILLIS = 20L
    }
}
