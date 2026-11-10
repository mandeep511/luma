package app.luma.core.telemetry.reader

import app.luma.core.telemetry.BucketScheme
import app.luma.core.telemetry.HistogramData
import app.luma.core.telemetry.codec.Block
import app.luma.core.telemetry.codec.DefKind
import app.luma.core.telemetry.codec.Dictionary
import app.luma.core.telemetry.codec.SeriesDef
import app.luma.core.telemetry.store.CrashArtifact
import app.luma.core.telemetry.store.DirSource
import app.luma.core.telemetry.store.EventStore
import app.luma.core.telemetry.store.Layout
import app.luma.core.telemetry.store.SegmentReader
import app.luma.core.telemetry.store.TelemetrySource
import app.luma.core.telemetry.store.Tier
import app.luma.core.telemetry.store.ZipSource
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CounterPoint(val windowStartMin: Long, val durationSec: Int, val value: Long)

class GaugePoint(val windowStartMin: Long, val last: Long, val max: Long)

class NamedEvent(
    val tsMs: Long,
    val name: String,
    val packed: Long,
    val a: Long,
    val b: Long,
    val isProtected: Boolean,
)

/**
 * Query API over one or more telemetry roots (directories or `.lumatel` bundles). Pure JVM, so the
 * same code runs inside the app's Diagnostics screen and in a desktop tool.
 *
 * With two processes (UI and `:ml`, section 8.2) each root has its own dictionary, so series are
 * matched by name, never by id. A series is written by one process only, so merging is a union.
 */
class TelemetryReader(private val sources: List<TelemetrySource>) {
    private class Part(val source: TelemetrySource) {
        val dict: Dictionary = Dictionary.fromBytes(source.read(Layout.DICT) ?: ByteArray(0))
        val blocks = HashMap<Tier, List<Block>>()

        fun blocks(tier: Tier): List<Block> =
            blocks.getOrPut(tier) { SegmentReader.readBlocks(source, tier) }
    }

    private val parts = sources.map { Part(it) }

    /** Series and event keys known to any source, e.g. `thumb.lookup{Memory}`. */
    fun keys(): Set<String> = parts.flatMap { p -> p.dict.entries.map { it.key } }.toSortedSet()

    fun definition(key: String): SeriesDef? = parts.firstNotNullOfOrNull { it.dict.find(key) }

    fun blockCount(tier: Tier): Int = parts.sumOf { it.blocks(tier).size }

    /** Earliest and latest window start (epoch minutes) in [tier], or null when empty. */
    fun range(tier: Tier): LongRange? {
        val all = parts.flatMap { it.blocks(tier) }.map { it.windowStartMin }
        return if (all.isEmpty()) null else all.min()..all.max()
    }

    fun counterPoints(key: String, tier: Tier): List<CounterPoint> {
        val out = ArrayList<CounterPoint>()
        for (p in parts) {
            val id = p.dict.find(key)?.id ?: continue
            for (b in p.blocks(tier)) {
                val i = b.counterIds.binarySearch(id)
                if (i >= 0)
                    out.add(CounterPoint(b.windowStartMin, b.durationSec, b.counterValues[i]))
            }
        }
        return out.sortedBy { it.windowStartMin }
    }

    fun counterTotal(
        key: String,
        tier: Tier,
        from: Long = Long.MIN_VALUE,
        to: Long = Long.MAX_VALUE,
    ): Long = counterPoints(key, tier).filter { it.windowStartMin in from..to }.sumOf { it.value }

    fun gaugePoints(key: String, tier: Tier): List<GaugePoint> {
        val out = ArrayList<GaugePoint>()
        for (p in parts) {
            val id = p.dict.find(key)?.id ?: continue
            for (b in p.blocks(tier)) {
                val i = b.gaugeIds.binarySearch(id)
                if (i >= 0) out.add(GaugePoint(b.windowStartMin, b.gaugeLast[i], b.gaugeMax[i]))
            }
        }
        return out.sortedBy { it.windowStartMin }
    }

    /**
     * Bucket-wise sum of every window in the range: exact, so p95 of an hour is the p95 of its
     * minutes.
     */
    fun histogram(
        key: String,
        tier: Tier,
        from: Long = Long.MIN_VALUE,
        to: Long = Long.MAX_VALUE,
    ): HistogramData? {
        var scheme: BucketScheme? = null
        val counts = java.util.TreeMap<Int, Long>()
        var sum = 0L
        for (p in parts) {
            val def = p.dict.find(key) ?: continue
            if (def.kind != DefKind.Histogram) continue
            scheme = BucketScheme(def.subBits, def.lo, def.hi)
            for (b in p.blocks(tier)) {
                if (b.windowStartMin !in from..to) continue
                val i = b.histIds.binarySearch(def.id)
                if (i < 0) continue
                for (j in b.histBuckets[i].indices) counts.merge(
                    b.histBuckets[i][j],
                    b.histCounts[i][j],
                    Long::plus,
                )
                sum += b.histSums[i]
            }
        }
        val s = scheme ?: return null
        return HistogramData(s, counts.keys.toIntArray(), counts.values.toLongArray(), sum)
    }

    // ---- merged views over a metric's dimensions ------------------------------------------------

    /** Every series key of metric [fullName] (`group.metric` and `group.metric{..}`). */
    fun keysOf(fullName: String): List<String> =
        keys().filter { it == fullName || it.startsWith("$fullName{") }

    /** Per-window sum over the series of [fullName] that pass [filter] (label lists). */
    fun counterPointsMerged(
        fullName: String,
        tier: Tier,
        filter: (List<String>) -> Boolean = { true },
    ): List<CounterPoint> {
        val byWindow = java.util.TreeMap<Long, LongArray>() // start -> [value, durationSec]
        for (k in keysOf(fullName)) {
            if (!filter(labelsOf(k))) continue
            for (p in counterPoints(k, tier)) {
                val a = byWindow.getOrPut(p.windowStartMin) { LongArray(2) }
                a[0] += p.value
                a[1] = maxOf(a[1], p.durationSec.toLong())
            }
        }
        return byWindow.map { (t, a) -> CounterPoint(t, a[1].toInt(), a[0]) }
    }

    fun counterTotalMerged(
        fullName: String,
        tier: Tier,
        from: Long = Long.MIN_VALUE,
        to: Long = Long.MAX_VALUE,
        filter: (List<String>) -> Boolean = { true },
    ): Long =
        counterPointsMerged(fullName, tier, filter)
            .filter { it.windowStartMin in from..to }
            .sumOf { it.value }

    /** Exact bucket-wise merge of every matching series (all screens, one mode, and so on). */
    fun histogramMerged(
        fullName: String,
        tier: Tier,
        from: Long = Long.MIN_VALUE,
        to: Long = Long.MAX_VALUE,
        filter: (List<String>) -> Boolean = { true },
    ): HistogramData? {
        var scheme: BucketScheme? = null
        val counts = java.util.TreeMap<Int, Long>()
        var sum = 0L
        for (k in keysOf(fullName)) {
            if (!filter(labelsOf(k))) continue
            val h = histogram(k, tier, from, to) ?: continue
            scheme = h.scheme
            for (i in h.buckets.indices) counts.merge(h.buckets[i], h.counts[i], Long::plus)
            sum += h.sum
        }
        val s = scheme ?: return null
        return HistogramData(s, counts.keys.toIntArray(), counts.values.toLongArray(), sum)
    }

    /**
     * Per-window p-quantile of a histogram metric, for sparklines and small multiples. Windows with
     * no samples are skipped.
     */
    fun percentileSeries(
        fullName: String,
        tier: Tier,
        p: Double,
        filter: (List<String>) -> Boolean = { true },
    ): List<Pair<Long, Double>> {
        var scheme: BucketScheme? = null
        val perWindow = java.util.TreeMap<Long, java.util.TreeMap<Int, Long>>()
        for (k in keysOf(fullName)) {
            if (!filter(labelsOf(k))) continue
            for (part in parts) {
                val def = part.dict.find(k) ?: continue
                if (def.kind != DefKind.Histogram) continue
                scheme = BucketScheme(def.subBits, def.lo, def.hi)
                for (b in part.blocks(tier)) {
                    val i = b.histIds.binarySearch(def.id)
                    if (i < 0) continue
                    val m = perWindow.getOrPut(b.windowStartMin) { java.util.TreeMap() }
                    for (j in b.histBuckets[i].indices) m.merge(
                        b.histBuckets[i][j],
                        b.histCounts[i][j],
                        Long::plus,
                    )
                }
            }
        }
        val s = scheme ?: return emptyList()
        return perWindow.map { (t, m) ->
            t to HistogramData(s, m.keys.toIntArray(), m.values.toLongArray(), 0L).percentile(p)
        }
    }

    /** Scrubbed crash / ANR / tombstone artifacts of every process, newest first. */
    fun crashArtifacts(): List<CrashArtifact> =
        parts.flatMap { CrashArtifact.readAll(it.source) }.sortedByDescending { it.tsMs }

    /** Total persisted block count over all tiers, a cheap "is there any history" probe. */
    val isEmpty: Boolean
        get() = Tier.entries.all { blockCount(it) == 0 }

    fun events(): List<NamedEvent> {
        val out = ArrayList<NamedEvent>()
        for (p in parts) {
            for (e in EventStore.read(p.source)) {
                out.add(
                    NamedEvent(
                        e.tsMs,
                        p.dict[e.defId]?.name ?: "event#${e.defId}",
                        e.packed,
                        e.a,
                        e.b,
                        e.isProtected,
                    )
                )
            }
        }
        return out.sortedBy { it.tsMs }
    }

    companion object {
        /** Label list of a series key: `a.b{X,Y}` gives `[X, Y]`. */
        fun labelsOf(key: String): List<String> {
            val open = key.indexOf('{')
            if (open < 0) return emptyList()
            return key.substring(open + 1, key.length - 1).split(',').filter { it.isNotEmpty() }
        }

        /**
         * The reader picks the tier by range (section 12): minute up to 7 d, hour to 90 d, day
         * beyond.
         */
        fun tierFor(rangeMs: Long): Tier =
            when {
                rangeMs <= 7L * 86_400_000 -> Tier.Minute
                rangeMs <= 90L * 86_400_000 -> Tier.Hour
                else -> Tier.Day
            }

        /**
         * Both processes' segments under one telemetry root (UI at the root, `:ml` under `ml/`),
         * merged by series name (section 8.2). A series is written by one process only, so the
         * merge is a union, not a sum.
         */
        fun openProcesses(root: File, ui: Boolean = true, ml: Boolean = true): TelemetryReader =
            TelemetryReader(
                buildList {
                    if (ui) add(DirSource(root))
                    if (ml) add(DirSource(File(root, ML_DIR)))
                }
            )

        const val ML_DIR = "ml"

        /** Opens a telemetry directory or a `.lumatel` zip bundle. */
        fun open(path: File): TelemetryReader =
            TelemetryReader(
                listOf(
                    if (path.isDirectory) DirSource(path)
                    else ZipSource(path.inputStream().buffered())
                )
            )

        /**
         * Writes the `.lumatel` export bundle: every segment, the dictionary, events and a summary.
         */
        fun writeBundle(root: File, out: OutputStream) {
            ZipOutputStream(out).use { zip ->
                root
                    .walkTopDown()
                    .filter { it.isFile && !it.name.endsWith(".tmp") && !it.name.endsWith(".mmap") }
                    .sortedBy { it.path }
                    .forEach { f ->
                        zip.putNextEntry(ZipEntry(f.relativeTo(root).path.replace('\\', '/')))
                        f.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                val r = TelemetryReader(listOf(DirSource(root)))
                val summary = buildString {
                    append("{\"format\":\"lumatel\",\"version\":1,\"series\":")
                        .append(r.keys().size)
                    for (t in Tier.entries) append(",\"")
                        .append(t.dir)
                        .append("Blocks\":")
                        .append(r.blockCount(t))
                    append("}")
                }
                zip.putNextEntry(ZipEntry("summary.json"))
                zip.write(summary.toByteArray())
                zip.closeEntry()
            }
        }
    }
}
