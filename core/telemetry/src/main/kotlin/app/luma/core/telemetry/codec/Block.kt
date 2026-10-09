package app.luma.core.telemetry.codec

import java.util.TreeMap

/**
 * One aggregation window (section 5.2). Series are identified by dictionary id, sorted ascending.
 *
 * Counters carry the window's delta; gauges carry last and max; histograms carry sparse bucket
 * counts (indices local to the metric's scheme) and the value sum.
 */
class Block(
    /** Window start in epoch minutes. */
    val windowStartMin: Long,
    val durationSec: Int,
    val flags: Int,
    val counterIds: IntArray,
    val counterValues: LongArray,
    val gaugeIds: IntArray,
    val gaugeLast: LongArray,
    val gaugeMax: LongArray,
    val histIds: IntArray,
    val histBuckets: Array<IntArray>,
    val histCounts: Array<LongArray>,
    val histSums: LongArray,
) {
    val isEmpty: Boolean
        get() = counterIds.isEmpty() && gaugeIds.isEmpty() && histIds.isEmpty()

    /** Structural equality (arrays by content), used by round-trip and rollup tests. */
    fun contentEquals(o: Block): Boolean =
        windowStartMin == o.windowStartMin &&
            durationSec == o.durationSec &&
            flags == o.flags &&
            counterIds.contentEquals(o.counterIds) &&
            counterValues.contentEquals(o.counterValues) &&
            gaugeIds.contentEquals(o.gaugeIds) &&
            gaugeLast.contentEquals(o.gaugeLast) &&
            gaugeMax.contentEquals(o.gaugeMax) &&
            histIds.contentEquals(o.histIds) &&
            histBuckets.size == o.histBuckets.size &&
            histBuckets.indices.all {
                histBuckets[it].contentEquals(o.histBuckets[it]) &&
                    histCounts[it].contentEquals(o.histCounts[it])
            } &&
            histSums.contentEquals(o.histSums)

    companion object {
        const val MAGIC = 0x4C
        const val VERSION = 1

        // flags
        const val LEVEL_MASK = 0x03
        const val PROCESS_START = 0x04
        const val CLOCK_JUMP = 0x08
        const val PARTIAL = 0x10

        /** Appends one framed block to [out]; [scratch] is reused between calls. */
        fun encode(b: Block, out: ByteSink, scratch: ByteSink) {
            scratch.reset()
            scratch.varint(b.windowStartMin)
            scratch.varint(b.durationSec)
            scratch.u8(b.flags)
            scratch.varint(b.counterIds.size)
            var prev = 0
            for (i in b.counterIds.indices) {
                scratch.varint(b.counterIds[i] - prev)
                prev = b.counterIds[i]
                scratch.varint(b.counterValues[i])
            }
            scratch.varint(b.gaugeIds.size)
            prev = 0
            for (i in b.gaugeIds.indices) {
                scratch.varint(b.gaugeIds[i] - prev)
                prev = b.gaugeIds[i]
                scratch.zigzag(b.gaugeLast[i])
                scratch.zigzag(b.gaugeMax[i])
            }
            scratch.varint(b.histIds.size)
            prev = 0
            for (i in b.histIds.indices) {
                scratch.varint(b.histIds[i] - prev)
                prev = b.histIds[i]
                val idx = b.histBuckets[i]
                val cnt = b.histCounts[i]
                scratch.varint(idx.size)
                var pb = 0
                for (j in idx.indices) {
                    scratch.varint(idx[j] - pb)
                    pb = idx[j]
                    scratch.varint(cnt[j])
                }
                scratch.varint(b.histSums[i])
            }
            Framing.write(out, MAGIC, VERSION, scratch)
        }

        /** Decodes every valid block in [buf]; corrupt or torn blocks are skipped individually. */
        fun decodeAll(buf: ByteArray, off: Int = 0, end: Int = buf.size): List<Block> {
            val out = ArrayList<Block>()
            for (f in Framing.scan(buf, MAGIC, off, end)) {
                if (f.version > VERSION) continue // written by a newer app; skip, never crash
                try {
                    out.add(decodeBody(ByteSource(buf, f.bodyOffset, f.bodyOffset + f.bodyLength)))
                } catch (_: CodecException) {
                    // CRC matched but the body is malformed: treat like corruption.
                }
            }
            return out
        }

        private fun decodeBody(s: ByteSource): Block {
            val start = s.varint()
            val dur = s.varintInt()
            val flags = s.u8()
            val nc = s.varintInt()
            val cIds = IntArray(nc)
            val cVals = LongArray(nc)
            var id = 0
            for (i in 0 until nc) {
                id += s.varintInt()
                cIds[i] = id
                cVals[i] = s.varint()
            }
            val ng = s.varintInt()
            val gIds = IntArray(ng)
            val gLast = LongArray(ng)
            val gMax = LongArray(ng)
            id = 0
            for (i in 0 until ng) {
                id += s.varintInt()
                gIds[i] = id
                gLast[i] = s.zigzag()
                gMax[i] = s.zigzag()
            }
            val nh = s.varintInt()
            val hIds = IntArray(nh)
            val hIdx = Array(nh) { IntArray(0) }
            val hCnt = Array(nh) { LongArray(0) }
            val hSum = LongArray(nh)
            id = 0
            for (i in 0 until nh) {
                id += s.varintInt()
                hIds[i] = id
                val nb = s.varintInt()
                val idx = IntArray(nb)
                val cnt = LongArray(nb)
                var b = 0
                for (j in 0 until nb) {
                    b += s.varintInt()
                    idx[j] = b
                    cnt[j] = s.varint()
                }
                hIdx[i] = idx
                hCnt[i] = cnt
                hSum[i] = s.varint()
            }
            return Block(start, dur, flags, cIds, cVals, gIds, gLast, gMax, hIds, hIdx, hCnt, hSum)
        }
    }
}

/**
 * Sparse in-memory accumulator used for hour and day rollups. Merge is exact: counters and
 * histogram buckets sum, so a percentile of an hour equals the percentile of its minutes merged;
 * gauges keep last-of-last and max-of-max.
 */
class Accumulator {
    private val counters = TreeMap<Int, Long>()
    private val gauges = TreeMap<Int, LongArray>() // [last, max]
    private val hists = TreeMap<Int, HistAcc>()
    private var durationSec = 0
    private var level = 0
    private var otherFlags = 0

    private class HistAcc {
        val counts = TreeMap<Int, Long>()
        var sum = 0L
    }

    val isEmpty: Boolean
        get() = counters.isEmpty() && gauges.isEmpty() && hists.isEmpty()

    /** Adds [b]; blocks must be added in time order so gauge `last` is the latest value. */
    fun add(b: Block) {
        for (i in b.counterIds.indices) counters.merge(
            b.counterIds[i],
            b.counterValues[i],
            Long::plus,
        )
        for (i in b.gaugeIds.indices) {
            val g = gauges.getOrPut(b.gaugeIds[i]) { longArrayOf(b.gaugeLast[i], b.gaugeMax[i]) }
            g[0] = b.gaugeLast[i]
            g[1] = maxOf(g[1], b.gaugeMax[i])
        }
        for (i in b.histIds.indices) {
            val h = hists.getOrPut(b.histIds[i]) { HistAcc() }
            val idx = b.histBuckets[i]
            val cnt = b.histCounts[i]
            for (j in idx.indices) h.counts.merge(idx[j], cnt[j], Long::plus)
            h.sum += b.histSums[i]
        }
        durationSec += b.durationSec
        level = maxOf(level, b.flags and Block.LEVEL_MASK)
        otherFlags = otherFlags or (b.flags and Block.LEVEL_MASK.inv())
    }

    /** Emits the merged block labelled [windowStartMin] (e.g. the hour start). */
    fun toBlock(windowStartMin: Long): Block {
        val cIds = counters.keys.toIntArray()
        val cVals = counters.values.toLongArray()
        val gIds = gauges.keys.toIntArray()
        val gLast = LongArray(gIds.size)
        val gMax = LongArray(gIds.size)
        var i = 0
        for (g in gauges.values) {
            gLast[i] = g[0]
            gMax[i] = g[1]
            i++
        }
        val hIds = hists.keys.toIntArray()
        val hIdx = Array(hIds.size) { IntArray(0) }
        val hCnt = Array(hIds.size) { LongArray(0) }
        val hSum = LongArray(hIds.size)
        i = 0
        for (h in hists.values) {
            hIdx[i] = h.counts.keys.toIntArray()
            hCnt[i] = h.counts.values.toLongArray()
            hSum[i] = h.sum
            i++
        }
        return Block(
            windowStartMin,
            durationSec,
            level or otherFlags,
            cIds,
            cVals,
            gIds,
            gLast,
            gMax,
            hIds,
            hIdx,
            hCnt,
            hSum,
        )
    }

    fun clear() {
        counters.clear()
        gauges.clear()
        hists.clear()
        durationSec = 0
        level = 0
        otherFlags = 0
    }

    companion object {
        /** Merges [blocks] (time ordered) into one block starting at [windowStartMin]. */
        fun merge(blocks: List<Block>, windowStartMin: Long): Block {
            val a = Accumulator()
            for (b in blocks) a.add(b)
            return a.toBlock(windowStartMin)
        }
    }
}
