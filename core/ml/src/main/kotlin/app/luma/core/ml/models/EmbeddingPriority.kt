package app.luma.core.ml.models

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/**
 * The one mutex in front of the one EmbeddingGemma engine, with **query priority at item
 * boundaries**.
 *
 * Indexing and search share a single engine in the current configuration (`text=Gpu vision=Gpu`),
 * so the old role split — park the vision engine, open a text engine, park that, reopen the vision
 * engine — bought nothing and cost a measured 4.9 s per first query plus another reopen to resume
 * the drain. There is no second engine and no role switch on the query path: a query takes this
 * mutex, encodes, and gives it straight back.
 *
 * What keeps the query cheap is the bulk producer's side of the contract, not preemption of the
 * native call: an invoke is never cancelled (closing an engine with an invoke in flight can kill the
 * process), so the guarantee is "one in-flight invoke", not "immediately". The batch loop in
 * `EmbedImageExecutor` asks [preemptRequested] **before** each item's invoke and stops the batch
 * there; a valid result already computed is persisted first (it is cheaper to keep than to redo).
 * Worst-case query wait is therefore one invoke (measured ~0.85 s on the Pixel 9 GPU path) plus the
 * encode (~0.19 s) and the ANN scan.
 *
 * Fairness is both ways: the lock is fair, so a query that arrives while items are queued is served
 * in order, and the bulk loop only *waits* for a query for a bounded time ([EMBEDDING_YIELD_MILLIS]
 * in the executor) so a stuck or very slow query can never stop the corpus from draining.
 */
internal class EmbeddingPriority {
    /** Fair: a query must not starve behind a producer that re-acquires immediately. */
    private val lock = ReentrantLock(true)

    @Volatile private var queriesWaiting = 0
    @Volatile private var bulkHolders = 0

    /** Diagnostics for the one log line that proves a query preempted the drain. */
    @Volatile internal var lastQueryWaitNanos: Long = 0L
        private set

    @Volatile internal var lastQueryPreemptedIndexing: Boolean = false
        private set

    /** True while a query is waiting for (or holding) the engine: the bulk loop must yield. */
    val preemptRequested: Boolean
        get() = queriesWaiting > 0

    /** True while a bulk invoke owns the engine (what makes a query wait at all). */
    val bulkInFlight: Boolean
        get() = bulkHolders > 0

    /** The corpus producer's side: one item's invoke. Never cancelled, always released. */
    fun <T> bulk(block: () -> T): T {
        lock.lock()
        bulkHolders++
        try {
            return block()
        } finally {
            bulkHolders--
            lock.unlock()
        }
    }

    /**
     * The query's side: announce interest (so the bulk loop stops claiming items), then take the
     * engine. Returns null when the engine did not come free inside [waitMillis] — the caller answers
     * with whatever is already embedded instead of holding the result surface hostage.
     */
    fun <T> query(waitMillis: Long, block: () -> T): T? {
        queriesWaiting++
        // Sampled before the wait: it says whether this query had to preempt an indexing invoke.
        val preempted = bulkHolders > 0
        val started = System.nanoTime()
        try {
            if (!lock.tryLock(waitMillis, TimeUnit.MILLISECONDS)) return null
            try {
                lastQueryWaitNanos = System.nanoTime() - started
                lastQueryPreemptedIndexing = preempted
                return block()
            } finally {
                lock.unlock()
            }
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("query encode interrupted", interrupted)
        } finally {
            queriesWaiting--
        }
    }
}
