package app.luma.core.telemetry

import java.util.Random
import kotlin.math.abs
import org.junit.Test

class BucketsTest {
    @Test
    fun indexIsMonotoneAndContiguousForSmallValues() {
        for (s in 1..6) {
            var prev = Buckets.index(0, s)
            assertEquals(0, prev)
            for (v in 1L..200_000L) {
                val i = Buckets.index(v, s)
                assertTrue(i == prev || i == prev + 1, "gap at v=$v s=$s: $prev -> $i")
                prev = i
            }
        }
    }

    @Test
    fun edgeValuesRoundTripThroughBounds() {
        for (s in 1..6) {
            val values = ArrayList<Long>()
            values += listOf(0L, 1L, 2L, Long.MAX_VALUE, Long.MAX_VALUE - 1)
            for (k in 1..62) values += listOf((1L shl k) - 1, 1L shl k, (1L shl k) + 1)
            for (v in values) {
                val i = Buckets.index(v, s)
                assertTrue(Buckets.lowerBound(i, s) <= v, "lower > v for v=$v s=$s")
                assertTrue(
                    v < Buckets.upperBound(i, s) || Buckets.upperBound(i, s) == Long.MAX_VALUE,
                    "v beyond bucket v=$v s=$s",
                )
            }
        }
    }

    @Test
    fun boundsAreRandomAccurate() {
        val r = Random(7)
        repeat(100_000) {
            val v = (r.nextLong() and Long.MAX_VALUE) ushr r.nextInt(63)
            val i = Buckets.index(v, 3)
            assertTrue(Buckets.lowerBound(i, 3) <= v)
            assertTrue(Buckets.index(Buckets.lowerBound(i, 3), 3) == i)
        }
    }

    @Test
    fun bucketWidthIsAtMostOneOverSubBuckets() {
        for (s in 1..5) {
            for (i in (1 shl s) until (1 shl s) + 600) {
                val lo = Buckets.lowerBound(i, s).toDouble()
                val hi = Buckets.upperBound(i, s).toDouble()
                assertTrue((hi - lo) / lo <= 1.0 / (1 shl s) + 1e-12, "bucket $i s=$s too wide")
            }
        }
    }

    @Test
    fun negativeAndOutOfRangeValuesClamp() {
        val sc = BucketScheme(3, 100L, 10_000L)
        assertEquals(0, sc.indexOf(-5))
        assertEquals(0, sc.indexOf(0))
        assertEquals(0, sc.indexOf(99))
        assertEquals(sc.size - 1, sc.indexOf(10_000))
        assertEquals(sc.size - 1, sc.indexOf(Long.MAX_VALUE))
        assertTrue(sc.size in 40..70)
    }

    private fun exactPercentile(sorted: LongArray, p: Double): Long {
        val rank = maxOf(1, Math.ceil(p * sorted.size).toInt())
        return sorted[rank - 1]
    }

    private fun check(name: String, samples: LongArray, subBits: Int, bound: Double) {
        val scheme = BucketScheme(subBits, 0L, 1L shl 40)
        val counts = java.util.TreeMap<Int, Long>()
        var sum = 0L
        for (v in samples) {
            counts.merge(scheme.indexOf(v), 1L, Long::plus)
            sum += v
        }
        val h = HistogramData(scheme, counts.keys.toIntArray(), counts.values.toLongArray(), sum)
        val sorted = samples.sortedArray()
        for (p in doubleArrayOf(0.01, 0.1, 0.5, 0.75, 0.9, 0.95, 0.99, 0.999)) {
            val exact = exactPercentile(sorted, p)
            val est = h.percentile(p)
            if (exact == 0L) {
                assertEquals(0.0, est, "$name p=$p")
            } else {
                val err = abs(est - exact) / exact
                assertTrue(
                    err <= bound + 1e-9,
                    "$name subBits=$subBits p=$p exact=$exact est=$est err=$err",
                )
            }
        }
        assertEquals(samples.size.toLong(), h.count)
        assertEquals(sum, h.sum)
    }

    @Test
    fun percentileErrorStaysWithinSixPointTwoFivePercent() {
        val r = Random(42)
        val n = 200_000
        val lognormal =
            LongArray(n) { Math.exp(Math.log(2_000.0) + r.nextGaussian() * 0.9).toLong() }
        val bimodal =
            LongArray(n) {
                if (r.nextBoolean()) 300L + r.nextInt(100) else 40_000L + r.nextInt(20_000)
            }
        val uniform = LongArray(n) { 1L + r.nextInt(1_000_000) }
        val tiny = LongArray(n) { r.nextInt(12).toLong() }
        check("lognormal", lognormal, 3, 0.0625)
        check("bimodal", bimodal, 3, 0.0625)
        check("uniform", uniform, 3, 0.0625)
        check("tiny", tiny, 3, 0.0625)
        // Coarser schemes widen the bound to 1 / 2^(s+1).
        check("lognormal-s2", lognormal, 2, 0.125)
        check("uniform-s2", uniform, 2, 0.125)
        check("lognormal-s5", lognormal, 5, 0.0157)
    }

    @Test
    fun histogramRecordedThroughApiMatchesSchemeMath() {
        val r = Telemetry.start(listOf(ThumbTelemetry))
        val values = longArrayOf(1, 10, 100, 1_000, 123_456, 10_000_000_000L)
        for (v in values) ThumbTelemetry.decodeUs.record(Format.Heif, v)
        val out = LongArray(r.stripedSlots)
        val reg = Cells.registry!!
        Cells.snapshotStriped(out)
        val series = reg.series.first { it.key == "thumb.decode_us{Heif}" }
        val sc = ThumbTelemetry.decodeUs.scheme
        for (v in values) assertTrue(out[series.slot + sc.indexOf(v)] >= 1)
        assertEquals(values.sum(), out[series.slot + sc.size])
        Telemetry.stop()
    }
}
