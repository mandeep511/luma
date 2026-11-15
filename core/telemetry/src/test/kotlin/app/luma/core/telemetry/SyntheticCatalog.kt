package app.luma.core.telemetry

import java.io.File
import java.nio.file.Files
import java.util.Random

enum class Screen {
    All,
    DateScrub,
    Folders,
    Explore,
    Search,
    People,
    Viewer,
    Editor,
    Wardrobe,
    Sources,
    Diagnostics,
    Other,
}

enum class Mode {
    Idle,
    Scroll,
    Fling,
    Scrub,
    Pinch,
    Drag,
    Animating,
}

enum class CacheTier {
    Memory,
    Disk,
    Provider,
    Decode,
}

enum class Format {
    Jpeg,
    Heif,
    Png,
    Webp,
    Avif,
    Gif,
    VideoPoster,
    Other,
}

enum class Prio {
    Visible,
    Near,
    Prefetch,
    Background,
    Bulk,
}

enum class Stmt {
    S0,
    S1,
    S2,
    S3,
    S4,
    S5,
    S6,
    S7,
    S8,
    S9,
    S10,
    S11,
    S12,
    S13,
    S14,
    S15,
    S16,
    S17,
    S18,
    S19,
    S20,
    S21,
    S22,
    S23,
    S24,
    S25,
    S26,
    S27,
    S28,
    S29,
    S30,
    Other,
}

enum class Reason {
    Io,
    Oom,
    Corrupt,
    Unsupported,
    Cancelled,
    Timeout,
}

enum class Change {
    Added,
    Updated,
    Deleted,
    Tombstoned,
}

enum class Slot {
    Text,
    Image,
    Detect,
    Segment,
}

/**
 * A miniature of the section 1 catalog, sized like it: about 260 counter, 70 histogram, 40 gauge
 * series.
 */
object FrameTelemetry : MetricGroup("frame") {
    val total = counter("total", dim<Screen>(), dim<Mode>())
    val missed = counter("missed", dim<Screen>(), dim<Mode>())
    val overrunUs = histogram("overrun_us", MetricUnit.Micros, 100L..1_000_000L, dim<Screen>())
    val totalUs = histogram("total_us", MetricUnit.Micros, 500L..1_000_000L, dim<Screen>())
    val refreshHz = gauge("refresh_hz", MetricUnit.Count)
}

object ThumbTelemetry : MetricGroup("thumb") {
    val lookup = counter("lookup", dim<CacheTier>())
    val peekMiss = counter("peek_miss")
    val failed = counter("failed", dim<Reason>())
    val decodeUs = histogram("decode_us", MetricUnit.Micros, 50L..2_000_000L, dim<Format>())
    val queueUs = histogram("queue_wait_us", MetricUnit.Micros, 10L..10_000_000L, dim<Prio>())
    val memBytes = gauge("mem_bytes", MetricUnit.Bytes)
    val inflight = gauge("inflight", MetricUnit.Count, dim<Prio>())
}

object DbTelemetry : MetricGroup("db") {
    val stmt = counter("stmt", dim<Stmt>())
    val stepUs = histogram("step_us", MetricUnit.Micros, 20L..5_000_000L, dim<Stmt>())
    val txUs = histogram("tx_us", MetricUnit.Micros, 20L..5_000_000L)
    val walKib = gauge("wal_kib", MetricUnit.Kib)
}

object SyncTelemetry : MetricGroup("sync") {
    val items = counter("items", dim<Change>())
    val runUs = histogram("run_us", MetricUnit.Micros, 1_000L..60_000_000L)
    val batch = histogram("batch_size", MetricUnit.Count, 1L..10_000L, subBits = 2)
}

object MlTelemetry : MetricGroup("ml") {
    val invokeUs =
        histogram(
            "invoke_us",
            MetricUnit.Micros,
            100L..5_000_000L,
            dim<Slot>(),
            writer = Writer.Affine,
        )
    val residency = counter("residency", dim<Slot>(), dim<Slot>(), writer = Writer.Affine)
    val job = span("job", dim<Slot>(), writer = Writer.Affine, sample = Sample.oneIn(8))
    val quantum = event("quantum", sampleWith = Sample.oneIn(8))
    val queueDepth = gauge("queue_depth", MetricUnit.Count, dim<Prio>())
}

object ErrorTelemetry : MetricGroup("error") {
    val raised = counter("raised", dim<Reason>(), dim<Slot>())
    val raisedEvent = event("raised_event", minLevel = Level.BASIC, protected = true)
}

/** Fillers that bring the synthetic catalog to the section 1 estimate of series counts. */
object FillerTelemetry : MetricGroup("filler") {
    val c = (0 until 6).map { counter("c$it", dim<Mode>()) } // 42 counter series
    val g = (0 until 31).map { gauge("g$it", MetricUnit.Count) }
}

val allCatalogGroups: List<MetricGroup> =
    listOf(
        FrameTelemetry,
        ThumbTelemetry,
        DbTelemetry,
        SyncTelemetry,
        MlTelemetry,
        ErrorTelemetry,
        FillerTelemetry,
    )

/**
 * Drives randomised but reproducible recording through the public API, for storage measurements.
 */
class Sim(seed: Long = 1L) {
    private val rnd = Random(seed)
    private val counters = ArrayList<(Long) -> Unit>()
    private val hists = ArrayList<(Long) -> Unit>()
    private val gauges = ArrayList<(Long) -> Unit>()

    init {
        for (s in Screen.entries) {
            for (m in Mode.entries) {
                counters.add { FrameTelemetry.total.add(s, m, it) }
                counters.add { FrameTelemetry.missed.add(s, m, it) }
            }
            hists.add { FrameTelemetry.overrunUs.record(s, it) }
            hists.add { FrameTelemetry.totalUs.record(s, it) }
        }
        for (t in CacheTier.entries) counters.add { ThumbTelemetry.lookup.add(t, it) }
        for (r in Reason.entries) counters.add { ThumbTelemetry.failed.add(r, it) }
        for (f in Format.entries) hists.add { ThumbTelemetry.decodeUs.record(f, it) }
        for (p in Prio.entries) {
            hists.add { ThumbTelemetry.queueUs.record(p, it) }
            gauges.add { ThumbTelemetry.inflight.set(p, it) }
        }
        for (s in Stmt.entries) {
            counters.add { DbTelemetry.stmt.add(s, it) }
            hists.add { DbTelemetry.stepUs.record(s, it) }
        }
        for (c in Change.entries) counters.add { SyncTelemetry.items.add(c, it) }
        for (s in Slot.entries) hists.add { MlTelemetry.invokeUs.record(s, it) }
        gauges.add { FrameTelemetry.refreshHz.set(it) }
        gauges.add { ThumbTelemetry.memBytes.set(it) }
        gauges.add { DbTelemetry.walKib.set(it) }
        for (c in FillerTelemetry.c) for (m in Mode.entries) counters.add { c.add(m, it) }
        for (g in FillerTelemetry.g) gauges.add { g.set(it) }
    }

    val counterSeries: Int
        get() = counters.size

    val histSeries: Int
        get() = hists.size

    val gaugeSeries: Int
        get() = gauges.size

    private fun lognormal(medianUs: Double): Long =
        Math.exp(Math.log(medianUs) + rnd.nextGaussian() * 0.7).toLong()

    /**
     * One window of activity: [counters] non-zero counters, [hists] non-zero histograms with
     * [samplesPerHist] samples each, [gauges] changed gauges.
     */
    fun window(counters: Int, hists: Int, gauges: Int, samplesPerHist: Int = 40) {
        repeat(counters) { this.counters[rnd.nextInt(this.counters.size)](1L + rnd.nextInt(500)) }
        repeat(hists) {
            val h = this.hists[rnd.nextInt(this.hists.size)]
            val median = 200.0 * (1 + rnd.nextInt(60))
            repeat(samplesPerHist) { h(lognormal(median)) }
        }
        repeat(gauges) {
            this.gauges[rnd.nextInt(this.gauges.size)](rnd.nextInt(1_000_000).toLong())
        }
    }
}

class FakeClock(var wall: Long = 1_760_000_000_000L, var nanos: Long = 1_000_000_000L) :
    TelemetryClock {
    override fun wallMs(): Long = wall

    override fun nanos(): Long = nanos

    fun advance(ms: Long) {
        wall += ms
        nanos += ms * 1_000_000L
    }
}

/**
 * A temp root that never outlives the test JVM. The Gradle convention plugins already redirect
 * `java.io.tmpdir` into `build/test-tmp`, so this is mostly about not leaving telemetry fixtures
 * behind between incremental runs. One shared root and one shutdown hook keep the exit cheap even
 * though the telemetry suite creates hundreds of directories.
 */
private val telemetryTempRoot: File by lazy {
    Files.createTempDirectory("luma-tel").toFile().also { root ->
        Runtime.getRuntime().addShutdownHook(Thread { root.deleteRecursively() })
    }
}

fun tempDir(prefix: String = "luma-tel"): File =
    Files.createTempDirectory(telemetryTempRoot.toPath(), prefix).toFile()

fun File.dirSize(): Long = walkTopDown().filter { it.isFile }.sumOf { it.length() }
