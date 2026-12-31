package app.luma.core.imageloading

/**
 * One viewport's speculative work. Speed-adaptive, nearest first at rest, at most 32 metadata
 * lookups/requests. The caller supplies grid indices (including its headers) and returns null for
 * anything without an already available media reference. No storage reads or bitmap ownership.
 * Main-thread confined, like the LazyGridState that drives it.
 */
class ViewportPrefetch(
    private val pipeline: ThumbnailPipeline,
    private val columns: Int,
    private val requestAt: (Int) -> ThumbnailRequest?,
) {
    init { require(columns > 0) }
    private val prediction = ScrollPrediction(columns)
    private var previousFirst = -1
    private var previousLast = -1
    private var previousCount = -1
    private var forward = true
    private var handle: PrefetchHandle? = null

    fun update(first: Int, last: Int, itemCount: Int) {
        if (first == previousFirst && last == previousLast && itemCount == previousCount) return
        if (previousFirst >= 0) {
            forward = when {
                first != previousFirst -> first > previousFirst
                last != previousLast -> last > previousLast
                else -> forward
            }
        }
        previousFirst = first
        previousLast = last
        previousCount = itemCount
        if (itemCount <= 0 || first < 0 || last < first || first >= itemCount) {
            cancel()
            return
        }
        val start = if (forward) last.coerceAtMost(itemCount - 1) + 1 else first - 1
        val step = if (forward) 1 else -1
        val span = prediction.sample(first, forward)
        val requests = ArrayList<ThumbnailRequest>(span)
        repeat(span) { slot ->
            val index = start + step * prediction.offset(slot)
            if (index in 0 until itemCount) requestAt(index)?.let { requests += it }
        }
        // Join overlapping work before retiring the old waiters. Otherwise the scheduler
        // cancels in-flight decodes even when the next window needs the same pixels.
        val old = handle
        handle = if (requests.isEmpty()) null else pipeline.prefetch(requests)
        old?.cancel()
    }

    fun cancel() {
        prediction.reset()
        handle?.cancel()
        handle = null
        previousFirst = -1
        previousLast = -1
        previousCount = -1
        forward = true
    }
}
