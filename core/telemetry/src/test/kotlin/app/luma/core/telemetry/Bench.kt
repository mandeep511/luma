package app.luma.core.telemetry

import java.io.File
import java.lang.management.ManagementFactory
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLongArray
import java.util.concurrent.atomic.LongAdder

/**
 * Hot-path micro-benchmarks (section 11.2) on a plain `nanoTime` harness, no JMH dependency:
 * `./gradlew :core:telemetry:runBench`. Warm-up, then the min and median of several rounds, plus
 * allocated bytes per op from the JVM's per-thread allocation counter.
 *
 * These numbers are from a desktop JVM (C2). The gates in the design are for a physical device on
 * ART, so treat them as an upper-level sanity check, not as the device measurement.
 */
object BenchTelemetry : MetricGroup("bench") {
    val c = counter("c")
    val byMode = counter("by_mode", dim<Mode>())
    val h = histogram("h_us", MetricUnit.Micros, 50L..2_000_000L)
    val h1 = histogram("h1_us", MetricUnit.Micros, 50L..2_000_000L, dim<Format>())
    val ac = counter("ac", writer = Writer.Affine)
    val ah = histogram("ah_us", MetricUnit.Micros, 50L..2_000_000L, writer = Writer.Affine)
    val ev = event("ev")
    val g = gauge("g", MetricUnit.Count)
    val full = counter("full", minLevel = Level.FULL)
}

class BenchResult(
    val name: String,
    val minNs: Double,
    val medianNs: Double,
    val allocBytesPerOp: Double,
    val gate: String,
)

private val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
private val results = ArrayList<BenchResult>()

private fun allocated(): Long = bean.getThreadAllocatedBytes(Thread.currentThread().id)

/** Runs [body] `ops` times per round, inlined into the loop so the harness adds no call. */
private inline fun bench(
    name: String,
    gate: String,
    ops: Int = 10_000_000,
    rounds: Int = 9,
    body: (Int) -> Unit,
) {
    repeat(3) { for (i in 0 until ops / 2) body(i) }
    val times = DoubleArray(rounds)
    val a0 = allocated()
    for (r in 0 until rounds) {
        val t0 = System.nanoTime()
        for (i in 0 until ops) body(i)
        times[r] = (System.nanoTime() - t0).toDouble() / ops
    }
    val alloc = (allocated() - a0).toDouble() / (ops.toDouble() * rounds)
    times.sort()
    results.add(BenchResult(name, times[0], times[rounds / 2], alloc, gate))
}

private enum class Kind {
    Main,
    Owned,
    Shared,
}

/**
 * Runs [f] on a thread of [kind]; telemetry is started with that thread as the main thread for
 * [Kind.Main].
 */
private fun <T> onThread(kind: Kind, level: Int = Level.FULL, f: () -> T): T {
    var out: Result<T>? = null
    val body = Runnable { out = runCatching(f) }
    val t: Thread =
        when (kind) {
            Kind.Owned -> TelemetryThreadFactory("bench-owned").newThread(body)
            else -> Thread(body, "bench-${kind.name}")
        }
    Telemetry.start(
        listOf(BenchTelemetry),
        TelemetryConfig(
            mainThread = if (kind == Kind.Main) t else Thread.currentThread(),
            level = level,
        ),
    )
    t.start()
    t.join()
    return out!!.getOrThrow()
}

private fun contended(threads: Int, opsPerThread: Int, body: (Int) -> Unit): Double {
    val ready = CountDownLatch(threads)
    val go = CountDownLatch(1)
    val times = DoubleArray(threads)
    val ts =
        (0 until threads).map { n ->
            Thread {
                for (i in 0 until opsPerThread / 4) body(i)
                ready.countDown()
                go.await()
                val t0 = System.nanoTime()
                for (i in 0 until opsPerThread) body(i)
                times[n] = (System.nanoTime() - t0).toDouble() / opsPerThread
            }
                .also { it.start() }
        }
    ready.await()
    go.countDown()
    ts.forEach { it.join() }
    return times.average()
}

private fun mix(i: Int): Long =
    ((i * -0x61c8864680b583ebL) ushr 40) and 0xFFFFF // 0..1M us, spread over buckets

fun main() {
    println(
        "telemetry micro-benchmarks, JVM ${System.getProperty("java.version")}, ${Runtime.getRuntime().availableProcessors()} cpus"
    )

    onThread(Kind.Main) {
        bench("Counter.inc()            main stripe", "<= 5 ns") { BenchTelemetry.c.inc() }
        bench("Counter1.inc(dim)        main stripe", "<= 5 ns") {
            BenchTelemetry.byMode.inc(Mode.entries[i3(it)])
        }
        bench("Histogram.record(v)      main stripe", "<= 15 ns") {
            BenchTelemetry.h.record(mix(it))
        }
        bench("Histogram1.record(d, v)  main stripe", "<= 15 ns") {
            BenchTelemetry.h1.record(Format.Heif, mix(it))
        }
        bench("Histogram.time{} empty   main stripe", "<= 80 ns", ops = 5_000_000) {
            BenchTelemetry.h.time {}
        }
        bench("traced{} no trace active main stripe", "<= 100 ns", ops = 5_000_000) {
            traced(BenchTelemetry.h) {}
        }
        bench("Gauge.set(v)             push", "(report)") { BenchTelemetry.g.set(it.toLong()) }
    }
    onThread(Kind.Owned) {
        bench("Counter.inc()            owned stripe", "<= 5 ns") { BenchTelemetry.c.inc() }
        bench("Histogram.record(v)      owned stripe", "<= 15 ns") {
            BenchTelemetry.h.record(mix(it))
        }
    }
    onThread(Kind.Shared) {
        bench("Counter.inc()            shared stripe, 1 thread", "<= 25 ns") {
            BenchTelemetry.c.inc()
        }
        bench("Histogram.record(v)      shared stripe, 1 thread", "(report)") {
            BenchTelemetry.h.record(mix(it))
        }
    }
    onThread(Kind.Owned) {
        bench("Counter.inc()            affine region", "<= 5 ns") { BenchTelemetry.ac.inc() }
        bench("Histogram.record(v)      affine region", "<= 15 ns") {
            BenchTelemetry.ah.record(mix(it))
        }
    }
    onThread(Kind.Main) {
        // Event.emit with a drain every 2000 events outside the timed section is awkward in a flat
        // loop,
        // so time emit+drain-amortised: the drain is one pass over published slots (pure reads).
        val sink = EventRing.Sink { _, _, _, _, _ -> }
        bench("Event.emit(a, b)         incl. amortised drain", "<= 60 ns", ops = 4_000_000) {
            BenchTelemetry.ev.emit(it.toLong(), 2L)
            if (it and 1023 == 1023) Cells.ring.drain(sink)
        }
    }
    onThread(Kind.Main, level = Level.OFF) {
        bench("Counter.inc()            level Off", "<= 1 ns", ops = 20_000_000) {
            BenchTelemetry.c.inc()
        }
        bench("Histogram.record(v)      level Off", "<= 1 ns", ops = 20_000_000) {
            BenchTelemetry.h.record(mix(it))
        }
    }
    onThread(Kind.Main, level = Level.BASIC) {
        bench("Counter.inc()            Full-only metric at Basic", "<= 1 ns", ops = 20_000_000) {
            BenchTelemetry.full.inc()
        }
    }

    // The frame-listener callback body (docs/architecture/telemetry.md section 11.2: <= 5 us, 0
    // alloc)
    // and the live rings, on one thread standing in for luma-signals.
    Telemetry.start(
        app.luma.core.telemetry.catalog.standardGroups,
        TelemetryConfig(mainThread = Thread.currentThread(), level = Level.FULL),
    )
    run {
        val screen = app.luma.core.telemetry.catalog.UiScreen.All
        val mode = app.luma.core.telemetry.catalog.UiMode.Scroll
        val fr = app.luma.core.telemetry.catalog.FrameTelemetry
        bench("Frame callback body (6 records + ring)", "<= 5 us", ops = 2_000_000) {
            val total = 4_000L + (it and 0xFFF)
            val overrun = if (it and 15 == 0) 1_200L else 0L
            fr.total.inc(screen, mode)
            fr.totalUs.record(screen, mode, total)
            fr.overrunUs.record(screen, mode, overrun)
            if (overrun > 0L) fr.missed.inc(screen, mode)
            app.luma.core.telemetry.live.LiveRings.frames.record(total, overrun, 0x0101)
        }
        bench("FrameRing.record", "<= 5 ns", ops = 20_000_000) {
            app.luma.core.telemetry.live.LiveRings.frames.record(it.toLong() and 0xFFFF, 0L, 0x0101)
        }
        bench("LaneRing.record (Full)", "<= 10 ns", ops = 10_000_000) {
            app.luma.core.telemetry.live.LiveRings.lanes.record(
                it.toLong(),
                800L,
                1,
                2,
                3,
                4,
                it.toLong(),
            )
        }
        val live = Telemetry.live()!!
        val snap = live.newSnapshot()
        bench("LiveStats.capture (all cells copy)", "(report)", ops = 20_000, rounds = 5) {
            live.capture(snap)
        }
    }
    Telemetry.stop()

    // Contention: 4 threads hammering one shared-stripe counter (per-thread cost).
    Telemetry.start(listOf(BenchTelemetry), TelemetryConfig(mainThread = Thread.currentThread()))
    val c4 = contended(4, 5_000_000) { BenchTelemetry.c.inc() }
    results.add(
        BenchResult(
            "Counter.inc()            shared stripes, 4 contending threads (per thread)",
            c4,
            c4,
            0.0,
            "<= 100 ns",
        )
    )
    val f4 = contended(4, 5_000_000) { BenchTelemetry.h.record(mix(it)) }
    results.add(
        BenchResult(
            "Histogram.record(v)      shared stripes, 4 contending threads (per thread)",
            f4,
            f4,
            0.0,
            "(report)",
        )
    )
    Telemetry.stop()

    strategyAb()
    flushCost()

    val lines = StringBuilder()
    lines.append(
        String.format(
            "%-72s %9s %9s %9s  %s%n",
            "benchmark",
            "min ns",
            "median ns",
            "B/op",
            "design gate",
        )
    )
    for (r in results) {
        lines.append(
            String.format(
                "%-72s %9.2f %9.2f %9.3f  %s%n",
                r.name,
                r.minNs,
                r.medianNs,
                r.allocBytesPerOp,
                r.gate,
            )
        )
    }
    print(lines)
    File("build").mkdirs()
    File("build/telemetry-bench.txt").writeText(lines.toString())
}

private fun i3(i: Int): Int = i and 3

/** Strategy A/B (section 11.2): single-writer lazySet vs striped getAndAdd vs LongAdder. */
private fun strategyAb() {
    val cells = AtomicLongArray(64)
    val adder = LongAdder()
    val plain = LongArray(64)
    bench("A/B plain long[]        single thread (floor)", "(report)") { plain[it and 7]++ }
    bench("A/B lazySet(get + n)    single writer", "(report)") {
        cells.lazySet(it and 7, cells.get(it and 7) + 1)
    }
    bench("A/B getAndAdd           uncontended", "(report)") { cells.getAndAdd(it and 7, 1) }
    bench("A/B LongAdder.add       uncontended", "(report)") { adder.add(1) }
    val shared = AtomicLongArray(64)
    val t1 = contended(4, 5_000_000) { shared.getAndAdd(0, 1) }
    val t2 = contended(4, 5_000_000) { adder.add(1) }
    val perThread = Array(4) { AtomicLongArray(64) }
    val t3 = contendedOwned(perThread)
    results.add(
        BenchResult(
            "A/B getAndAdd           4 threads, one cell (per thread)",
            t1,
            t1,
            0.0,
            "(report)",
        )
    )
    results.add(
        BenchResult("A/B LongAdder.add       4 threads (per thread)", t2, t2, 0.0, "(report)")
    )
    results.add(
        BenchResult(
            "A/B lazySet single-writer 4 threads, own stripes (per thread)",
            t3,
            t3,
            0.0,
            "(report)",
        )
    )
}

private fun contendedOwned(stripes: Array<AtomicLongArray>): Double {
    val times = DoubleArray(stripes.size)
    val ts =
        stripes.indices.map { n ->
            Thread {
                val c = stripes[n]
                for (i in 0 until 1_000_000) c.lazySet(0, c.get(0) + 1)
                val t0 = System.nanoTime()
                for (i in 0 until 5_000_000) c.lazySet(0, c.get(0) + 1)
                times[n] = (System.nanoTime() - t0).toDouble() / 5_000_000
            }
                .also { it.start() }
        }
    ts.forEach { it.join() }
    return times.average()
}

/** Snapshot + delta + encode of the full synthetic catalog (section 11.2 flush row). */
private fun flushCost() {
    val root = tempDir("luma-bench")
    val clock = FakeClock()
    val reg =
        Telemetry.start(allCatalogGroups, TelemetryConfig(mainThread = Thread.currentThread()))
    val flusher =
        Flusher.open(reg, root, clock, java.time.ZoneId.of("UTC"), freeSpace = { Long.MAX_VALUE })
    val sim = Sim(1)
    repeat(300) {
        sim.window(130, 40, 30)
        clock.advance(60_000)
        flusher.tick()
    }
    val n = 500
    val times = DoubleArray(n)
    val a0 = allocated()
    for (i in 0 until n) {
        sim.window(130, 40, 30)
        clock.advance(60_000)
        val t0 = System.nanoTime()
        flusher.tick()
        times[i] = (System.nanoTime() - t0).toDouble()
    }
    val alloc = (allocated() - a0).toDouble() / n
    times.sort()
    // The allocation counter above also includes sim.window (lambda boxing); report tick-only in a
    // second pass.
    var tickAlloc = 0L
    repeat(100) {
        sim.window(130, 40, 30)
        clock.advance(60_000)
        val b0 = allocated()
        flusher.tick()
        tickAlloc += allocated() - b0
    }
    flusher.persist(true)
    results.add(
        BenchResult(
            "Flusher.tick() full catalog (130 ctr, 40 hist, 30 gauge active)   [ns, B = per tick]",
            times[0],
            times[n / 2],
            tickAlloc / 100.0,
            "<= 2 ms; alloc steady-state ~0 (Block garbage here)",
        )
    )
    @Suppress("UNUSED_VARIABLE") val unused = alloc
    Telemetry.stop()
}
