package app.luma.core.telemetry

import app.luma.core.telemetry.codec.Accumulator
import app.luma.core.telemetry.codec.Block
import app.luma.core.telemetry.codec.DefKind
import app.luma.core.telemetry.codec.Dictionary
import app.luma.core.telemetry.store.EventStore
import app.luma.core.telemetry.store.Layout
import app.luma.core.telemetry.store.Maintenance
import app.luma.core.telemetry.store.Policy
import app.luma.core.telemetry.store.SegmentStore
import app.luma.core.telemetry.store.Tier
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * Turns cumulative cells into persisted windows (sections 3.1, 4, 5.5). Owned by the
 * `luma-telemetry` thread: [tick] every 60 s (snapshot, delta, encode into a reused buffer),
 * [persist] every 5 minutes and on `ON_STOP`. Nothing here is ever called from a hot path.
 *
 * Cells are never reset: the flusher keeps the previous cumulative snapshot and writes the
 * difference, so there is no read-reset race and no lost update.
 */
class Flusher(
    private val registry: Registry,
    private val dictionary: Dictionary,
    private val store: SegmentStore,
    private val events: EventStore,
    private val maintenance: Maintenance,
    private val clock: TelemetryClock = TelemetryClock.System,
    private val zone: ZoneId = store.zone,
) : TelemetryControl {
    private val series = registry.series
    private val dictIds = IntArray(series.size) { -1 }
    private val eventDictIds = IntArray(registry.events.size) { -1 }

    private val curStriped = LongArray(registry.stripedSlots)
    private val curAffine = LongArray(registry.affineSlots)
    private val prevStriped = LongArray(registry.stripedSlots)
    private val prevAffine = LongArray(registry.affineSlots)
    private val prevGaugeLast = LongArray(registry.gaugeSlots) { Long.MIN_VALUE }
    private val prevGaugeMax = LongArray(registry.gaugeSlots) { Long.MIN_VALUE }

    private val keysC = LongArray(series.size)
    private val valsC = LongArray(series.size)
    private val keysG = LongArray(series.size)
    private val keysH = LongArray(series.size)
    private val histBuckets = arrayOfNulls<IntArray>(series.size)
    private val histCounts = arrayOfNulls<LongArray>(series.size)
    private val histSums = LongArray(series.size)
    private val gLast = LongArray(series.size)
    private val gMax = LongArray(series.size)

    private val hourAcc = Accumulator()
    private val dayAcc = Accumulator()
    private var curHour = Long.MIN_VALUE
    private var curDay: String? = null

    private var lastWall = clock.wallMs()
    private var lastNs = clock.nanos()
    private var first = true
    @Volatile private var lastUsage = HashMap<StoreTier, Long>()

    /** Bytes per tier as of the last persist: no file listing on a Diagnostics tick. */
    val lastUsageBytes: Map<StoreTier, Long>
        get() = lastUsage

    /** Bytes of the most recent encoded minute block, for `tel.encode_bytes`. */
    var lastBlockBytes = 0
        private set

    init {
        for (t in StoreTier.entries) {
            TelemetryStats.diskBytes.bind(t) { lastUsage[t] ?: 0L }
        }
    }

    override var level: Int
        get() = Cells.level
        set(value) {
            Telemetry.level = value
        }

    override fun flushNow(sync: Boolean) {
        tick()
        persist(sync)
    }

    /**
     * Startup catch-up (section 5.5): rebuilds any hour with minute blocks but no hour block (the
     * process died mid-hour), any past day with hour blocks but no day block, and seeds the
     * in-memory accumulators with the current hour and day so a restart never writes a partial
     * rollup.
     */
    fun recover() {
        val nowMin = Math.floorDiv(clock.wallMs(), 60_000L)
        val nowHour = Math.floorDiv(nowMin, 60L)
        val today = Layout.key(Tier.Minute, nowMin, zone)
        val minutes = store.readBlocks(Tier.Minute)
        val haveHours = store.readBlocks(Tier.Hour).map { it.windowStartMin }.toHashSet()

        val byHour = minutes.groupBy { Math.floorDiv(it.windowStartMin, 60L) }.toSortedMap()
        for ((h, blocks) in byHour) {
            if (h < nowHour && h * 60 !in haveHours) {
                store.append(Tier.Hour, Accumulator.merge(blocks, h * 60))
            }
        }
        curHour = nowHour
        hourAcc.clear()
        byHour[nowHour]?.forEach { hourAcc.add(it) }
        store.persist(false)

        val haveDays =
            store
                .readBlocks(Tier.Day)
                .map { Layout.key(Tier.Day, it.windowStartMin, zone) }
                .toHashSet()
        val hours = store.readBlocks(Tier.Hour)
        val byDay = hours.groupBy { Layout.key(Tier.Minute, it.windowStartMin, zone) }.toSortedMap()
        for ((day, blocks) in byDay) {
            if (
                day < today &&
                    Layout.key(Tier.Day, blocks.first().windowStartMin, zone) !in haveDays
            ) {
                store.append(Tier.Day, Accumulator.merge(blocks, dayStartMin(day)))
            }
        }
        curDay = today
        dayAcc.clear()
        hours
            .filter { Layout.key(Tier.Minute, it.windowStartMin, zone) == today }
            .forEach { dayAcc.add(it) }
        minutes
            .filter { Math.floorDiv(it.windowStartMin, 60L) == nowHour }
            .forEach { dayAcc.add(it) }
        store.persist(false)
    }

    /**
     * "Delete telemetry" (diagnostics.md section 4.6): flushes, then removes every segment, event
     * and artifact under [root] (the crash mmap and the `ml/` subtree belong to other writers and
     * stay), and re-seeds the dictionary. Cumulative cells are untouched, so later deltas are still
     * correct.
     */
    fun deleteAllData(root: File) {
        persist(false)
        hourAcc.clear()
        dayAcc.clear()
        root
            .walkBottomUp()
            .filter {
                it != root && it.name != "crash.mmap" && !it.relativeTo(root).path.startsWith("ml")
            }
            .forEach { it.delete() }
        dictionary.rewriteAll(false)
        lastUsage = HashMap(maintenance.usage())
    }

    private fun dayStartMin(key: String): Long =
        LocalDate.parse(key).atStartOfDay(zone).toEpochSecond() / 60L

    // ---- window ---------------------------------------------------------------------------------

    /** Closes the current window. Returns the minute block, or null if nothing was recorded. */
    fun tick(): Block? {
        val t0 = System.nanoTime()
        val nowWall = clock.wallMs()
        val nowNs = clock.nanos()
        Telemetry.revertDebugIfExpired(t0)
        val level = Cells.level
        if (level == Level.OFF) {
            // Off: nothing recorded, nothing written; keep the clock so a later window is sane.
            lastWall = nowWall
            lastNs = nowNs
            return null
        }
        Cells.snapshotStriped(curStriped)
        Cells.snapshotAffine(curAffine)
        TelemetryStats.level.set(level.toLong())

        var nC = 0
        var nG = 0
        var nH = 0
        var nonFlushHistograms = 0
        for (i in series.indices) {
            val s = series[i]
            val m = s.metric
            when (m.kind) {
                Metric.COUNTER -> {
                    val slot = s.slot
                    val d =
                        if (m.affine) curAffine[slot] - prevAffine[slot]
                        else curStriped[slot] - prevStriped[slot]
                    if (d > 0L) {
                        keysC[nC] = (dictId(i).toLong() shl 32) or nC.toLong()
                        valsC[nC] = d
                        nC++
                    }
                }
                Metric.HISTOGRAM -> {
                    val h = m as HistogramBase
                    val cur = if (m.affine) curAffine else curStriped
                    val prev = if (m.affine) prevAffine else prevStriped
                    val slot = s.slot
                    var nz = 0
                    for (b in 0 until h.buckets) if (cur[slot + b] - prev[slot + b] > 0L) nz++
                    if (nz > 0) {
                        if (m !== TelemetryStats.flushUs) nonFlushHistograms++
                        val idx = IntArray(nz)
                        val cnt = LongArray(nz)
                        var k = 0
                        for (b in 0 until h.buckets) {
                            val d = cur[slot + b] - prev[slot + b]
                            if (d > 0L) {
                                idx[k] = b
                                cnt[k] = d
                                k++
                            }
                        }
                        histBuckets[nH] = idx
                        histCounts[nH] = cnt
                        histSums[nH] = cur[slot + h.buckets] - prev[slot + h.buckets]
                        keysH[nH] = (dictId(i).toLong() shl 32) or nH.toLong()
                        nH++
                    }
                }
                Metric.GAUGE -> {
                    if (level < m.gate) continue
                    val g = m as GaugeBase
                    val gi = m.base + s.index
                    val src = g.sources.get(s.index)
                    var last: Long
                    var max: Long
                    if (src != null) {
                        last = src.read()
                        max = last
                    } else {
                        last = Cells.gaugeLast.get(gi)
                        if (last == Long.MIN_VALUE) continue // never set
                        max = Cells.gaugeMax.getAndSet(gi, Long.MIN_VALUE)
                        if (max == Long.MIN_VALUE) continue // not set since the last window
                        if (max < last) max = last
                    }
                    if (last != prevGaugeLast[gi] || max != prevGaugeMax[gi]) {
                        prevGaugeLast[gi] = last
                        prevGaugeMax[gi] = max
                        gLast[nG] = last
                        gMax[nG] = max
                        keysG[nG] = (dictId(i).toLong() shl 32) or nG.toLong()
                        nG++
                    }
                }
            }
        }
        System.arraycopy(curStriped, 0, prevStriped, 0, curStriped.size)
        System.arraycopy(curAffine, 0, prevAffine, 0, curAffine.size)

        val wallDelta = nowWall - lastWall
        val nsDelta = nowNs - lastNs
        var flags = level and Block.LEVEL_MASK
        if (first) flags = flags or Block.PROCESS_START or Block.PARTIAL
        if (Math.abs(wallDelta - nsDelta / 1_000_000L) > 2_000L) flags = flags or Block.CLOCK_JUMP
        val startMin = Math.floorDiv(lastWall, 60_000L)
        val durationSec = maxOf(0L, (nsDelta + 500_000_000L) / 1_000_000_000L).toInt()
        lastWall = nowWall
        lastNs = nowNs
        first = false

        var block: Block? = null
        // The previous tick's duration alone must not create another block forever.
        if (nC + nG + nonFlushHistograms > 0) {
            java.util.Arrays.sort(keysC, 0, nC)
            java.util.Arrays.sort(keysG, 0, nG)
            java.util.Arrays.sort(keysH, 0, nH)
            val cIds = IntArray(nC)
            val cVals = LongArray(nC)
            for (i in 0 until nC) {
                cIds[i] = (keysC[i] ushr 32).toInt()
                cVals[i] = valsC[(keysC[i] and 0xFFFF_FFFFL).toInt()]
            }
            val gIds = IntArray(nG)
            val gL = LongArray(nG)
            val gM = LongArray(nG)
            for (i in 0 until nG) {
                gIds[i] = (keysG[i] ushr 32).toInt()
                val p = (keysG[i] and 0xFFFF_FFFFL).toInt()
                gL[i] = gLast[p]
                gM[i] = gMax[p]
            }
            val hIds = IntArray(nH)
            val hIdx = Array(nH) { IntArray(0) }
            val hCnt = Array(nH) { LongArray(0) }
            val hSum = LongArray(nH)
            for (i in 0 until nH) {
                hIds[i] = (keysH[i] ushr 32).toInt()
                val p = (keysH[i] and 0xFFFF_FFFFL).toInt()
                hIdx[i] = histBuckets[p]!!
                hCnt[i] = histCounts[p]!!
                hSum[i] = histSums[p]
                histBuckets[p] = null
                histCounts[p] = null
            }
            block =
                Block(
                    startMin,
                    durationSec,
                    flags,
                    cIds,
                    cVals,
                    gIds,
                    gL,
                    gM,
                    hIds,
                    hIdx,
                    hCnt,
                    hSum,
                )
            store.append(Tier.Minute, block)
        }

        if (block != null) {
            val blockHour = Math.floorDiv(block.windowStartMin, 60L)
            if (curHour != blockHour) {
                flushHour()
                curHour = blockHour
            }
            hourAcc.add(block)
            val day = Layout.key(Tier.Minute, block.windowStartMin, zone)
            if (curDay != null && curDay != day) flushDay()
            curDay = day
            dayAcc.add(block)
        }
        // After the block is in: close hours/days that ended before the next window starts.
        rollBoundaries(Math.floorDiv(nowWall, 60_000L))
        drainEvents(level, nowWall, nowNs)
        for (i in 0 until Cells.eventRate.length()) Cells.eventRate.set(i, 0)

        TelemetryStats.flushUs.recordNanos((System.nanoTime() - t0))
        return block
    }

    /** First flush after a boundary writes the hour (or day) block, even when no block arrived. */
    private fun rollBoundaries(nowMin: Long) {
        val nowHour = Math.floorDiv(nowMin, 60L)
        if (curHour != Long.MIN_VALUE && nowHour != curHour) {
            flushHour()
            curHour = nowHour
        }
        val today = Layout.key(Tier.Minute, nowMin, zone)
        if (curDay != null && curDay != today) {
            flushDay()
            curDay = today
        }
    }

    private fun flushHour() {
        if (hourAcc.isEmpty) return
        store.append(Tier.Hour, hourAcc.toBlock(curHour * 60L))
        hourAcc.clear()
    }

    private fun flushDay() {
        val day = curDay ?: return
        if (dayAcc.isEmpty) return
        store.append(Tier.Day, dayAcc.toBlock(dayStartMin(day)))
        dayAcc.clear()
    }

    private fun drainEvents(level: Int, nowWall: Long, nowNs: Long) {
        Cells.ring.drain { ts, defIdx, packed, a, b ->
            val def = registry.events.getOrNull(defIdx) ?: return@drain
            if (!def.isProtected && level < Level.FULL) return@drain
            var id = eventDictIds[defIdx]
            if (id < 0) {
                id =
                    dictionary.idFor(
                        DefKind.Event,
                        "",
                        0,
                        0,
                        0,
                        def.fullName,
                        emptyList(),
                        def.isProtected,
                    )
                eventDictIds[defIdx] = id
            }
            events.add(def.isProtected, nowWall - (nowNs - ts) / 1_000_000L, id, packed, a, b)
        }
    }

    private fun dictId(seriesIndex: Int): Int {
        var id = dictIds[seriesIndex]
        if (id < 0) {
            val s = series[seriesIndex]
            val m = s.metric
            val kind = DefKind.entries.first { it.code == m.kind }
            val h = m as? HistogramBase
            id =
                dictionary.idFor(
                    kind,
                    m.unit.name,
                    h?.subBits ?: 0,
                    h?.scheme?.lo ?: 0L,
                    h?.scheme?.hi ?: 0L,
                    m.fullName,
                    s.labels,
                )
            dictIds[seriesIndex] = id
        }
        return id
    }

    // ---- persistence ----------------------------------------------------------------------------

    /** Writes buffered blocks, events and dictionary entries, then retention and quota. */
    fun persist(sync: Boolean) {
        if (Cells.level == Level.OFF) return
        val t0 = System.nanoTime()
        var ok = true
        try {
            dictionary.persist(sync) // before blocks, so a block never references an unknown id
            store.persist(sync)
            events.persist(sync)
            maintenance.applyRetention(clock.wallMs())
            maintenance.enforceQuota()
            lastUsage = HashMap(maintenance.usage())
        } catch (e: java.io.IOException) {
            ok = false
        }
        TelemetryStats.flush.inc(if (ok) FlushResult.Ok else FlushResult.Fail)
        TelemetryStats.flushUs.recordNanos(System.nanoTime() - t0)
    }

    companion object {
        /** Opens the store under [root] and wires retention, quota and the dictionary. */
        fun open(
            registry: Registry,
            root: File,
            clock: TelemetryClock = TelemetryClock.System,
            zone: ZoneId = ZoneId.of("UTC"),
            policy: Policy = Policy(),
            freeSpace: () -> Long = { root.usableSpace },
        ): Flusher {
            root.mkdirs()
            val dict = Dictionary(File(root, Layout.DICT))
            val store = SegmentStore(root, zone, freeSpace)
            val maintenance = Maintenance(root, zone, policy) { TelemetryStats.quotaEvict.inc(it) }
            return Flusher(registry, dict, store, EventStore(root), maintenance, clock, zone)
        }
    }
}
