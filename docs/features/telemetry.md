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
