# Diagnostics (`:feature:diagnostics`)

Design: [design/diagnostics.md](../design/diagnostics.md). Data: [telemetry.md](telemetry.md), [architecture/telemetry.md](../architecture/telemetry.md). Status: written, not yet compiled.

## 1. What it does
Hidden telemetry wall: a frame ribbon on every tab, then Overview, Frames, Media, ML (lane timeline), Errors, Storage; range chips Live to 1 y. Depends only on core modules. It reads; it never records into what it shows.

## 2. Entry points
| What | Where |
|---|---|
| `DiagnosticsRoute` (`data object`), `DiagnosticsScreen`, `DiagnosticsContent` (test entry), `DiagnosticsViewModel` | `feature/diagnostics/.../DiagnosticsNavigation.kt` |
| Ticker and actions | `state/DiagnosticsController.kt` |
| Observable slots | `state/DiagnosticsState.kt` |
| Slot data classes | `model/Models.kt` |
| Builders per tab, sources | `data/*Builder.kt`, `data/MetricSource.kt` |
| Charts, tabs | `ui/Charts.kt`, `LaneTimeline.kt`, `*Tab*.kt`, `Chrome.kt` |

## 3. How it works
```
host (DiagnosticsHost) -> MetricSource (Live | History) -> Builder -> immutable slot data -> DiagnosticsState field -> leaf composable
          ticker 4 Hz, IO ---------------------------------^ (slot runs every N ticks, selected tab only)
```
- **Ticker:** one loop, ON_RESUME to ON_PAUSE. Slots run at 4 Hz divisors (1, 0.5, 0.25 Hz). Skipped while the list scrolls (one catch-up on settle); a chart under a finger is held until 1.5 s after release.
- **Sources:** `LiveSource` = delta of two `LiveSnapshot`s (baseline 30-60 s old); `HistorySource` = `TelemetryReader` over a decode cached up to 15 s (tier by range). Metrics are addressed by name and label lists, never enum types.
- **Slot data** is pre-formatted strings plus `Series` (content equality). Equal data is a no-op state write, so only a changed slot recomposes.
- **Live charts** (ribbon, strip, timeline) read a `version` in the draw lambda only, so 4 Hz updates never recompose. `LaneAccumulator` pulls deltas from `host.lanes` and keeps 2,048 quanta.
- **Chrome/insets:** the child-task `LumaTopAppBar` sits in a Column above the tab content; the scrolling `LazyColumn` owns `navigationBarsPadding()` so its last row clears gesture/three-button navigation. No screen-level status-bar padding.

## 4. Decisions & why
| Decision | Why (rejected) |
|---|---|
| Slot per composable, formatted-string data | "update in place": unchanged value, no work (one state object for the screen) |
| Name-based metric access | `:ml` and features add dimension values without touching this screen |
| Errors tab reads history even in Live | exits are ingested at start (a live window has nothing) |
| Timeline steps at 4 Hz | easing needs per-frame invalidation, dropped under thermal and reduced motion anyway |
| Local Canvas charts | no design-system chart primitives existed; swap when they land |

## 5. Performance contracts
Ribbon pass < 0.3 ms, timeline draw < 1.5 ms (targets). No per-widget timers or Choreographer; zero updates when hidden or backgrounded; no allocation in draw lambdas beyond cached paths; all reads on IO. The screen tags its frames `UiScreen.Diagnostics`; every product number uses the `Product` filter.

## 6. How to extend
- **Add a panel:** (1) data class in `model/Models.kt`; (2) builder fn using `BuildCtx.src` (`counter`, `histogram`, `gauge`, `seriesOf`); (3) field in `DiagnosticsState` and a `Slot(id, tab, everyTicks)` in the controller; (4) `section(key, title) { MySlot(state) }` in the tab file, a leaf composable that reads only its field; (5) metric names in `data/MetricSource.kt` `M`; (6) test the builder with a fake `MetricSource`. Use `GateNotice` for no-data/Off/needs-Full and `StatusMark` (shape plus word) for targets.
- **Add a tab:** extend `DiagTab`, add a `LazyListScope` extension, add it to the `when` in `DiagnosticsContent`.

## 7. Wiring
Route entry in `LumaNavDisplay.kt`; `DiagnosticsHost` bound by `TelemetryBindings` (`:core:telemetry-android`, must be a direct `:app` dependency); entry row lives in Settings (About, 7 taps). See `feature/diagnostics/WIRING.md`.

## 8. Gotchas & TODOs
- Needs `ml.*` names from the telemetry catalog; ML class values must be `C0..C4`. Missing metrics show "No data yet".
- The timeline frames row assumes evenly spaced frames (the ring has no timestamps).
- TODO: preempt markers and governor row, floating tooltips (details show in a caption), TalkBack lane actions, wall mode (>= 840 dp), exporter config, cache budget meters, `ml.resident_state` ladder, Roborazzi shots, font-scale 2.0 checks.

## 9. Tests
`src/test/.../BuildersTest.kt`: builders over a fake source, status thresholds, formatting, content equality, lane accumulator. Run `./gradlew :feature:diagnostics:testDebugUnitTest`. TODO: screenshots per tab (light/dark) and a recomposition-count test per slot.
