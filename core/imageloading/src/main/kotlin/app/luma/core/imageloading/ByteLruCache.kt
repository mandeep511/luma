package app.luma.core.imageloading

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

/** Byte size of a cached value; a fun interface so the result never boxes. */
fun interface Sizer<V> {
    fun sizeOf(value: V): Long
}

/**
 * Byte-bounded LRU. Lookups are a hash probe plus a relink, with no allocation, so it is safe in a
 * cell's draw/attach path. Thread-safe: decoder threads insert while the main thread peeks.
 *
 * Reads do not queue behind a decode insert or its eviction. An uncontended read takes the exact
 * LRU order and touches recency; under contention it answers from a lock-free value index and
 * skips the touch. That makes a visible tile's `peek` independent of a decoder holding the order
 * lock through a trim, while the order remains exact whenever the main thread and a writer are not
 * overlapping (the common case). Evicted values are only dropped, never recycled: a painter may
 * still be drawing one, and the platform frees hardware bitmaps when the last reference goes.
 */
class ByteLruCache<K : Any, V : Any>(maxBytes: Long, private val sizer: Sizer<V>) {
    private fun sizeOf(v: V): Long = sizer.sizeOf(v)

    private val order = LinkedHashMap<K, V>(256, 0.75f, true)
    /** Lock-free value index: a contended `get` reads here instead of waiting for [lock]. */
    private val values = ConcurrentHashMap<K, V>()
    private val lock = ReentrantLock()

    @Volatile private var size = 0L

    var maxBytes: Long = maxBytes
        private set

    val sizeBytes: Long
        get() = size

    val count: Int
        get() = values.size

    operator fun get(key: K): V? {
        // Exact LRU when the order lock is free; never wait behind a decoder's insertion/trim.
        if (lock.tryLock()) {
            return try {
                order[key]
            } finally {
                lock.unlock()
            }
        }
        return values[key]
    }

    /** Stores [value], replacing any previous value for [key], then trims to the budget. */
    fun put(key: K, value: V) {
        val bytes = sizeOf(value)
        if (bytes > maxBytes) return
        lock.lock()
        try {
            // Keep the lock-free index and the order map in one critical section; a reader that
            // cannot take the lock answers from the previous consistent index instead.
            values[key] = value
            order.put(key, value)?.let { size -= sizeOf(it) }
            size += bytes
            trimTo(maxBytes)
        } finally {
            lock.unlock()
        }
    }

    fun remove(key: K): V? {
        lock.lock()
        return try {
            val removed = order.remove(key)
            if (removed != null) size -= sizeOf(removed)
            values.remove(key)
            removed
        } finally {
            lock.unlock()
        }
    }

    /** Shrinks to [fraction] of the budget (memory pressure); the budget itself is unchanged. */
    fun trimToFraction(fraction: Float) {
        lock.lock()
        try {
            trimTo((maxBytes * fraction).toLong())
        } finally {
            lock.unlock()
        }
    }

    fun clear() {
        lock.lock()
        try {
            order.clear()
            values.clear()
            size = 0
        } finally {
            lock.unlock()
        }
    }

    private fun trimTo(limit: Long) {
        val it = order.entries.iterator()
        while (size > limit && it.hasNext()) {
            val eldest = it.next()
            size -= sizeOf(eldest.value)
            values.remove(eldest.key, eldest.value)
            it.remove()
        }
    }
}
