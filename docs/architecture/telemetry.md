# Gallery telemetry: architecture

Status: design proposal, 9 October 2026. The shipped subset (collector wiring, installation and frame listeners) is documented in [features/telemetry.md](../features/telemetry.md); unbuilt sections and every unmeasured nanosecond, byte and percentage below remain proposals. Numbers are targets or arithmetic from stated assumptions, and say which. Android APIs marked *(verify)* must be checked against current reference docs before code depends on them.

Read with: `../brief.md` (ambition), `../spec.md` (release gates), `../research/android-performance.md` §7 (benchmark matrix), `ml-runtime.md` §7 (ML observability), §9 (flight recorder, LMK penalty), §15 D3 (this design's mandate).

**Requirement as interpreted:** instrument every surface, always on, local-first, cheap enough that it never shows up in a frame, and small enough that nobody notices it on disk. Data never leaves the device unless the user configures an exporter.

---

## 0. Principles

| # | Principle | Enforced by |
|---|---|---|
| T1 | **Recording never costs a frame.** Hot-path record is lock-free, allocation-free and syscall-free (clock reads aside). | Striped cumulative cells (§3), CLZ bucket math (§3.3), microbenchmark gates (§11) |
| T2 | **Aggregate in memory, persist aggregates.** Raw events only for errors, crashes, recoveries and sampled spans. | Counter/histogram/gauge model (§2); event ring with sampling (§3.4) |
| T3 | **Bounded everywhere.** Fixed series count, fixed RAM, hard disk cap, fixed event rate. Overflow drops and counts; it never blocks or grows. | Registry freeze (§2.3), quota manager (§5.4) |
| T4 | **No user content can be recorded, by construction.** The API has no `String` arguments at record time; dimensions are enums; values are numbers. | API shape (§6), privacy tests (§11.1) |
| T5 | **One instrumentation point serves three consumers:** always-on metrics, Perfetto traces, and the diagnostics screen. | `traced {}` helper (§6.3), shared names (§8) |
| T6 | **Telemetry has no wakeups of its own.** It flushes only while the process is alive for other reasons. | Flusher on process lifecycle (§4) |

---

## 1. What gets measured (catalog by surface)

Names are `group.metric`. *Dims* are enum dimensions (series = product of enum sizes). Units: µs for latency, ms for frame time fields stored as µs, KiB for sizes. This is the starting catalog; each module owns and extends its own group.

| Surface | Counters | Histograms | Gauges / events |
|---|---|---|---|
| **Startup** (`startup`) | `count` [type: cold/warm/hot] | `app_create_us`, `first_frame_us`, `fully_drawn_us` (first useful viewport, `reportFullyDrawn`), `graph_us`, `db_open_us` — all [type] | `profile_status` (ProfileVerifier compilation status), event `start` with `ApplicationStartInfo` reason (API 35) |
| **Frames** (`frame`) | `total`, `missed` (overrun > 0), `frozen` (> 700 ms), `metrics_dropped` — [screen × mode] | `overrun_us` (clamped ≥ 0), `total_us`, `gpu_us` [screen × mode]; janky-frame phase split `input/anim/layout/draw/sync/swap_us` (Full) | `refresh_hz` gauge; event `jank` (overrun > 2 × deadline, ≤ 1/s) |
| **Grid & scrub** (`grid`) | `fling`, `scrub_session`, `settle_snap` [applied/skipped], `placeholder_cells` | `date_jump_us` (target metadata), `scrub_label_us`, `cell_visible_us` (request → bitmap drawn) [priority] | `columns`, `library_size_bucket` |
| **Image pipeline** (`thumb`) | `lookup` [tier: memory/disk/provider/decode], `peek_miss`, `cancel` [priority], `failed` [Reason], `evict` [cache] | `decode_us` [format], `provider_us`, `disk_read_us`, `queue_wait_us` [priority] | `mem_bytes`, `disk_bytes`, `inflight` [lane] |
| **Database** (`db`) | `stmt` [statement id ≤ 128 + other], `main_thread_query` (bug counter), `tx` | `step_us` [statement id], `tx_us`, `checkpoint_us` | `wal_kib`, `db_kib`; event `slow_query` (> 16 ms bg, any on main) |
| **MediaStore / SAF sync** (`sync`) | `run` [incremental/full], `items` [added/updated/deleted/tombstoned], `observer_events`, `coalesced`, `scope_change` [kind] | `run_us` [kind], `batch_size`, `observer_to_visible_us`, `saf_walk_us` [provider: local/sd/cloud] | `generation_lag`, events `version_changed`, `volume` [attached/detached] |
| **Viewer** (`viewer`) | `open`, `swipe`, `zoom`, `region_tiles` | `open_thumb_us` (tap → first frame with thumb), `open_preview_us`, `open_full_us`, `tile_decode_us` [format] | `video_decoders` |
| **Editor & export** (`editor`) | `tool` [crop/adjust/segment/…], `undo`, `redo`, `export` [ok/fail reason], `reprojection` | `preview_render_us` [tool], `export_us` [MP bucket], `crop_drag_frame_us` | event `export_failed` [reason], `recovered_after_death` |
| **Search** (`search`) | funnel `step` [opened/typed/meta_results/semantic_results/opened_result/refined/abandoned], `zero_results`, `supersessions` | `first_meta_us`, `first_semantic_us`, `final_us`, `query_len` (chars, bucketed), `result_rank_opened` | — |
| **People / Wardrobe** (`people`, `wardrobe`) | `review` [accept/reject/merge/split], `correction` [kind] | `review_us`, `cluster_us` | `clusters_bucket`, `items_bucket` |
| **ML runtime** (`ml`) | `job` [task × outcome], `superseded`, `abandoned`, `coalesced`, `promoted`, `quarantined`, `delegate_fallback` [slot], `residency` [from × to state], `overrun_blamed` [lane], `spec_hit` / `spec_waste` [hint] | `queue_wait_us` [class], `load_us` [slot × transition], `invoke_us` [slot × lane] (p50/p95 per model), `quantum_overrun_us` [lane], `preempt_us` [mode] (proves I2), `e2e_us` / `first_partial_us` [task] | `resident_bytes` [slot], `ml_budget`, `queue_depth` [class], `q_mode`, `duty_cycle`, `thermal_headroom` (×1000), `thermal_ms` [status] (time in state), `battery_pct`, `charging`, `bulk_assets_per_min`; sampled event `quantum` (lane, class, slot, batch, dur) |
| **Process & memory** (`proc`) | `trim` [level], `strictmode` [violation type] (Full), `session` | `session_s`, `screen_dwell_s` [screen] | `rss_kib` (statm, 10 s fg), `java_kib`, `native_kib`, `pss_kib` (≤ 1 per 5 min), `storage_free_bucket` |
| **Exits** (`exit`) | `reason` [ApplicationExitInfo reason × importance] incl. LMK, ANR, crash, native crash, freezer, excessive resource | `pss_at_death_kib` [reason] | events `crash`, `anr`, `native_crash` with scrubbed artifact (§7) |
| **Errors & recoveries** (`error`) | `raised` [domain × code], `recovered` [domain × strategy: retry/fallback/degrade/skip] | `recovery_us` [domain] | event `raised` (always kept, capped) |
| **Telemetry itself** (`tel`) | `events_dropped`, `series_overflow`, `flush` [ok/fail], `quota_evict` [tier] | `flush_us`, `encode_bytes` | `disk_bytes` [tier], `level` |

`screen` is a ~12-value enum (All, Date scrub, Folders, Explore, Search, People, Viewer, Editor, Wardrobe, Sources, Diagnostics, Other). `mode` is the interaction mode shared with the ML governor (Idle, Scroll, Fling, Scrub, Pinch, Drag, Animating). Frames on the Diagnostics screen are tagged so they never pollute the product's numbers.

Estimated catalog size: about 260 counter series, 40 gauges and 70 histogram series (≈ 40 buckets each). This sizes RAM (§3.5) and bytes (§5.3).

---

## 2. Data model

### 2.1 Instruments

| Kind | Hot-path op | Stored per window | Merge (rollup) |
|---|---|---|---|
| **Counter** | `inc()` / `add(n)` | delta | sum |
| **Histogram** (log-linear buckets) | `record(v)` | non-zero bucket counts + sum | bucket-wise sum (exact, so p95 of an hour = p95 of its minutes merged) |
| **Gauge** (pulled) | none: a callback read at flush; or `set(v)` for push gauges from a component's own sampling | last, max | last-of-last, max-of-max, mean-of-last |
| **Time-in-state** | `enter(state)` (stores state + timestamp) | ms per state (counter series) | sum |
| **Span** | `begin(id)` → `SpanStart` value class; `end(...)` | a histogram, plus a sampled event | as histogram |
| **Event** | `emit(a, b)` into a lock-free ring | sparse records (§5.2) | not rolled up; retained by count/age |

### 2.2 Histogram buckets

Log-linear, HDR-style, computed with one count-leading-zeros instruction:

```kotlin
/** subBits = 3 → 8 sub-buckets per power of two → bucket width ≤ 12.5 %, midpoint error ≤ 6.25 %. */
fun bucketIndex(v: Long, subBits: Int): Int {
    if (v < (1L shl subBits)) return v.toInt().coerceAtLeast(0)
    val e = 63 - java.lang.Long.numberOfLeadingZeros(v)          // floor(log2 v)
    return ((e - subBits + 1) shl subBits) + ((v ushr (e - subBits)) and ((1L shl subBits) - 1)).toInt()
}
```

Each histogram declares a range, and indices are clamped to `[lo, hi]` (underflow and overflow buckets are the ends). Frame time 500 µs–1 s at subBits 3 is 11 octaves × 8 = 88 buckets; ML invoke 100 µs–5 s is ~16 × 8 = 128; coarse ones (`batch_size`, `query_len`) use subBits 2. Percentiles are computed at read time only. Boundaries are fixed per metric, so the OTLP exporter can emit explicit-bounds histograms with no loss (§9).

### 2.3 Registry and series identity

- Each module declares a `MetricGroup` object beside the code it measures (§6.1) and contributes it to a Metro multibinding `Set<MetricGroup>`. `:app` never lists groups by hand, so features declare metrics without coupling to each other.
- At `Telemetry.start()` (first line of `Application.onCreate`) the registry **freezes**: it assigns each series a dense slot offset, sizes the recorder arrays once, and validates names. Rules: `[a-z][a-z0-9_.]*`, ≤ 48 chars, unique, ≤ 2 dims, ≤ 64 series per metric, ≤ 8,192 slots total. Debug builds throw on a violation; release drops the offending metric and counts `tel.series_overflow`.
- On disk a series is identified by a **dictionary id** (varint, assigned the first time the series is persisted). Runtime slot offsets can change between app versions; dictionary ids never do.

---

## 3. Hot path

### 3.1 Cumulative cells, never reset

Every slot holds a **monotonic cumulative** `Long`. Writers only add. The flusher keeps the previous snapshot and persists the difference. Nothing ever resets a cell, so there is no read-reset race and no lost update, and the reader needs no lock.

### 3.2 Stripes: who writes where

| Writer | Cell storage | Write op | Target cost *(to verify, §11.2)* |
|---|---|---|---|
| Main thread | Dedicated stripe 0 | Single-writer: `cells.lazySet(i, cells.get(i) + n)` (release store, no RMW) | ≤ 5 ns |
| Owned threads (image decode lanes, ML Conductor, `luma-signals`, flusher) created by our `TelemetryThreadFactory` | One stripe each (pool of 14; the stripe is a field on the `TelemetryThread` subclass) | Single-writer `lazySet` | ≤ 5 ns |
| Any other thread (`Dispatchers.IO`, binder, Room executors) | 2 shared stripes, picked by `thread.id and 1` | `getAndAdd` (one LSE `ldadd` on ARMv8.1+) | ≤ 25 ns uncontended |
| **Affine metrics** (declared `writer = Affine`: frame histograms on `luma-signals`, all `ml.*` on the Conductor) | One un-striped region | Single-writer `lazySet`; debug builds assert the owner thread | ≤ 5 ns |

Stripe lookup is `Thread.currentThread()` (an intrinsic), one reference compare against the cached main thread, then one `instanceof` plus field read. There is no `ThreadLocal`. Stripes for owned threads are allocated on that thread's first record (a one-time ~12 KB allocation), and every record after that is allocation-free.

Affine metrics exist because the ML runtime already funnels every quantum completion through the single-threaded Conductor (`ml-runtime.md` §1.1), and frame metrics arrive on one handler thread. Recording them there needs no striping and costs no per-stripe RAM.

### 3.3 Record paths

```kotlin
// Engine internals (core:telemetry). Everything is final, small, and R8-inlined.
internal object Cells {
    @JvmField var level = Level.Full.ordinal                        // plain read; changes are rare and eventual
    @JvmStatic fun add(slot: Int, n: Long, minLevel: Int) {
        if (TelemetryBuild.MAX_LEVEL < minLevel || level < minLevel) return   // R8 folds the first test (§10)
        val t = Thread.currentThread()
        when {
            t === mainThread -> main.addSingle(slot, n)
            t is TelemetryThread -> t.stripe().addSingle(slot, n)
            else -> shared[(t.id and 1L).toInt()].addAtomic(slot, n)
        }
    }
}
```

A histogram record is `bucketIndex` (~1 ns), then two `add`s (bucket and sum). Timing helpers read `System.nanoTime()` twice; on ART that is a vDSO `clock_gettime` of roughly 20–40 ns each *(verify)*, which dominates the cost of a timed block.

### 3.4 Events: lock-free MPSC ring

- A pre-allocated ring of 4,096 slots × 32 B (128 KB). Each slot is 4 longs: `tsNanos`, `defId<<48 | packed small args`, `argA`, `argB`.
- Writer: `seq = head.getAndIncrement()`, write 4 longs with `lazySet`, then publish `seq` in the slot's sequence cell. Reader: drains slots whose sequence matches and skips torn or lapped ones. When the ring is full the event is dropped and `tel.events_dropped` is incremented. Writers never wait. Target cost ≤ 60 ns.
- **Sampling is head-based and deterministic:** `mix64(spanId) and mask == 0`. Every phase of a sampled ML job (queue → load → quanta → result) is therefore kept together, and the decision costs one multiply. Error, crash, recovery and exit events are never sampled out. Their rate is capped instead (≤ 50 per minute per definition, and the rest are counted).

### 3.5 RAM budget (arithmetic)

| Region | Size |
|---|---|
| Striped region: ~1,500 any-thread slots × 8 B × (1 main + 2 shared + ≤ 8 active owned stripes) | ≈ 130 KB |
| Affine region: ~3,500 slots × 8 B | ≈ 28 KB |
| Flusher's previous-snapshot arrays plus hour/day accumulators (sparse maps of touched series) | ≈ 60 KB |
| Event ring | 128 KB |
| ML lane-timeline ring (§8.1): 2,048 quanta × 24 B (Full and Debug only) | 48 KB |
| **Total** | **≈ 400 KB, hard ceiling 512 KB** (0.2 % of the 250 MiB midrange PSS target) |

---

## 4. Threading and lifecycle

| Thread | Priority | Does |
|---|---|---|
| Any caller | as is | Hot-path record only |
| `luma-signals` (HandlerThread, owned) | `THREAD_PRIORITY_DEFAULT` | `Window.OnFrameMetricsAvailableListener` callbacks; publishes frame signals to telemetry **and** the ML governor (`ml-runtime.md` §4.1, one listener, two consumers); thermal listener |
| `luma-telemetry` (HandlerThread, owned) | `THREAD_PRIORITY_LOWEST` (nice 19) | Every 60 s: snapshot → deltas → encode into a reused buffer. Every 5 min: append to file. Rollups, compression, retention, exit-info ingestion, gauge pulls |

- **Window:** 60 s, aligned to wall-clock minutes for labels. Durations come from `elapsedRealtimeNanos`. A wall-clock jump sets a flag on the block.
- **Persist:** every 5 minutes, on `ProcessLifecycleOwner` `ON_STOP`, and on `onTrimMemory(UI_HIDDEN)`. fsync happens only on `ON_STOP` and at file rollover. While the app is foreground the process isn't frozen, and once it goes to the background the data has just been written. A kill loses at most 5 minutes of foreground aggregates or nothing of background ones.
- **Crash path:** the `UncaughtExceptionHandler` writes the crash record and a final delta block into a pre-allocated 64 KB `crash.mmap` (dirty mmap pages survive process death, the same trick as ml-runtime's flight recorder), then chains to the previous handler. No allocation, no file open.
- **Startup cost:** registry freeze plus main-stripe allocation is ≤ 0.2 ms on the main thread *(target)*. Everything else (store open, `ApplicationExitInfo`, `ApplicationStartInfo`, catch-up rollups) runs on `luma-telemetry` 5 s after the first frame.
- **Background:** no alarms, no WorkManager jobs, no wakeups of its own. When ML bulk work runs in a worker or FGS (`ml-runtime.md` D2), the process is alive anyway and the flusher runs at nice 19 alongside it.

---

## 5. Storage

### 5.1 Layout (in `noBackupFilesDir/telemetry/`, excluded from Auto Backup)

| Path | Content | Rotation |
|---|---|---|
| `dict.bin` | Append-only dictionary: id, kind, unit, bucket scheme, name, dim labels | Never (grows only with new metrics; ~16 KB) |
| `m/2026-10-09.seg` | **Minute tier**, one file per day; Deflate-compressed to `.segz` at day rollover | Keep 7 days |
| `h/2026-10.segz` | **Hour tier**, one file per month | Keep 90 days |
| `d/2026.segz` | **Day tier**, one file per year | Keep 400 days |
| `ev/NNNNNN.evt` | Events, 64 KB files | 30 days or 1 MB |
| `crash/` | Scrubbed crash / ANR / tombstone artifacts (§7) | Last 8, ≤ 64 KB each, 30 days |
| `crash.mmap`, `fr.mmap` | Crash scratch (64 KB) and ML flight recorder (4 KB, `ml-runtime.md` §1.6) | Fixed |
| `dbg/ring.bin` | Debug level only: raw per-frame and per-quantum records | 2 MB ring, deleted when leaving Debug |

**Why files, not SQLite.** One row per series per minute would be ~400k rows per heavy day plus B-tree and index overhead. One BLOB per window in SQLite is viable but adds a second database open, WAL traffic and journal I/O, and gives us nothing we need: retention is "delete a file", and reads are sequential scans of a few MB. The fallback, if file handling proves fragile, is a single `telemetry.db` with `(tier, window_start, blob)` rows. It must never be the catalog database.

### 5.2 Block encoding

```
Block   := magic:u8(0x4C) ver:u8 len:varint
           windowStart:varint (minutes since previous block, or epoch-minutes for the first in file)
           durationSec:varint flags:u8 (level, process-start, clock-jump, partial)
           nC:varint  { idDelta:varint  value:varint }*                                    counters
           nG:varint  { idDelta:varint  last:zigzag  max:zigzag }*                          gauges
           nH:varint  { idDelta:varint  nb:varint { bucketDelta:varint count:varint }*  sum:varint }*
           crc32:u32
Event   := tsDeltaMs:varint defId:varint argA:zigzag argB:zigzag     (~8–14 B)
```

Only non-zero series are written, and series ids are sorted, so the deltas are mostly 1 byte. A torn tail fails its CRC and is ignored. Closed day files are Deflated (`java.util.zip`, no dependency). Repeated id patterns compress well; the 2.5× ratio assumed below is an estimate to verify on real blocks.

### 5.3 Byte math (arithmetic from stated assumptions)

Per-window assumptions, from the §1 catalog:

| Window | Counters | Gauges | Histograms | Raw size |
|---|---|---|---|---|
| Active foreground minute | 130 non-zero × 3 B = 390 B | 30 changed × 4 B = 120 B | 40 non-zero × (2 B + 8 buckets × 2.5 B + 3 B) = 1,000 B | **≈ 1.5 KB** |
| Background minute (indexing) | 40 × 3 B | 10 × 4 B | 10 × 25 B | **≈ 0.4 KB** |
| Active hour (rolled up) | 180 × 4 B | 40 × 6 B | 60 × (2 + 14 × 3 + 3) B | **≈ 3.7 KB** |
| Day (rolled up) | — | — | — | **≈ 5 KB** |

Usage profiles: *typical* = 45 min foreground + 1 h background per day; *heavy* = 3 h foreground + 6 h background (the first-index week). App not running = 0 B, because nothing records.

| Tier | Typical / day (raw → stored) | Heavy / day | Retention | Typical steady state | Heavy steady state |
|---|---|---|---|---|---|
| Minute | 68 + 24 = 92 KB → **37 KB** | 270 + 144 = 414 KB → **166 KB** | 7 d | 0.26 MB | 1.16 MB |
| Hour | 4 h × 3.7 = 15 KB → **6 KB** | 10 h → 37 KB → **15 KB** | 90 d | 0.54 MB | 1.35 MB |
| Day | 5 KB → **2 KB** | 2 KB | 400 d | 0.8 MB | 0.8 MB |
| Events | ~1,000 × 12 B = **12 KB** | ~4,000 → **48 KB** | 30 d / 1 MB cap | 0.36 MB | 1.0 MB (cap) |
| Crash artifacts + dict + mmaps | — | — | — | ~0.1 MB | ≤ 0.6 MB |
| **Total** | **≈ 57 KB/day written** | **≈ 230 KB/day** | | **≈ 2.1 MB** | **≈ 4.9 MB** |

**Hard cap: 8 MiB for everything under `telemetry/`, Debug ring included.** Typical steady state is about a quarter of the cap and heavy use about 60%. Flash wear is negligible (~60–230 KB/day written).

### 5.4 Quota manager

This runs after every persist. If usage is over 8 MiB, it evicts oldest-first in value order until usage is under 7 MiB: Debug ring → sampled events → minute tier → hour tier → day tier. Error, crash and exit events and the last 3 crash artifacts are protected up to 512 KB. Every eviction increments `tel.quota_evict[tier]`. If free device storage drops below 200 MB, the store stops writing new minute blocks (hour and day continue) and the Diagnostics screen shows why.

### 5.5 Rollup

The flusher keeps in-memory hour and day accumulators, adding minute deltas into sparse maps. At the first flush after a boundary it writes the hour (or day) block, so it never re-reads files. On startup, a catch-up pass rebuilds any hour that has minute blocks but no hour block (the process died mid-hour). Histogram merge is an exact bucket sum, and the rollup unit test asserts that a rebuilt hour equals one accumulated directly.

---

## 6. Kotlin API

### 6.1 Declaring metrics (each module, beside the measured code)

```kotlin
// :core:imageloading — app.luma.core.imageloading.ThumbTelemetry
object ThumbTelemetry : MetricGroup("thumb") {
    enum class Tier { Memory, Disk, Provider, Decode }
    enum class Format { Jpeg, Heif, Png, Webp, Avif, Gif, VideoPoster, Other }

    val lookup   = counter("lookup", dim<Tier>())                                  // 4 series
    val peekMiss = counter("peek_miss")
    val failed   = counter("failed", dim<ThumbnailResult.Failed.Reason>())
    val decodeUs = histogram("decode_us", Unit.Micros, range = 50L..2_000_000L, dim<Format>())
    val queueUs  = histogram("queue_wait_us", Unit.Micros, 10L..10_000_000L, dim<LoadPriority>())
    val memBytes = gauge("mem_bytes", Unit.Bytes)                                   // pulled at flush
}

@BindingContainer @ContributesTo(AppScope::class)
object ThumbTelemetryBinding {
    @Provides @IntoSet fun group(): MetricGroup = ThumbTelemetry
}
```

`dim<E>()` is `inline reified` and captures `enumValues<E>().size` once at declaration. Typed instruments (`Counter1<E>`, `Histogram2<A, B>`) make a wrong-dimension call a compile error. A dimension index is `e.ordinal`: no boxing, no lookup.

### 6.2 Recording

```kotlin
ThumbTelemetry.lookup.inc(Tier.Memory)                         // main thread, inside peek(): ≤ 5 ns target
val bmp = ThumbTelemetry.decodeUs.time(Format.Heif) { decoder.decode(req) }
ThumbTelemetry.memBytes.bind { cache.sizeBytes() }             // once, at cache construction; read on luma-telemetry
SyncTelemetry.items.add(Change.Added, batch.size.toLong())
ErrorTelemetry.raise(Domain.Export, ExportError.NoSpace)       // enums only; never a message
ErrorTelemetry.recovered(Domain.Ml, Strategy.Fallback)
```

```kotlin
inline fun <T, E : Enum<E>> Histogram1<E>.time(d: E, block: () -> T): T {
    if (!enabled) return block()                                    // plain-field level check
    val t0 = System.nanoTime()
    try { return block() } finally { recordNanos(d, System.nanoTime() - t0) }
}
```

### 6.3 Traced: metric and Perfetto section from one call

`:core:telemetry` is pure JVM, so it reaches `androidx.tracing` through a `Tracer` hook installed by `:core:telemetry-android`. There is exactly one implementation at runtime, so the call site stays monomorphic.

```kotlin
/** Trace label == metric name, static by construction (no user data in labels: Tracing.kt rule). */
inline fun <T> traced(h: Histogram0, block: () -> T): T {
    Telemetry.tracer.begin(h.traceLabel)                         // ~free when no trace is recording (verify)
    val t0 = System.nanoTime()
    try { return block() } finally { h.recordNanos(System.nanoTime() - t0); Telemetry.tracer.end() }
}
```

The existing `app/Tracing.kt` `traceSection` becomes a thin alias over the same `Tracer` hook once `:core:telemetry` lands (later change, not this doc).

### 6.4 Spans and ML job integration

```kotlin
// :core:ml — every ML metric is Affine to the Conductor thread (ml-runtime.md §1.1).
object MlTelemetry : MetricGroup("ml") {
    val queueWaitUs = histogram("queue_wait_us", Unit.Micros, 10L..600_000_000L, dim<Cls>(), writer = Affine)
    val invokeUs    = histogram("invoke_us", Unit.Micros, 100L..5_000_000L, dim<Slot>(), dim<Lane>(), writer = Affine)
    val loadUs      = histogram("load_us", Unit.Micros, 100L..30_000_000L, dim<Slot>(), dim<Transition>(), writer = Affine)
    val preemptUs   = histogram("preempt_us", Unit.Micros, 50L..2_000_000L, dim<Mode>(), writer = Affine)
    val residency   = counter("residency", dim<ResState>(), dim<ResState>(), writer = Affine)   // from × to
    val job = span("job", dim<TaskKind>(), dim<Outcome>(), writer = Affine,
                   sample = Sample.perClass(c0 = 1, c1 = 4, c2 = 8, c3 = 64, c4 = 64))   // 1-in-N
    val quantum = event("quantum", sampleWith = job)              // kept iff its job is sampled
}

// Conductor
val s = MlTelemetry.job.begin(jobId, TaskKind.EmbedText)          // SpanStart(@JvmInline value class) + async
                                                                  // Perfetto section, cookie = jobId (ml-runtime §7)
MlTelemetry.queueWaitUs.record(job.cls, admitNs - job.submitNs)
MlTelemetry.quantum.emit(jobId, pack(lane, cls, slot, batch), durUs)
MlTelemetry.job.end(s, jobId, TaskKind.EmbedText, Outcome.Ok)     // e2e histogram + sampled event
```

The `jobId` is the only correlation key. It ties together the Perfetto async track, the sampled events and the diagnostics timeline. The governor already samples thermal headroom and battery at ≤ 1 Hz (`ml-runtime.md` §4.1), and those readings are recorded as push gauges and time-in-state, so telemetry adds **no extra binder calls**. Calibration results (`DeviceProfile`, §4.6) are written as events, so the diagnostics screen can show per-model p50/p95 per lane.

### 6.5 Interaction context

`UiContext` is one packed `Int` (`screen ordinal shl 8 or mode ordinal`) in a `@Volatile` field. The navigation layer and the root `pointerInput` observer write it on change; this is the same observer that feeds the ML governor (`Modifier.mlInteractionSignals`). The frame listener reads it once per frame to choose the `[screen × mode]` series. No strings, and no `PerformanceMetricsState` writes on the hot path.

### 6.6 Feature-author contract

1. Declare metrics in your module's `MetricGroup`, using enums for dimensions. Never pass IDs, names, paths, query text or sizes as dimensions; bucket numbers into histograms.
2. Prefer `traced {}` for anything you would also want to see in Perfetto.
3. Never record from inside a composable's composition body. Record in event handlers, effects, or the data layer.
4. Errors use domain and code enums. Throwables reach telemetry only through `ErrorTelemetry.raise(domain, t)`, which keeps the class name chain and frame hashes and drops the message.

---

## 7. Platform collectors (`:core:telemetry-android`)

| Source | API | Use |
|---|---|---|
| **Frame metrics** | `Window.addOnFrameMetricsAvailableListener` on `luma-signals` (API 24; `DEADLINE` and `GPU_DURATION` are reliable from API 31 *(verify)*) | `frame.*` per `[screen × mode]`; overrun = `TOTAL_DURATION − DEADLINE`, matching Macrobenchmark's `frameOverrunMs` definition. `dropCountSinceLastInvocation` → `frame.metrics_dropped`. The same callback feeds the governor's AIMD feedback and GPU frame-gap slotting. |
| **JankStats** | `androidx.metrics` | Stays debug-only for `LumaJank` logcat (existing `DebugHooks`). Release uses the FrameMetrics listener directly: no per-frame state-list objects, and `UiContext` replaces string states. *Decision U6.* |
| **Startup** | `Process.getStartElapsedRealtime`/`getStartRequestedElapsedRealtime` (API 33); `ApplicationStartInfo` via `addApplicationStartInfoCompletionListener` (API 35) *(verify)*; `reportFullyDrawn()` when the first viewport's visible tiles are drawn | `startup.*`; start type and reason |
| **Exit reasons** | `ActivityManager.getHistoricalProcessExitReasons` (API 30), processed once per start on `luma-telemetry`, with a high-water timestamp so each exit is counted once | `exit.reason[...]`, PSS/RSS at death. Published to subscribers: the ML residency manager's `lmkPenalty` and flight-recorder crash attribution (`ml-runtime.md` §9) read from this single reader, so exits are never double-processed |
| **ANR / native crash detail** | `ApplicationExitInfo.getTraceInputStream()` (ANR traces; tombstone proto for native crashes on API 31+) | Keep the main-thread stack (≤ 32 frames) plus the crashing thread. Strip everything else, ≤ 64 KB. Paths under `/storage`, `/sdcard` and content URIs are redacted by regex before writing |
| **Java crash** | `UncaughtExceptionHandler` | Class-name chain plus frames (class, method, line). **The message is dropped**, because exception messages routinely contain file paths |
| **Memory** | `/proc/self/statm` (~20 µs), `Debug.getNativeHeapAllocatedSize`, `Runtime`; `Debug.getPss` at most once per 5 min, never on the main thread | `proc.*_kib`; ML resident bytes come from the residency manager's own accounting |
| **StrictMode (Full, release)** | `ThreadPolicy.penaltyListener` (API 28) for main-thread disk and network | `proc.strictmode[type]` counter. Should be ~0, and catches regressions in the field. *Decision U7.* |
| **ProfilingManager** | `requestProfiling` (API 35); `addProfilingTriggers` for ANR and app-fully-drawn (API 36) *(verify)* | Debug level, or an explicit "Capture" button in Diagnostics. Results go to a separate `captures/` dir: max 2 files, 32 MB, deleted after 3 days, shown in Storage. *Decision U5.* |
| **Thermal, battery, power** | Reused from the ML governor's signals | No duplicate sampling |

---

## 8. Relationship to the profiling toolchain

| Tool | Role | Cost when not in use | How telemetry relates |
|---|---|---|---|
| **androidx.tracing / Perfetto** | Deep timeline: why one frame or one job was slow | ~0 (section calls check an atrace flag) | Same names via `traced {}`. ML lanes use the async tracks of `ml-runtime.md` §7. Gauges are mirrored to `Trace.setCounter` on each flush tick **only while `Trace.isEnabled()`**, so a capture shows queue depths and resident bytes next to frames |
| **Telemetry (this)** | Always-on field truth on the user's own device: distributions over days, regressions, rare failures | ≤ 512 KB RAM, ≤ 2 ms CPU per minute at nice 19 | Diagnostics answers *where and how often*; Perfetto answers *why* |
| **Macrobenchmark** | Release gates on controlled devices (`../research/android-performance.md` §7) | n/a (lab) | Authoritative. Telemetry is validated against it (§11.3) and benchmarked by it (Off vs Full arms) |
| **Microbenchmark** | Hot-path cost gates | n/a | `:core:telemetry-benchmark` (§11.2) |
| **ProfilingManager** | Field-captured system traces and heap dumps | 0 unless requested or triggered | Debug or explicit capture only (§7) |
| **JankStats** | Debug logcat of janky frames with states | Debug only | Superseded in release by the FrameMetrics collector |
| **Dev overlay** (`ml-runtime.md` §7) | Live numbers while using the app | Debug level only | Reads the same in-memory snapshot as Diagnostics |

### 8.1 In-memory live rings (not persisted below Debug)

- **ML lane timeline:** the last 2,048 quanta as `(lane, class, slot, startMs16, durUs)`, 24 B each. Written by the Conductor (affine) and read by Diagnostics and the overlay.
- **Frame strip:** the last 600 frames as `(overrunUs, UiContext)`, 8 B each, for a live frame-time chart.


### 8.2 Two processes (UI and `:ml`)

The ML runtime runs in its own OS process (`ml-runtime.md` §12), so telemetry exists in both. Each process owns its in-process stripes and flusher, and the `ml.*` series, lane-timeline ring and flight recorder are recorded in `:ml` (the Conductor is still the single writer for affine metrics). `:ml` writes its own segment files under `telemetry/ml/` with the same codec and the same dictionary version, and applies the same level and quota rules (its share counts toward the 8 MiB cap). The UI process owns `frame.*`, `startup.*`, the Diagnostics screen and the exporter. The Diagnostics reader merges both sets of segments by time and series name; a series is never written by both processes, so merging is a union, not a sum. The live lane timeline is pulled from `:ml` over the existing binder on demand. Exit reasons for either process come from the single exit-reason reader in the UI process; an `:ml` death is counted as `exit.reason[process=ml]` and does not end the UI session.
---

## 9. Optional exporter (`:core:telemetry-otlp`, off unless configured)

| Aspect | Design |
|---|---|
| Permission | Requires `android.permission.INTERNET`, the single permission shared with the one network module (`generation-providers.md`) that serves model downloads (`ml-runtime.md` Net lane) and remote generation. There is no export flavour: the exporter is gated at runtime and stays off unless configured. *Decision U2.* |
| Protocol | OTLP/HTTP protobuf (`POST /v1/metrics`, `/v1/logs`), gzip, to a user-entered endpoint with optional headers (for example a bearer token for a self-hosted Collector). A hand-written encoder for the ~12 OTLP messages used avoids a protobuf dependency |
| Mapping | Counter → Sum (delta, monotonic). Histogram → Histogram with **explicit bounds** (our fixed log-linear boundaries, lossless). Gauge → Gauge (last, plus a max data point). Events → Logs (enum attributes only). Resource: `service.name=luma`, version, API level, RAM tier, refresh rate, random install id (user-resettable). SoC/model are opt-in |
| What is sent | Hour-tier blocks and error/exit events only, never the minute tier or debug rings. Payloads are the same privacy-scrubbed data that is already on disk; nothing new is collected for export |
| Schedule | WorkManager periodic job (6 h; constraints: unmetered + battery-not-low by default). A persisted cursor of the last exported block; exponential backoff; a batch is ≤ 256 KB. The first export only happens after a "Test connection" succeeds in Diagnostics |
| Transport security | HTTPS for public hosts. Plain HTTP is allowed for localhost and LAN collectors after a one-time confirmation per endpoint, the same rule as generation providers (`generation-providers.md` §3.2). *Decision U8* |
| Off state | Not configured = no worker scheduled, no sockets, no code path reachable |

**Local export (no network):** Diagnostics → Storage → "Export bundle" writes a `.lumatel` zip (segments, dict, events, a JSON summary) through `ACTION_CREATE_DOCUMENT` or the share sheet. The codec is in the pure-JVM module, so the same code decodes bundles in a desktop CLI (`java -jar`) or a test.

---

## 10. Levels, kill switch and R8

| Level | Records | Persists | Default for |
|---|---|---|---|
| **Off** | Nothing (each record returns after a plain field check) | Nothing. Flusher stopped. Optional "Off and delete data" | — |
| **Basic** | Counters plus core histograms (startup, frames by screen, thumbs, DB, sync, ML e2e), exits, errors | Minute/hour/day tiers, error events | — |
| **Full** | Everything in §1: all dims, sampled spans, funnels, janky-frame phase split, lane-timeline ring, StrictMode listener | All tiers plus sampled events | **release, benchmark** *(Decision U1)* |
| **Debug** | Full plus the raw per-frame/per-quantum ring, Perfetto counter mirroring, dev overlay, ProfilingManager captures | Plus `dbg/ring.bin` (2 MB) | debug builds. In release it reverts to Full after 30 min or on restart |

- Each metric declares a `minLevel`. The runtime level is a plain `Int` field read on every record (~0.5 ns).
- **Compile-time stripping:** the `luma.android.application` convention plugin emits an R8 rule per build type:

```
# release / benchmark: no Debug paths survive
-assumevalues class app.luma.core.telemetry.TelemetryBuild { public static int MAX_LEVEL return 2; }
# -PlumaTelemetry=off (overhead A/B): every record site folds to nothing
-assumevalues class app.luma.core.telemetry.TelemetryBuild { public static int MAX_LEVEL return 0; }
```

  R8 folds `TelemetryBuild.MAX_LEVEL < minLevel` (both constants after inlining) and removes the Debug ring, overlay and capture code from release. The same pattern as `DebugHooks`' `BuildConfig.DEBUG` gate.
- The level is controlled in Settings → Privacy → "Diagnostics data: Off / Basic / Full" and in Diagnostics. Debug is selectable only from the hidden screen.

---

## 11. Testing

### 11.1 Unit tests (JVM, `:core:telemetry`)

| Area | Test |
|---|---|
| Buckets | `bucketIndex` is monotone and contiguous over random and edge values (0, 1, 2^k−1, 2^k, `Long.MAX_VALUE`); clamping; percentile error ≤ 6.25% vs exact on lognormal, bimodal and uniform samples |
| Concurrency | 8 threads × 10M increments across main-like, owned and shared stripes → exact totals; a reader snapshotting concurrently never sees a decreasing cumulative value |
| Deltas | Snapshot → delta → persist → decode equals what was recorded; no lost updates across 1,000 interleaved flushes |
| Codec | Round-trip property test; truncated tail and CRC corruption skip only the bad block; a dictionary from version N+1 decodes old files |
| Rollup | Merging minute → hour equals direct hour accumulation; catch-up rebuild after a simulated mid-hour death |
| Quota/retention | A synthetic 400-day heavy run stays ≤ 8 MiB; eviction order; protected events survive |
| Registry | Name rules, duplicate detection, the slot cap; `:app` test freezes the **real** Metro `Set<MetricGroup>` so a bad metric fails CI |
| Privacy | Reflection over every public record API: no `String`/`CharSequence`/`Uri`/`File` parameters; dims are enums; the scrubber redacts `/storage/...`, `content://...` and `/sdcard/...` in ANR text; crash records contain no messages |
| Sampling | Deterministic per span id; all phases of a sampled job kept; error events never sampled out |
| Levels | Off writes no cells and no files; downgrading from Full to Basic stops Full-only series |

### 11.2 Overhead microbenchmarks (`:core:telemetry-benchmark`, Jetpack Microbenchmark on a physical device; needs `androidx.benchmark:benchmark-junit4` in the catalog)

| Benchmark | Gate *(target)* | Allocations |
|---|---|---|
| `Counter.inc()` main stripe | ≤ 5 ns | 0 |
| `Counter.inc()` shared stripe, 1 thread / 4 contending threads | ≤ 25 ns / ≤ 100 ns | 0 |
| `Histogram.record(v)` single-writer | ≤ 15 ns | 0 |
| `time {}` with an empty block | ≤ 80 ns | 0 |
| `traced {}`, no trace active / Perfetto recording | ≤ 100 ns / report only | 0 |
| `Event.emit` | ≤ 60 ns | 0 |
| Level Off: `inc()` | ≤ 1 ns | 0 |
| Flush: snapshot + encode the full catalog | ≤ 2 ms | ≤ 1 KB (steady state 0 with a reused buffer) |
| Frame-listener callback | ≤ 5 µs | 0 |
| Strategy A/B: single-writer `lazySet` vs striped `getAndAdd` vs `LongAdder` | Pick the winner per writer class | — |

### 11.3 Macrobenchmark integration (`:benchmark`)

- **Overhead arms:** `AllGridBenchmarks.scrollAllGrid` and `coldStartup` run at telemetry Off, Basic and Full (level passed as an intent extra honoured only in debuggable and benchmark builds). Gate: Full vs Off Δ `frameOverrunMs` p99 ≤ 0.1 ms; cold-start p50 Δ ≤ 1%.
- **Agreement:** after each scroll run, read the app's telemetry for that window. Its `frame.overrun_us` p95 must match Macrobenchmark's `frameOverrunMs` p95 within one bucket. If it doesn't, the field numbers can't be trusted.
- `TraceSectionMetric` on `traced {}` labels (for example `thumb.decode_us`) ties lab traces to field metrics by name.

---

## 12. Diagnostics screen (`:feature:diagnostics`)

**Entry.** Settings → About → tap the version 7 times to enable Labs; then a Labs → Diagnostics row appears. Debug builds also get a launcher-shortcut deep link. `@Serializable data object DiagnosticsRoute : NavKey` plus `DiagnosticsScreen`, wired in `LumaNavDisplay.kt` like any feature. It depends only on `:core:telemetry` (reader and `TelemetryControl` interface) and `:core:designsystem`.

**Layout.** `LumaTopAppBar` "Diagnostics". A `LumaSegmentedControl` with Overview · Frames · Media · ML · Errors · Storage. A range chip row (`LumaChips`): Live · 1 h · 24 h · 7 d · 30 d · 1 y. The reader picks the tier automatically (minute ≤ 7 d, hour ≤ 90 d, day beyond) and merges the live in-memory window.

| Tab | Content | Components |
|---|---|---|
| **Overview** | Frame p50/p95/p99 overrun and missed-frame % (target < 1%); cold/warm start p95 vs the spec targets (400 ms / 1 s); crashes, ANRs and LMK kills over 7 d; ML preemption p99; storage used / 8 MiB; current level | `LumaRowGroup` of `LumaStatusRow`s. Status colour plus a text marker ("over target") when a spec target is missed; colour is never the only signal |
| **Frames** | Histogram of frame overrun by screen, with a mode filter (Scroll/Fling/Scrub/Pinch/Drag); the deadline line; janky-frame phase breakdown; Live mode shows the 600-frame strip | Canvas `HistogramBars` and `FrameStrip` in this feature. Bars use `muted`, p95 marker `bronze`, the over-deadline region `error` tint plus hatching |
| **Media** | Thumb hit rate by tier (stacked bar), decode p95 by format, queue wait by priority, cache bytes vs budget (`CacheBudgets`); DB slowest statements p95 (statement ids only); sync runs and observer → visible latency | `LumaLinearProgress` for budgets; table rows |
| **ML** | **Lane timeline:** one row per lane, last 10 s, class-coded segments (C0–C4 by tone **and** a letter on segments ≥ 12 dp), redrawn ≤ 4 Hz. Queue depth per class; residency list (slot, state, bytes); thermal headroom and battery strip; per-model invoke p50/p95 per lane; speculation hit/waste; overruns blamed per lane | Canvas `LaneTimeline`; `LumaIndexingStatus` for coverage |
| **Errors** | Exit reasons over time; crash/ANR list → detail shows the scrubbed stack; error domain × code counts; recovery ratios | `LumaListRow`, `LumaStatePanel` for empty |
| **Storage & settings** | Per-tier bytes and retention; level selector; "Export bundle"; "Delete telemetry"; exporter config (endpoint, headers, Test connection, last export, cursor); ProfilingManager "Capture trace" (API 35+) | `LumaSegmentedControl`, `LumaTextFields`, `LumaButtons` (destructive delete labelled and confirmed) |

Rules: all reads run on `Dispatchers.IO` and produce immutable snapshots (Compose stability). Live views reuse a pre-allocated copy buffer. The screen tags its frames `screen = Diagnostics`, so they are excluded from every product number. It ships light and dark through semantic tokens, like everything else.

---

## 13. Modules and dependencies

| Module | Type | Contains | Depended on by |
|---|---|---|---|
| `:core:telemetry` | pure JVM (`luma.jvm.library`), **no dependencies** (not even coroutines) | API, `MetricGroup`, instruments, stripes, event ring, bucket math, codec, reader/query, rollup, quota logic, `Tracer`/`TelemetryControl` interfaces | every `:core:*` except `:core:model`; every `:feature:*` (added by the `luma.android.feature` convention plugin); `:app` |
| `:core:telemetry-android` (namespace `app.luma.core.telemetry_android`) | Android library + Metro | `TelemetryThreadFactory`, `luma-signals` / `luma-telemetry` threads, file store, FrameMetrics, startup, exits, crash handler, memory sampler, ProfilingManager, `AndroidTracer`, `FlightRecorder` mmap primitive | `:app`; `:core:ml` (frame signals, exit reasons, flight recorder) |
| `:core:telemetry-otlp` | Android library, optional | OTLP encoder, export worker | `:app` only |
| `:core:telemetry-benchmark` | Microbenchmark | §11.2 | — |
| `:feature:diagnostics` | feature | §12 | `:app` |

`:core:designsystem` and `:core:model` stay telemetry-free: no measurement in design primitives, and model types stay deeply immutable.

---

## 14. Phased build plan

| Phase | Ships with | Scope | Exit gate |
|---|---|---|---|
| **T0: MVP** | spec Phase 0 / ML M0 | `:core:telemetry` (counters, histograms, pull gauges, stripes, registry freeze, minute-tier codec and store, flusher); `:core:telemetry-android` (FrameMetrics by screen × mode, startup TTID/TTFD, `ApplicationExitInfo`, crash handler); instrument the thumb pipeline, the DB driver wrapper and the grid/scrub; unit tests; microbenchmarks; Diagnostics Overview, Frames and Storage tabs; level switch | Microbenchmark gates met; Macrobenchmark Full vs Off Δ p99 ≤ 0.1 ms; telemetry vs Macrobenchmark agreement within one bucket |
| **T1: Complete local** | spec Phase 1 | Hour/day rollups, retention, quota manager; event ring, errors/recoveries, funnels; sync, viewer, editor/export, search instrumentation; R8 level rules; Media and Errors tabs; `.lumatel` export bundle plus desktop decoder | 7-day soak on a midrange device: ≤ 3 MB, no flush > 5 ms; synthetic 400-day test ≤ 8 MiB |
| **T2: ML** | ML M1–M2 | `MlTelemetry` in the Conductor (affine), spans keyed by jobId with Perfetto async tracks, lane-timeline ring, residency/thermal/battery gauges, calibration events, a shared flight recorder; ML tab; dev overlay; Debug ring; ProfilingManager captures | B1 run (`ml-runtime.md` §14) shows identical frame numbers with telemetry Full vs Off; preemption p99 visible in Diagnostics matches the trace |
| **T3: Export** | after the network module exists | `:core:telemetry-otlp`, Test connection, export cursor | Round trip into a local OpenTelemetry Collector → Prometheus; payload audit shows only enum attributes |

---

## 15. Decisions

All decided on 9 October 2026 (rationale in `../decisions.md` D14).

| ID | Topic | Decision |
|---|---|---|
| U1 | Default level in release builds | **Full** (local-only, ≤ 0.5 MB RAM, ~2–5 MB disk) |
| U2 | INTERNET permission for the exporter | The single permission shared with the network module (model downloads and generation). The exporter is runtime-gated and off unless configured; no flavour |
| U3 | Storage engine | Custom append-only compact segment files (§5.1) |
| U4 | Cap and retention | 8 MiB hard cap; minute 7 d / hour 90 d / day 400 d / events 30 d |
| U5 | ProfilingManager captures | Debug or explicit button only, in a separate 32 MB / 3-day `captures/` area outside the 8 MiB cap |
| U6 | JankStats in release | No: FrameMetrics listener directly in release; JankStats is debug only |
| U7 | StrictMode listener in release at Full | Yes (counts only) |
| U8 | Exporter transport | HTTPS; plain HTTP allowed for localhost/LAN collectors after a one-time confirmation |
