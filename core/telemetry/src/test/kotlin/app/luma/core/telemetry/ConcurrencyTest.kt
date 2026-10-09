package app.luma.core.telemetry

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Test

object ConcProbe : MetricGroup("conc") {
    val hits = counter("hits")
    val h = histogram("lat_us", MetricUnit.Micros, 1L..1_000_000L)
    val affine = counter("affine", writer = Writer.Affine)
}

class ConcurrencyTest {
    @After fun tearDown() = Telemetry.stop()

    private fun total(r: Registry, key: String): Long {
        val s = LongArray(r.stripedSlots).also { Cells.snapshotStriped(it) }
        return s[r.series.first { it.key == key }.slot]
    }

    /**
     * 8 writers (the main-like test thread, owned threads and plain threads) plus a monotonic
     * reader.
     */
    @Test
    fun eightThreadsAcrossAllStripeKindsGiveExactTotals() {
        val r = Telemetry.start(listOf(ConcProbe))
        val mainOps = 10_000_000L
        val ownedOps = 10_000_000L
        val sharedOps = 2_000_000L
        val factory = TelemetryThreadFactory("conc-owned")
        val errors = AtomicReference<Throwable?>()
        val start = CountDownLatch(1)
        val done = AtomicBoolean(false)
        val threads = ArrayList<Thread>()
        fun launch(t: Thread) {
            threads.add(t)
            t.start()
        }
        // 4 owned (single-writer lazySet), 3 plain (shared getAndAdd)
        repeat(4) {
            launch(
                factory.newThread {
                    start.await()
                    for (i in 0 until ownedOps) {
                        ConcProbe.hits.inc()
                        if (i and 3L == 0L) ConcProbe.h.record(i and 0xFFFF)
                    }
                }
            )
        }
        repeat(3) {
            launch(
                Thread {
                    start.await()
                    for (i in 0 until sharedOps) {
                        ConcProbe.hits.inc()
                        if (i and 3L == 0L) ConcProbe.h.record(i and 0xFFFF)
                    }
                }
            )
        }
        val reader = Thread {
            try {
                val key = r.series.first { it.key == "conc.hits" }.slot
                val s = LongArray(r.stripedSlots)
                var last = 0L
                start.await()
                while (!done.get()) {
                    Cells.snapshotStriped(s)
                    check(s[key] >= last) { "cumulative went backwards: $last -> ${s[key]}" }
                    last = s[key]
                }
            } catch (t: Throwable) {
                errors.set(t)
            }
        }
            .also { it.start() }
        start.countDown()
        // The test thread is the "main" stripe writer.
        for (i in 0 until mainOps) {
            ConcProbe.hits.inc()
            if (i and 3L == 0L) ConcProbe.h.record(i and 0xFFFF)
        }
        threads.forEach { it.join() }
        done.set(true)
        reader.join()
        errors.get()?.let { throw it }

        val expectedHits = mainOps + 4 * ownedOps + 3 * sharedOps
        assertEquals(expectedHits, total(r, "conc.hits"))
        val hist = r.series.first { it.key == "conc.lat_us" }
        val s = LongArray(r.stripedSlots).also { Cells.snapshotStriped(it) }
        var buckets = 0L
        for (b in 0 until ConcProbe.h.scheme.size) buckets += s[hist.slot + b]
        val expectedSamples = (mainOps + 4 * ownedOps + 3 * sharedOps + 3) / 4
        assertTrue(
            kotlin.math.abs(buckets - expectedSamples) <= 8,
            "histogram samples $buckets vs about $expectedSamples",
        )
    }

    @Test
    fun threadsBeyondThePoolFallBackToSharedStripesWithoutLosingCounts() {
        val r = Telemetry.start(listOf(ConcProbe))
        val factory = TelemetryThreadFactory("conc-many")
        val n = Cells.MAX_OWNED_STRIPES + 6
        val threads =
            (0 until n).map { factory.newThread { repeat(100_000) { ConcProbe.hits.inc() } } }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertEquals(n * 100_000L, total(r, "conc.hits"))
    }

    @Test
    fun affineMetricsAreExactWithASingleWriterAndReadableConcurrently() {
        val r = Telemetry.start(listOf(ConcProbe))
        val writer =
            TelemetryThreadFactory("conc-affine").newThread {
                repeat(3_000_000) { ConcProbe.affine.inc() }
            }
        writer.start()
        val key = r.series.first { it.key == "conc.affine" }.slot
        val s = LongArray(r.affineSlots)
        var last = 0L
        while (writer.isAlive) {
            Cells.snapshotAffine(s)
            assertTrue(s[key] >= last)
            last = s[key]
        }
        writer.join()
        Cells.snapshotAffine(s)
        assertEquals(3_000_000L, s[key])
    }

    @Test
    fun eventRingKeepsEveryPublishedEventUnderMultipleWriters() {
        class Ev : MetricGroup("evc") {
            val e = event("e")
        }
        val g = Ev()
        Telemetry.start(listOf(g), TelemetryConfig(ringCapacity = 1 shl 16))
        val writers = 4
        val per = 10_000
        val threads =
            (0 until writers).map { w ->
                Thread { for (i in 0 until per) g.e.emit(w.toLong(), i.toLong()) }
            }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        val seen = IntArray(writers)
        val last = LongArray(writers) { -1 }
        Cells.ring.drain { _, _, _, a, b ->
            seen[a.toInt()]++
            assertTrue(b > last[a.toInt()], "per-writer order must be preserved")
            last[a.toInt()] = b
        }
        assertTrue(seen.all { it == per }, "all events intact: ${seen.toList()}")
    }
}
