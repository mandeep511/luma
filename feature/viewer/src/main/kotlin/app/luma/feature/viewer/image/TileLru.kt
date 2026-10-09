package app.luma.feature.viewer.image

/**
 * Byte-bounded LRU keyed by packed tile keys. Main-thread only (no locking). [onEvict] runs for
 * every entry that leaves through eviction, [remove], [removeIf] or [clear], so the owner can drop
 * it from its draw list in the same step.
 *
 * The entry just inserted is never evicted by its own insertion, so one oversized tile still shows.
 */
internal class TileLru<T : Any>(
    private val budgetBytes: Long,
    private val sizeOf: (T) -> Int,
    private val onEvict: (key: Long, value: T) -> Unit,
) {
    private val map = LinkedHashMap<Long, T>(32, 0.75f, true)

    var bytes: Long = 0L
        private set

    val size: Int
        get() = map.size

    /** Membership without touching recency. */
    operator fun contains(key: Long): Boolean = map.containsKey(key)

    /** Marks [key] most recently used (it is on screen again). */
    fun touch(key: Long) {
        map[key]
    }

    fun put(key: Long, value: T) {
        map.put(key, value)?.let { old ->
            bytes -= sizeOf(old)
            onEvict(key, old)
        }
        bytes += sizeOf(value)
        trim(protect = key)
    }

    fun remove(key: Long) {
        val old = map.remove(key) ?: return
        bytes -= sizeOf(old)
        onEvict(key, old)
    }

    fun removeIf(predicate: (Long) -> Boolean) {
        val it = map.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (predicate(e.key)) {
                it.remove()
                afterRemoved(e.key, e.value)
            }
        }
    }

    fun clear() {
        val it = map.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            it.remove()
            afterRemoved(e.key, e.value)
        }
    }

    /** Keys from least to most recently used (tests, diagnostics). */
    fun keysByRecency(): List<Long> = map.keys.toList()

    private fun afterRemoved(key: Long, value: T) {
        bytes -= sizeOf(value)
        onEvict(key, value)
    }

    private fun trim(protect: Long) {
        if (bytes <= budgetBytes) return
        val it = map.entries.iterator()
        while (bytes > budgetBytes && it.hasNext()) {
            val e = it.next()
            if (e.key == protect) continue
            it.remove()
            afterRemoved(e.key, e.value)
        }
    }
}
