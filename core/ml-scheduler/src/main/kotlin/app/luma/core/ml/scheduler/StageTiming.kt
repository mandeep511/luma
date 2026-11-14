package app.luma.core.ml.scheduler

/**
 * Stage timing for the CPU bulk path (decode, prep, invoke, OCR, persist).
 *
 * The point is a *reproducible* CPU baseline on a device: the accelerator bake-off reports one
 * number per photo (open/invoke), which says nothing about where a slow pass spends its time and
 * cannot tell a decode problem from an invoke problem. This records named stage samples with
 * fixed-size rings and prints nearest-rank p50/p95 with the same definition the host harness uses
 * (`ml/acceleration/bakeoff/logcat.py`), so the app's own summary and the host parser agree.
 *
 * Cost when disabled: one volatile read per call. When enabled: one monitor and one array store per
 * sample; snapshots allocate, recording does not. Nothing here changes an output: it only reads
 * `System.nanoTime()` around work that already happens.
 *
 * Recording is process-wide because the bulk loops and the lane threads that run the quanta are
 * different coroutines; the stage name carries the node (`embed.image.invoke`), so attribution does
 * not depend on which thread called.
 */
public class StageTimer(public val capacity: Int = 4096) {
    private class Samples(val values: LongArray) {
        var seen: Int = 0
        var cursor: Int = 0
        var capped: Boolean = false
    }

    /** One stage's distribution. [p50Nanos]/[p95Nanos] are nearest-rank over the kept samples. */
    public class Stage(
        public val name: String,
        public val samples: Int,
        public val p50Nanos: Long,
        public val p95Nanos: Long,
        public val maxNanos: Long,
        public val sumNanos: Long,
        /** True when more samples arrived than the ring kept: [samples] is the kept count. */
        public val capped: Boolean,
    ) {
        public fun p50Millis(): Long = p50Nanos / MS

        public fun p95Millis(): Long = p95Nanos / MS

        /** `stage=… n=… p50=…ms p95=…ms max=…ms capped=…` (logcat-parseable, integer ms). */
        public fun line(): String =
            "stage=$name n=$samples p50=${p50Millis()} p95=${p95Millis()} " +
                "max=${maxNanos / MS} capped=$capped"
    }

    private val stages = HashMap<String, Samples>()
    private val lock = Any()

    public fun record(stage: String, nanos: Long) {
        if (nanos < 0) return
        synchronized(lock) {
            val s = stages.getOrPut(stage) { Samples(LongArray(capacity)) }
            if (s.seen < s.values.size) s.seen++ else s.capped = true
            s.values[s.cursor] = nanos
            s.cursor = (s.cursor + 1) % s.values.size
        }
    }

    public fun snapshot(): List<Stage> =
        synchronized(lock) {
            stages.map { (name, s) -> summarise(name, s) }.sortedBy { it.name }
        }

    public fun reset() {
        synchronized(lock) { stages.clear() }
    }

    private fun summarise(name: String, s: Samples): Stage {
        if (s.seen == 0) return Stage(name, 0, 0, 0, 0, 0, s.capped)
        val sorted = LongArray(s.seen) { s.values[it] }.apply { sort() }
        var sum = 0L
        for (v in sorted) sum += v
        return Stage(
            name = name,
            samples = s.seen,
            p50Nanos = Percentiles.p50(sorted),
            p95Nanos = Percentiles.p95(sorted),
            maxNanos = sorted[sorted.size - 1],
            sumNanos = sum,
            capped = s.capped,
        )
    }
}

/**
 * Nearest-rank percentiles over an ascending array, matching the host harness exactly: `p50 =
 * sorted[n / 2]`, `p95 = sorted[ceil(0.95 n) - 1]`.
 */
public object Percentiles {
    public fun p50(sorted: LongArray): Long {
        require(sorted.isNotEmpty()) { "no samples" }
        return sorted[sorted.size / 2]
    }

    public fun p95(sorted: LongArray): Long {
        require(sorted.isNotEmpty()) { "no samples" }
        val rank = ((95L * sorted.size + 99L) / 100L - 1L).toInt()
        return sorted[rank.coerceIn(0, sorted.size - 1)]
    }
}

/**
 * The process-wide stage trace. Off by default; the Android host turns it on for debug builds (and
 * the debug broadcast can turn it off) so a release build pays one volatile read per stage.
 */
public object CpuStages {
    @Volatile public var enabled: Boolean = false

    private val timer = StageTimer()

    public fun record(stage: String, nanos: Long) {
        if (enabled) timer.record(stage, nanos)
    }

    public fun snapshot(): List<StageTimer.Stage> = timer.snapshot()

    /** Snapshots and clears, so a window summary describes only the window it names. */
    public fun drain(): List<StageTimer.Stage> {
        val out = timer.snapshot()
        timer.reset()
        return out
    }

    public fun reset() = timer.reset()

    /**
     * One line per stage under `perf <header>`; the host summariser folds these into the baseline
     * table. Empty trace logs nothing (an idle window must not look like a measurement).
     */
    public fun logSummary(header: String) {
        for (stage in drain()) MlLog.info("perf $header ${stage.line()}")
    }
}
