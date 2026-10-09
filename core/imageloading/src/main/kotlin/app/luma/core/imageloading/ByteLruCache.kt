package app.luma.core.imageloading

/** Byte size of a cached value; a fun interface so the result never boxes. */
fun interface Sizer<V> {
    fun sizeOf(value: V): Long
}

/**
 * Byte-bounded LRU. Lookups are a hash probe plus a relink, with no allocation, so it is safe in a
 * cell's draw/attach path. Thread-safe (one short lock; decoder threads insert while the main
 * thread peeks).
 *
 * Evicted values are only dropped, never recycled: a painter may still be drawing one, and the
 * platform frees hardware bitmaps when the last reference goes.
 */
class ByteLruCache<K : Any, V : Any>(maxBytes: Long, private val sizer: Sizer<V>) {
    private fun sizeOf(v: V): Long = sizer.sizeOf(v)

    private val map = LinkedHashMap<K, V>(256, 0.75f, true)
    private var size = 0L

    var maxBytes: Long = maxBytes
        private set

    val sizeBytes: Long
        get() = synchronized(this) { size }

    val count: Int
        get() = synchronized(this) { map.size }

    operator fun get(key: K): V? = synchronized(this) { map[key] }

    /** Stores [value], replacing any previous value for [key], then trims to the budget. */
    fun put(key: K, value: V) {
        val bytes = sizeOf(value)
        synchronized(this) {
            if (bytes > maxBytes) return
            map.put(key, value)?.let { size -= sizeOf(it) }
            size += bytes
            trimTo(maxBytes)
        }
    }

    fun remove(key: K): V? = synchronized(this) { map.remove(key)?.also { size -= sizeOf(it) } }

    /** Shrinks to [fraction] of the budget (memory pressure); the budget itself is unchanged. */
    fun trimToFraction(fraction: Float) =
        synchronized(this) { trimTo((maxBytes * fraction).toLong()) }

    fun clear() =
        synchronized(this) {
            map.clear()
            size = 0
        }

    private fun trimTo(limit: Long) {
        val it = map.entries.iterator()
        while (size > limit && it.hasNext()) {
            val eldest = it.next()
            size -= sizeOf(eldest.value)
            it.remove()
        }
    }
}
