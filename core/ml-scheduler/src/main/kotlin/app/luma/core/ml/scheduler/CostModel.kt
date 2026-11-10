package app.luma.core.ml.scheduler

import kotlin.math.sqrt

/**
 * Predicted p95 per cost key (`model@sig@lane@b`), learned from measured quanta (section 4.6). EWMA
 * of mean and variance; p95 ~ mean + 1.645 sigma. Seeded with calibrated or declared priors. A key
 * whose overruns (measured > 1.5x predicted) exceed 1% of samples is flagged for re-profiling;
 * until then the estimate itself absorbs the overrun.
 *
 * Thread-safe (synchronized): written by the Conductor, read by job coroutines.
 */
public class CostModel(private val alpha: Double = 0.1) {
    private class Entry(
        var mean: Double,
        var variance: Double,
        var samples: Long,
        var overruns: Long,
    )

    private val entries = HashMap<String, Entry>()

    @Synchronized
    public fun seed(key: String, p95Nanos: Long) {
        if (key !in entries)
            entries[key] = Entry(p95Nanos * 0.8, (p95Nanos * 0.12) * (p95Nanos * 0.12), 0, 0)
    }

    /** Predicted p95 for [key], or [fallback] when unknown. */
    @Synchronized
    public fun p95(key: String, fallback: Long): Long {
        val e = entries[key] ?: return fallback
        return (e.mean + 1.645 * sqrt(e.variance)).toLong()
    }

    @Synchronized
    public fun record(key: String, measuredNanos: Long, predictedNanos: Long) {
        val e = entries.getOrPut(key) { Entry(measuredNanos.toDouble(), 0.0, 0, 0) }
        val x = measuredNanos.toDouble()
        val d = x - e.mean
        e.mean += alpha * d
        e.variance = (1 - alpha) * (e.variance + alpha * d * d)
        e.samples++
        if (predictedNanos in 1 until Long.MAX_VALUE && measuredNanos > predictedNanos * 3 / 2)
            e.overruns++
    }

    /** Keys whose p99 overrun rate exceeds 1% after at least 100 samples (re-profile, shrink). */
    @Synchronized
    public fun needsReprofile(key: String): Boolean {
        val e = entries[key] ?: return false
        return e.samples >= 100 && e.overruns * 100 > e.samples
    }

    @Synchronized
    public fun snapshot(): Map<String, Long> = entries.mapValues { (_, e) ->
        (e.mean + 1.645 * sqrt(e.variance)).toLong()
    }

    public companion object {
        public fun key(model: ModelId, signature: String, lane: Lane, batch: Int): String =
            "${model.value}@$signature@${lane.name}@b$batch"
    }
}
