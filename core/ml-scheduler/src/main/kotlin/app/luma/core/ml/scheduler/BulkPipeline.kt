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
 */
public suspend fun <T, D> prefetchEach(
    items: List<T>,
    decode: suspend (T) -> D,
    onItem: suspend (index: Int, item: T, decoded: Result<D>) -> Unit,
) {
    if (items.isEmpty()) return
    coroutineScope {
        var pending: Deferred<Result<D>>? = async { isolated(items[0], decode) }
        for (i in items.indices) {
            val decoded = pending!!.await()
            pending = if (i + 1 < items.size) async { isolated(items[i + 1], decode) } else null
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
