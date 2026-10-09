package app.luma.core.telemetry

/**
 * Log-linear (HDR style) bucket math, one count-leading-zeros per value (section 2.2).
 *
 * With `subBits = s` there are `2^s` sub-buckets per power of two, so a bucket is at most `1/2^s`
 * wide relative to its lower bound (12.5 % at s = 3) and a midpoint estimate is within 6.25 %.
 * Values below `2^s` get one exact bucket each.
 */
object Buckets {
    /** Bucket index of [v] (negative values map to bucket 0). Monotone and contiguous. */
    @JvmStatic
    fun index(v: Long, subBits: Int): Int {
        if (v < (1L shl subBits)) return if (v < 0L) 0 else v.toInt()
        val e = 63 - java.lang.Long.numberOfLeadingZeros(v) // floor(log2 v)
        return ((e - subBits + 1) shl subBits) +
            ((v ushr (e - subBits)).toInt() and ((1 shl subBits) - 1))
    }

    /** Smallest value that maps to [index]. */
    @JvmStatic
    fun lowerBound(index: Int, subBits: Int): Long {
        if (index < (1 shl subBits)) return index.toLong()
        val group = index ushr subBits
        val sub = (index and ((1 shl subBits) - 1)).toLong()
        val e = group + subBits - 1
        if (e > 62) return Long.MAX_VALUE
        return (1L shl e) or (sub shl (e - subBits))
    }

    /** Smallest value of the next bucket (exclusive upper bound). */
    @JvmStatic
    fun upperBound(index: Int, subBits: Int): Long {
        val next = lowerBound(index + 1, subBits)
        return if (next <= lowerBound(index, subBits)) Long.MAX_VALUE else next
    }
}

/**
 * A histogram's fixed range: indices are clamped so the first/last buckets absorb under/overflow.
 */
class BucketScheme(val subBits: Int, val lo: Long, val hi: Long) {
    init {
        require(subBits in 1..6) { "subBits must be 1..6" }
        require(lo in 0..hi) { "range must satisfy 0 <= lo <= hi" }
    }

    @JvmField val loIndex: Int = Buckets.index(lo, subBits)

    /** Number of buckets (the stored bucket indices are `0 until size`). */
    @JvmField val size: Int = Buckets.index(hi, subBits) - loIndex + 1

    fun indexOf(v: Long): Int {
        val i = Buckets.index(v, subBits) - loIndex
        return if (i < 0) 0 else if (i >= size) size - 1 else i
    }

    fun lowerBound(bucket: Int): Long = Buckets.lowerBound(bucket + loIndex, subBits)

    fun upperBound(bucket: Int): Long = Buckets.upperBound(bucket + loIndex, subBits)

    /** Midpoint of the integers a bucket holds; exact for width-1 buckets. */
    fun midpoint(bucket: Int): Double {
        val lo = lowerBound(bucket).toDouble()
        val hi = upperBound(bucket).toDouble() - 1.0
        return (lo + hi) / 2.0
    }
}

/** A decoded histogram: sparse non-zero buckets plus the value sum. */
class HistogramData(
    val scheme: BucketScheme,
    val buckets: IntArray,
    val counts: LongArray,
    val sum: Long,
) {
    val count: Long = counts.sum()

    val mean: Double
        get() = if (count == 0L) 0.0 else sum.toDouble() / count

    /** Nearest-rank percentile estimate (p in 0..1), the midpoint of the containing bucket. */
    fun percentile(p: Double): Double {
        if (count == 0L) return 0.0
        val rank = maxOf(1L, Math.ceil(p * count).toLong())
        var seen = 0L
        for (i in buckets.indices) {
            seen += counts[i]
            if (seen >= rank) return scheme.midpoint(buckets[i])
        }
        return scheme.midpoint(buckets.last())
    }
}
