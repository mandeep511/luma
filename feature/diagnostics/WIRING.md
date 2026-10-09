# Diagnostics wiring (for the integration agent)

Written by the code-writer pass; nothing here has been compiled or run.

## Gradle
- `settings.gradle.kts`: add `":feature:diagnostics"` (`:core:telemetry` and `:core:telemetry-android` already listed).
- `:app` must depend directly on `:core:telemetry-android` (it contributes `TelemetryBindings`) and `:feature:diagnostics` (contributes the ViewModel).
- `:core:ml` (later): depend on `:core:telemetry`; the `:ml` process module on `:core:telemetry-android`.
- R8: apply `core/telemetry/r8/telemetry-release.pro` (MAX_LEVEL 2) to release/benchmark and `telemetry-off.pro` for `-PlumaTelemetry=off`, from the `luma.android.application` convention plugin.

## Application (`LumaApplication.onCreate`)
Create the graph first (it only wires factories), then install telemetry before anything records:
```kotlin
val rt = AndroidTelemetry.install(this, graph.metricGroups,
    TelemetryOptions(debuggable = (applicationInfo.flags and FLAG_DEBUGGABLE) != 0))
```
- `AppGraph` needs `val metricGroups: Set<MetricGroup>` (Metro `@Multibinds`; modules contribute `@Provides @IntoSet`). `standardGroups` (frame, startup, exit, proc, error) are added by `install`, do not contribute them.
- `install` already does: registry freeze, `Telemetry.tracer`, FrameMetrics listener on `luma-signals` for every activity window (lifecycle callbacks, no `MainActivity` hook), start-type bookkeeping, StrictMode counting (release, Full), crash mmap handler, memory gauges, `luma-telemetry` thread (60 s tick, 5 min persist), `ApplicationExitInfo` read 10 s later, `ApplicationStartInfo` (API 35).
- Forward `onTrimMemory(level)` to `AndroidTelemetry.onTrimMemory(level)` (the existing ComponentCallbacks2).
- `ProcessLifecycleOwner` ON_STOP: `AndroidTelemetry.onBackground(sync = true)` (adds `androidx.lifecycle:lifecycle-process` to `:app`).
- Call `AndroidTelemetry.startup?.fullyDrawn()` beside `reportFullyDrawn()` (first viewport drawn); `graphDone(us)` / `dbOpened(us)` where measured.
- `:ml` process Application: `AndroidTelemetry.install(app, mlGroups, TelemetryOptions(process = ProcessKind.Ml))`. Segments go to `telemetry/ml/`. In the UI process call `AndroidTelemetry.setLaneSource(...)` with the binder-backed `LaneSource`.
- Optional: `AndroidTelemetry.registerStorageProbe("Thumbnail disk cache") { bytes }` for Storage rows; `AndroidTelemetry.exits?.addListener(...)` for the ML LMK penalty.
- Frame-listener sharing: pass the ML governor's `FrameCollector.FrameListener` in `TelemetryOptions.frameListeners` (one listener, two consumers).

## Navigation (`app/navigation/LumaNavDisplay.kt`)
```kotlin
entry<DiagnosticsRoute> { DiagnosticsScreen(onBack = { backStack.removeLastOrNull() }) }
```
Entry point is in Settings (not this module): About, tap Version 7 times, Labs section, "Show Diagnostics" switch adds a row that navigates to `DiagnosticsRoute`. Debug builds: shortcut deep link `luma://diagnostics`.

## DI
`DiagnosticsViewModel` is `@ContributesIntoMap` and injects `DiagnosticsHost` (bound by `TelemetryBindings` to `AndroidTelemetry.host`) plus the IO dispatcher. No other bindings.

## Settings link
Settings, Privacy "Diagnostics data: Off / Basic / Full" should call `DiagnosticsHost.level = ...` (it persists in `luma_telemetry` prefs). Debug is only selectable inside Diagnostics.

## Contracts other modules must meet for panels to fill
- Metric names per telemetry.md section 1. ML class dimension values must be `C0`..`C4`; lane ring ids: gpu, npu, cpu big, cpu little, decode, net (0..5).
- Optional extras the screen reads when present: `ml.resident_state{slot}` gauge 0..5, `ml.duty_cycle` in permille, `ml.thermal_headroom` x1000, event `ml.job` (packed = class, a = job id, b = e2e us).
- `:core:ml` writes `LiveRings.lanes.record(...)` inside `:ml`.
