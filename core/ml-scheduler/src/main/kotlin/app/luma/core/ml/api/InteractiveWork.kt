package app.luma.core.ml.api

import java.util.concurrent.atomic.AtomicInteger

/**
 * The scheduler-side fact that user-visible work is waiting in `:ml`.
 *
 * A search query can be blocked before it reaches the embedding engine's own fair lock (model
 * admission, a lane grant, a shared flight). In that window the bulk loop cannot see
 * `EmbeddingPriority.queriesWaiting`, so it keeps claiming image/face/OCR batches and the query
 * waits behind them. This gate is set by [MlRuntime.run] for C0 work and read by the bulk loop and
 * the executor's item boundary. It is deliberately a process-local count: the one `:ml` runtime is
 * the only writer, and a cancelled/failed C0 request must balance it in `finally`.
 */
public object InteractiveWork {
    private val active = AtomicInteger()

    public fun enter() {
        active.incrementAndGet()
    }

    public fun exit() {
        active.decrementAndGet()
    }

    public val isActive: Boolean
        get() = active.get() > 0
}
