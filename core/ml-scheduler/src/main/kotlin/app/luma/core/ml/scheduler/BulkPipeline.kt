package app.luma.core.ml.scheduler

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * Runs `decode(item[i + 1])` while `onItem(item[i])` works, so a bulk node's read/decode happens
 * *under* the invoke instead of before it.
 *
 * Why this is safe and output-identical: every step is still one bounded quantum on the same lane
 * with the same inputs; only the order of *waiting* changes. A decode that lands on the Decode lane
 * while the invoke occupies a CPU lane is exactly what `ml-runtime.md` §1.4/§3.1 asks for ("one
 * decode feeds every model", decode is a bounded quantum), and the executor still emits one result
 * per item in queue order.
 *
 * Error isolation is preserved: a decode failure is handed to that item's [onItem] as a failed
 * [Result] instead of cancelling the batch, so one unreadable photo still fails alone. Cancellation
 * still propagates (the runtime must release leases and drop the batch), and an already-decoded
 * item is simply wasted, never mis-attributed.
 *
 * [stop] is the preemption boundary: it is polled **before** each item is handed to [onItem] and
 * before the next decode starts, so a caller that yields to a query stops the batch after the item
 * in hand — with nothing appended for an item it never reached, and no extra decode paid for one.
 */
public suspend fun <T, D> prefetchEach(
    items: List<T>,
    decode: suspend (T) -> D,
    stop: (index: Int) -> Boolean = { false },
    onItem: suspend (index: Int, item: T, decoded: Result<D>) -> Unit,
) {
    if (items.isEmpty()) return
    coroutineScope {
        var pending: Deferred<Result<D>> = async { isolated(items[0], decode) }
        for (i in items.indices) {
            val decoded = pending.await()
            if (stop(i)) return@coroutineScope
            if (i + 1 < items.size) {
                pending = async { isolated(items[i + 1], decode) }
            }
            onItem(i, items[i], decoded)
        }
    }
}

private suspend fun <T, D> isolated(item: T, decode: suspend (T) -> D): Result<D> =
    try {
        Result.success(decode(item))
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Result.failure(t)
    }
