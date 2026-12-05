package app.luma.core.imageloading

/**
 * One viewport's speculative work. Two rows ahead of travel, nearest first, at most 32 metadata
 * lookups/requests. The caller supplies grid indices (including its headers) and returns null for
 * anything without an already available media reference. No storage reads or bitmap ownership.
 * Main-thread confined, like the LazyGridState that drives it.
 */
class ViewportPrefetch(
    private val pipeline: ThumbnailPipeline,
    columns: Int,
    private val requestAt: (Int) -> ThumbnailRequest?,
) {
    init { require(columns > 0) }
    private val span = columns.coerceAtMost(16) * 2
    private var previousFirst = -1
    private var previousLast = -1
    private var previousCount = -1
    private var forward = true
    private var handle: PrefetchHandle? = null

    fun update(first: Int, last: Int, itemCount: Int) {
        if (first == previousFirst && last == previousLast && itemCount == previousCount) return
        handle?.cancel()
        handle = null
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
            forward = true
            previousFirst = -1
            previousLast = -1
            return
        }
        val start = if (forward) last.coerceAtMost(itemCount - 1) + 1 else first - 1
        val step = if (forward) 1 else -1
        val requests = ArrayList<ThumbnailRequest>(span)
        var index = start
        repeat(span) {
            if (index in 0 until itemCount) requestAt(index)?.let { requests += it }
            index += step
        }
        if (requests.isNotEmpty()) handle = pipeline.prefetch(requests)
    }

    fun cancel() {
        handle?.cancel()
        handle = null
        previousFirst = -1
        previousLast = -1
        previousCount = -1
        forward = true
    }
}
