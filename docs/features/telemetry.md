# Telemetry (`:core:telemetry`, `:core:telemetry-android`)

Design: [architecture/telemetry.md](../architecture/telemetry.md). Screen: [diagnostics.md](diagnostics.md). Status: written, not yet compiled or benchmarked; every number is a target.

## 1. What it does
Always-on, local-only metrics for every surface. Recording is lock-free and allocation-free. Aggregates persist in a compact file store (8 MiB cap) and are read by Diagnostics, a desktop decoder or a `.lumatel` bundle.

## 2. Entry points
| What | Where |
|---|---|
| Declare: `MetricGroup`, `counter/histogram/gauge/span/event`, `dim<E>()` | `core/telemetry/.../MetricGroup.kt`, `Instruments.kt` |
| Platform groups (frame, startup, exit, proc, error) and enums | `.../catalog/StandardMetrics.kt` |
| `Telemetry.start/level/live()`, `UiContext`, `TelemetryControl` | `.../Telemetry.kt` |
| `DiagnosticsHost` (everything the UI needs) | `.../DiagnosticsHost.kt` |
| Read: `TelemetryReader`, `LiveStats`, `LiveRings`, `CrashArtifact` | `.../reader/`, `.../live/`, `.../store/Crash.kt` |
| Android setup `AndroidTelemetry.install`, `TelemetryOptions` | `core/telemetry-android/.../AndroidTelemetry.kt` |
| Collectors: `FrameCollector`, `ExitInfoReader`, `CrashRecorder`, `StartupMarks`, `MemorySampler`, `StrictModeCounter`, `TraceCapture` | same package |

```kotlin
object ThumbTelemetry : MetricGroup("thumb") {            // beside the code it measures
    val lookup   = counter("lookup", dim<Tier>())
    val decodeUs = histogram("decode_us", MetricUnit.Micros, 50L..2_000_000L, dim<Format>())
    val memBytes = gauge("mem_bytes", MetricUnit.Bytes)
    val failed   = event("failed", protected = true)       // never sampled out, rate capped
}
// contribute: @Provides @IntoSet fun group(): MetricGroup = ThumbTelemetry
ThumbTelemetry.lookup.inc(Tier.Memory)                     // enums only, no String parameters
ThumbTelemetry.decodeUs.time(Format.Heif) { decode() }     // traced(h) { } adds a Perfetto section
ThumbTelemetry.memBytes.bind { cache.sizeBytes() }         // pull gauge, read once a minute
ErrorTelemetry.raise(ErrDomain.Export, ErrCode.NoSpace)    // raise(domain, throwable) keeps hashes only
```
Options: `minLevel`, `writer = Writer.Affine` (exactly one writer thread: `frame.*`, `ml.*`), `subBits` (2 or 3).

## 3. How it works
```
record -> cells (monotonic Long) -> Flusher.tick 60 s: snapshot - previous = Block -> SegmentStore (m/ h/ d/)
                                  \-> LiveStats (snapshot subtraction) -> Diagnostics Live range
```
- **Cells:** never reset. Main/owned threads write their own stripe (`lazySet(get+n)`); other threads use 2 shared stripes (`getAndAdd`); affine metrics use one region. Events go to a lock-free MPSC ring.
- **Blocks:** non-zero series only, varint, CRC framed, dictionary ids; histograms are log-linear buckets (`Buckets`, one CLZ) plus sum; gauges keep last and max.
- **Files** (`noBackupFilesDir/telemetry/`): `m/` day files (7 d), `h/` month (90 d), `d/` year (400 d), `ev/` events (30 d or 1 MB), `crash/` scrubbed artifacts (last 8), `dict.bin`, `crash.mmap`. Closed periods are Deflated. Persist every 5 min, on ON_STOP, on trim.
- **Rollups:** hour and day accumulators are exact bucket sums, written at boundaries; `Flusher.recover()` rebuilds missing ones at start.
- **Quota:** above 8 MiB evict to 7 MiB (debug ring, sampled events, minute, hour, day; protected events last). Under 200 MiB free, minute blocks stop.
- **Levels:** Off, Basic, Full (release default), Debug (back to Full after 30 min). R8 rewrites `TelemetryBuild.MAX_LEVEL` (`core/telemetry/r8/*.pro`).
- **Two processes:** `:ml` flushes to `telemetry/ml/` with its own dictionary. `TelemetryReader.openProcesses` merges by series name (union, one writer per series). Exits for both come from the UI process.

## 4. Decisions & why
| Decision | Why (rejected) |
|---|---|
| Custom segment files | retention is "delete a file" (SQLite: second DB, WAL traffic) |
| Cumulative cells, delta flush | no read-reset race or lost update (reset-on-read) |
| Enum dimensions only | privacy by construction, array index (string keys) |
| FrameMetrics directly in release | no per-frame objects (JankStats stays debug) |
| Crash record in a dirty mmap | no file open on the crash path; message never written |
| Full by default in release | about 0.4 MB RAM, 2-5 MB disk, local only |

## 5. Performance contracts (targets, verify on device)
Counter on main/owned stripe <= 5 ns, shared <= 25 ns; histogram record <= 15 ns; `time {}` <= 80 ns; event <= 60 ns; Off <= 1 ns; frame callback <= 5 us, 0 alloc; full-catalog flush <= 2 ms; RAM <= 512 KB; Full vs Off p99 overrun delta <= 0.1 ms. Flusher runs on `luma-telemetry` at nice 19; frames on `luma-signals`. Never record in composition.

## 6. How to extend
- **Add a metric:** declare it in your module's `MetricGroup` (name `[a-z][a-z0-9_.]*`, <= 48 chars incl. group, <= 2 dims, <= 256 series), contribute the group `@IntoSet`, record at the event site, add a `Telemetry.start` + `Flusher` round-trip test. Changing a histogram range needs a new name (ranges live in `dict.bin`).
- **Add a collector:** Android-only code goes in `core/telemetry-android`, records through a standard group, started from `TelemetryRuntime.start()`.
- **Show it:** [diagnostics.md](diagnostics.md) "How to extend".

## 7. Wiring
`AndroidTelemetry.install(app, graph.metricGroups, TelemetryOptions(...))` after the graph is created; `onTrimMemory`/ON_STOP hooks; `:app` depends on `:core:telemetry-android`. Full checklist: `feature/diagnostics/WIRING.md`.

## 8. Gotchas & TODOs
- Registry freezes at `Telemetry.start`; later groups never record. Registry violations throw in debug, drop and count `tel.series_overflow` in release.
- `proc.*`/`frame.*` are UI-process only; `tel.*` exists in both (reader sums).
- TODO: Debug ring, Perfetto counter mirroring, final delta block on crash path, UI quota does not evict `ml/`, affine single-writer assert, exporter module, device microbenchmarks. `ProfilingManager`/`ApplicationStartInfo` calls are marked verify.

## 9. Tests
`core/telemetry/src/test`: buckets, codec and corruption, concurrency, flusher/rollup/recovery, quota and 400-day soak, instruments, privacy, `DiagnosticsSupportTest` (rings, live stats, scrubber, delete, debug revert). Run `./gradlew :core:telemetry:test`; bench `:core:telemetry:runBench`; decode `:core:telemetry:decode --args="<dir|bundle>"`.

## Integration update (9 October 2026)

App directly depends on telemetry-android, exposes the MetricGroup multibinding set, installs AndroidTelemetry after graph construction, forwards memory trim and process ON_STOP. All background flushes remain on the telemetry handler. First-viewport fullyDrawn and ML-process lane/metric integration remain unhooked.
Validation: source wiring applied; awaiting first full assembleDebug and device checks. No performance targets are claimed as measured.

The app metric-group set permits an empty set until feature instrumentation is contributed. Registry.freeze still adds TelemetryStats automatically; Metro must not reject this legitimate empty feature catalog.

Startup regression (10 October 2026): ErrorTelemetry's protected event is named error.raised_event; the error.raised counter remains unchanged. They previously collided in strict registry initialization and crashed debug startup. StandardCatalogTest reproduces the full Android standard-catalog freeze in strict mode.

Idle flush and compression (11 October 2026): a previous tick's `tel.flush_us` alone no longer creates an endless chain of idle minute blocks. Under quota pressure the newest raw period can be compressed losslessly before advancing to the next eviction tier. Compression and appends to the same active compressed period stream through fixed 8 KB buffers and replace fsynced temporary files atomically. The regression checks exact decoded block counts and values after a subsequent append. See the quota follow-up and build-resume checkpoint for the final frame-eviction behavior and fresh evidence; the full 400-day soak and device targets remain unverified.

Quota follow-up (11 October 2026): after whole-period eviction/compression, the manager can remove oldest complete frames inside the current period, copying retained encoded bodies/CRCs unchanged. It preserves the unfinished hour's minute sources and the unfinished day's hour sources so restart recovery remains exact. Day recovery combines today's completed hours with the current hour's minutes, avoiding loss and duplicate accumulation. A compressed file is authoritative after publication even if a crash left the raw file behind. Build 34 passes 80 telemetry tests, including the original tight-quota scenario, intact retained frames, append/crash recovery and exact 150-event hour/day totals after restart; only the separate 400-day soak was excluded and remains required. A policy smaller than its dictionary and protected incomplete-rollup sources cannot guarantee its cap; this protected minimum is explicit.
