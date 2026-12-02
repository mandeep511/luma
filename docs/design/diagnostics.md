# Diagnostics screen: design spec

Status: design proposal, 9 October 2026. Prototype: `design/explorations/diagnostics/index.html` (serve the folder over http, for example `python -m http.server` in `design/explorations`, then open `/diagnostics/`). Query parameters for review links: `tab=overview|frames|media|ml|errors|storage`, `range=live|1h|24h|7d|30d|1y`, `theme=light`, `wall=1`, `only=<tab>` (with wall), `scn=scroll|fling|search|index|thermal|squeeze`.

Read with `docs/architecture/telemetry.md` (§1 catalog, §8.1 live rings, §8.2 two processes, §10 levels, §12 screen sketch) and `docs/architecture/ml-runtime.md` (§1.2 classes, §2 residency, §4 governor, §7 observability, §12 `:ml`). Tokens: `design/explorations/tokens.css`, `docs/design-system.md`. Numbers shown in the prototype are synthetic.

## 1. Concept

A telemetry wall for one engine, in Gallery's own voice. Same pearl and umber palette, Newsreader for section titles, Figtree for everything you read as data. No cards: space and hairlines group things, so the numbers carry the weight. Bronze is the only accent and means "the thing you are measuring". Red means a target was missed, and is never alone: a triangle and a word go with it.

The one memorable element is the **frame ribbon**: a 26 dp strip under the top bar, on every tab, drawing the last 600 frames. The engine's pulse stays visible while you read any other tab. When nothing moves it goes still, and the label says "Still, no frames", because nothing is drawn so nothing is measured. The second memorable element is the **lane timeline** on the ML tab, which puts ML quanta, frames and governor mode on one time axis, so the founder can see rule I1 (ML never costs a frame) with his own eyes.

Dark is the default for this screen (it is a night-time instrument), light is fully supported. The theme follows the app setting; the prototype toggle is only for review.

Principles applied (from the three design skills and the dataviz skill):

1. **Precise typography with numerals that line up.** Figtree tabular figures in every column and readout, the 56 dp hero number included: it ticks at 1 Hz, so proportional figures would make it shift (CLAUDE.md performance rules). Serif is reserved for section titles, as in the rest of the app.
2. **Structure by space and hairlines, not by boxes.** Cards are used nowhere. The only elevated surfaces are the sheet, dialog, toast and tooltip, where elevation means something.
3. **Colour is computed, then doubled up.** The class ramp C0 to C4 is one bronze hue stepping in lightness, validated with the dataviz `validate_palette.js --ordinal` for both surfaces (light end at least 2:1, steps at least 0.06 OKLCH L apart). Every encoding has a second channel: class letters on segments of 12 dp or more, hatching for speculative C2 and for over-deadline bars, status shapes (check, half circle, triangle) with words.
4. **Motion that answers something.** The only continuous motion is the data itself. The lane timeline eases left between 4 Hz redraws so it never steps; the live dot pulses once a second; tabs slide a thumb in 180 ms. Reduced motion stops the dot and the timeline easing (the tick then steps).
5. **Every state designed.** Live, frozen, empty (nothing stopped in the last hour), loading (shimmer on export), busy (capture), disabled (two traces stored), error (exporter endpoint), destructive confirm.

Skills loaded for this work: `anthropic-skills:design-taste-frontend`, `anthropic-skills:frontend-design`, `frontend-design:frontend-design`, `dataviz`. Where they conflict with the Gallery language, the language wins: the external `design-taste-frontend` skill's ban on serifs in dashboards and its preference for Geist or mono were overruled by `tokens.css` (Newsreader for titles, Figtree everywhere else; numbers use Figtree tabular figures, not a mono face).

## 2. Entry

Two layers, both from `telemetry.md` §12 and the brief (hidden gesture plus a settings toggle):

| Step | Behaviour |
|---|---|
| Gesture | Settings, About, tap the **Version** row 7 times. From tap 3 a toast counts down ("4 more taps to unlock Labs"). Each tap gives `HapticFeedbackConstants.CLOCK_TICK`; the 7th gives `CONFIRM`. A 1 s gap resets the count. No visual change before tap 3, so it stays hidden. |
| Reveal | A **Labs** section appears under About with a switch "Show Diagnostics" (off). |
| Settings toggle | The switch adds a **Diagnostics** row (chevron "Open") to Settings. The setting persists; turning it off hides the row again. |
| Debug builds | Also a launcher shortcut deep link `luma://diagnostics`. |
| Level Debug | Never reachable from the gesture alone; only from Storage, Recording level. It returns to Full after 30 minutes (visible countdown). |

Route: `DiagnosticsRoute : NavKey`. Back returns to Settings. The screen sets `UiContext.screen = Diagnostics`, so its own frames never pollute the product's numbers.

## 3. Layout (dp)

Phone 412 x 915 reference, 16 dp side margins, 4 dp rhythm.

| Region | Spec |
|---|---|
| System bar | inset |
| Top bar | 56 dp. Back 48 dp target. Title `type-section` (Newsreader 21/28). Right: live dot 8 dp plus caption "Live" or the range label (12/16, secondary). |
| **Frame ribbon** | 44 dp total: 18 dp caption row (mode and refresh rate, `type-caption`), 26 dp canvas. Full bleed, hairline divider above and below, `surface` fill. One bar per frame (0.69 dp wide at 600 frames), height = frame time on a 0 to 16 ms scale, bar colour `bar` or `error` past the deadline, deadline hairline. |
| Section control | `LumaSegmentedControl`, 40 dp high, 3 dp inner padding, margin top 8. Six equal segments of about 60 dp, 12/16 medium. Thumb 180 ms `ease-standard`. At font scale above 1.15 it becomes a horizontally scrolling tab row with 88 dp minimum segments. |
| Range chips | `LumaChips`, 32 dp high, 8 dp gaps, 8 dp vertical padding, horizontally scrollable, hidden scrollbar. Live, 1 h, 24 h, 7 d, 30 d, 1 y. |
| Body | Scrolls. Sections separated by 24 dp above and below plus a 1 dp `divider`. Section header: title `type-title` (Newsreader 18/24) left, 12/16 secondary meta right, 12 dp below. |
| Sheet | Bottom sheet, radius 24, max 78% height, 16 dp padding, grab handle 36 x 4. Used for crash detail and exporter. |
| Dialog | Radius 24, 24 dp padding, 24 dp side margin. Destructive action is outlined in `destructive`, never sand. |
| Touch targets | 48 dp minimum everywhere; chips are 32 dp visual with a 48 dp hit area (`minimumInteractiveComponentSize`). Table rows 36 dp visual, 48 dp when tappable. |

Typography use: hero 56/56 Figtree 500 (one per view); stat value 18/24 Figtree 600 tabular; table 14/20; caption and chart text 12/16 (chart axis text 11); numbers never wear a series colour.

**Wall mode** (tablet, desktop prototype, or `adb` screen mirroring in landscape): the same panels, no tab control, three columns of at most 440 dp, each panel headed by a `type-headline` title over a 2 dp rule. This is the "telemetry wall" for the founder. It is the same composables with `LocalDiagnosticsWide = true`; nothing is redrawn differently.

## 4. Tabs, charts and data bindings

Metric names are from `telemetry.md` §1 (`group.metric`, `[dims]`). "Range" means the reader picks a tier automatically: minute tier up to 7 d, hour up to 90 d, day beyond; Live is the in-memory window.

### 4.1 Overview

| Element | Chart / form | Binding |
|---|---|---|
| Missed frames hero | One hero number (56 dp), 150 x 36 dp sparkline, meter 0 to 2% with a tick at the 1% target, three stat tiles p50/p95/p99 overrun | `frame.missed` / `frame.total` [all screens, all modes]; `frame.overrun_us` p50/p95/p99 (clamped at 0). Status: under 0.7% ok, 0.7 to 1% near, 1% and over: over |
| Frame overrun by screen | Table, 8 rows sorted by missed %, over-target rows shaded plus triangle | `frame.*` [screen], mode summed. Columns p50, p95, p99 overrun (ms), missed % |
| Startup | Two bullet bars (cold, warm): bar = p95, tick = p50, target line at 1 s and 400 ms; then first frame and fully drawn p95 | `startup.fully_drawn_us`, `first_frame_us` [type]; `startup.count` [type]; `startup.profile_status` |
| Memory | UI: stacked bar Java / native / graphics and code, status vs 250 MiB PSS ceiling. `:ml`: meter vs ML budget with tick | `proc.rss_kib`, `java_kib`, `native_kib`, `pss_kib` (UI); `ml.resident_bytes`, `ml.ml_budget` (`:ml`); lmk penalty from `exit.reason[lmk]` |
| Thermal and battery | Thermal number plus 60 s area line with zones (0.5 duty cycle starts, 0.85 bulk off), four tiles: battery, charging, power saver, governor | `ml.thermal_headroom` (x1000), `ml.battery_pct`, `ml.charging`, `ml.duty_cycle`, `ml.q_mode` |
| Indexing | Three 6 dp meters (embeddings, faces, text) with counts, a status line saying why work is paused | `ml.bulk_assets_per_min`, ledger counts via `LumaIndexingStatus` source |
| Exits, 7 days | Four stat tiles: crashes (crash plus native), ANRs, memory kills, background freezes | `exit.reason[...]` summed over 7 d |
| Footer | Level and bytes used, "Change" chip to Storage | `tel.level`, `tel.disk_bytes` |

### 4.2 Frames

| Element | Spec |
|---|---|
| Filter | Two single-row scrolling chip rows: screen (11 values) and interaction (All, Scroll, Fling, Scrub, Pinch, Drag). |
| Frame strip (Live only) | Canvas 380 x 72 dp, 600 bars scaled 0 to 16 ms, deadline hairline. Other ranges show an empty state with "Go to Live". Binding: frame ring `(overrunUs, UiContext)`, `totalUs` (§8.1). |
| Distribution | SVG histogram, 40 bars (8 per octave, 2 to 64 ms, log axis, as recorded), 2 dp gaps, 2.5 dp rounded caps, y axis log by default with a "Use linear" chip. Bars past the deadline use the hatch fill (error tint plus 45 degree lines). Deadline line 1.5 dp `error`. p50 and p99 markers `secondary`, **p95 marker `accent`** 2 dp with an 8 dp dot and 2 dp surface ring. Hover or press-hold a bar: bucket range, count, share. "View as table" swaps to a table of non-empty buckets. Bind `frame.total_us` [screen x mode]; deadline from `frame.refresh_hz` (1000 / Hz). Percentiles computed from buckets at read time. |
| p95 by interaction | Four small multiples (Scroll, Scrub, Viewer, Editor), same 2 to 14 ms scale, deadline line, 2 dp line, 10% area wash, end dot. Replaces a four-colour line chart, so no categorical palette is needed. Bind `frame.total_us` p95 per window, [mode] or [screen]. |
| Janky frame phases | One 22 dp stacked bar of six phases (input, anim, layout, draw, sync, swap) with the largest in accent, direct values beneath, then the last three `jank` events (time, screen and mode, overrun). Bind `frame.input_us ... swap_us` (Full level) and event `frame.jank`. |

### 4.3 Media

| Element | Spec and binding |
|---|---|
| Where thumbnails come from | Hero "served without decoding" (memory plus disk share) with sparkline; 26 dp 100% stacked bar memory / disk / provider / decode, 2 dp gaps, neutral steps for the first three and **accent for decode** (the costly one). `thumb.lookup` [tier] |
| Decode time by format | Range bars: p95 bar, p50 tick, eight formats. `thumb.decode_us` [format] |
| Queue by priority | Table: in flight with micro bar, wait p95. `thumb.inflight` [lane], `thumb.queue_wait_us` [priority] |
| Caches | Meters vs budget: `thumb.mem_bytes`, `thumb.disk_bytes`, plus `CacheBudgets` |
| Slowest statements | Range bars of the 5 highest p95 statement ids, then main-thread queries (bug counter, must be 0), WAL, database size, checkpoint p95. `db.step_us` [statement id], `db.main_thread_query`, `db.wal_kib`, `db.db_kib`, `db.checkpoint_us` |
| Library sync | Four tiles (incremental runs, full runs, observer to visible p95, generation lag), folder walk table by provider. `sync.run`, `sync.observer_to_visible_us`, `sync.generation_lag`, `sync.saf_walk_us` [provider], `sync.items` |

### 4.4 ML

| Element | Spec and binding |
|---|---|
| Governor | Four tiles (mode, quantum, thermal, duty), memory budget meter. `ml.q_mode`, `ml.thermal_headroom`, `ml.duty_cycle`, `ml.resident_bytes` vs `ml.ml_budget` |
| **Lane timeline** | Canvas, rows 22 dp: gpu, npu, cpu-big, cpu-little, decode, net. Below: frames row (30 dp, same bars as the ribbon, aligned in time) and governor row (12 dp, neutral block while in Gesture). Window chips 10 s, 2 s, 400 ms, plus Freeze. Segments filled with the class ramp (C0 darkest in light, lightest in dark); C2 gets the hatch overlay; a class letter appears once a segment is at least 12 dp wide (10 sp 600). **Preemption** marker: 1.5 dp line through the lane row plus a 9 dp triangle above it, at the end of the last non-C0 quantum. Tap or hover a segment: class and name, task, model, batch, accelerator, duration against predicted, job id. Press and hold freezes. Legend uses the same badges as the segments. Source: lane ring `(lane, class, slot, startMs16, durUs)` pulled from `:ml`; preempt markers from `ml.preempt_us` [mode] events; frames from the frame ring; governor from the `UiContext` mode log. |
| Queue depth | Five rows: class badge, name, log-scale bar in the class colour, count right. C4 shows "paused" with the reason in the note. `ml.queue_depth` [class] |
| Model residency | One row per slot: name and role, 5-notch ladder (On disk, Mapped, Prepared, On accelerator, Hot; Absent is zero notches), state word, MiB. `ml.resident_bytes` [slot], `ml.residency` [from x to] |
| Speculation and preemption | Hit rate, waste %, waste budget (20%) as a meter with tick; preempt p50 and p99 against the 30 ms Still quantum; overruns per 1k; quarantined. `ml.spec_hit`, `ml.spec_waste` [hint], `ml.preempt_us` [mode], `ml.quantum_overrun_us` [lane], `ml.overrun_blamed` [lane], `ml.quarantined` |
| Model speed by lane | Table model, lane, invoke p50, p95. `ml.invoke_us` [slot x lane] from calibration events |
| Thermal headroom | Same chart as Overview, last 60 s |
| Recent jobs | Last 6 sampled jobs: class badge, task, model on accelerator, wait, end to end, job id. `ml.job` sampled events with `ml.queue_wait_us`, `ml.e2e_us` |

Class colours (validated, ordinal, one hue):

| Class | Light | Dark | Letter ink light / dark |
|---|---|---|---|
| C0 Interactive | #3F2410 | #F3D7AE | #FFFCF6 / #30261B |
| C1 Visible | #66411F | #D9AD78 | #FFFCF6 / #30261B |
| C2 Speculative (hatched) | #8A6030 | #B48752 | #FFFCF6 / #1B1815 |
| C3 Bulk | #AD7F45 | #8C6A41 | #30261B / #F1E9DD |
| C4 Opportunistic | #C59B63 | #65503A | #30261B / #F1E9DD |

### 4.5 Errors

| Element | Spec and binding |
|---|---|
| Process filter | Chips: UI and :ml, UI process, :ml process. Merged by time and series name; an `:ml` death never ends the UI session (§8.2). |
| Why the app stopped | One row per exit reason with a 80 x 24 dp mini bar series and a count. Never-expected kinds (crash, native crash, ANR, killed for memory) draw in `error`; expected kinds (frozen, closed by you) in neutral. Empty state for Live and 1 h: "Nothing has stopped in the last hour". Bind `exit.reason` [reason x importance], per process |
| Crashes and ANRs | Rows (kind, process, class, where, when, shape). Tap opens a sheet with the scrubbed stack (class chain and frames, no messages, 32 frame cap), a note (what was in flight, what recovered) and "Share report". Bind events `exit.crash`, `exit.anr`, `exit.native_crash`, `exit.pss_at_death_kib` |
| Errors and recoveries | Table domain and code, raised, recovered % with strategy (retry, fallback, degrade, skip), recovery p95. Bind `error.raised` [domain x code], `error.recovered` [domain x strategy], `error.recovery_us` |

### 4.6 Storage and actions

| Element | Spec and binding |
|---|---|
| Telemetry on disk | Hero MiB used, 14 dp segmented bar to 8 MiB with a 7 MiB cleanup tick, table by tier with retention. Bind `tel.disk_bytes` [tier], quota thresholds from §5.4 |
| Everything else | Rows: thumbnail disk cache, vector index (binary, int8, fp16), model files, compile caches, trace captures (count of 2), free storage (telemetry pauses below 200 MiB) |
| Recording level | 4 option radio group: Off, Basic, Full, Debug, with a plain description underneath. Off asks for confirmation. Debug shows a countdown and "returns to Full in 29:41". `tel.level` |
| Export bundle | `ACTION_CREATE_DOCUMENT` for a `.lumatel` zip. Loading shimmer, then toast "Saved gallery-2026-10-09.lumatel, 2.4 MiB" |
| Capture trace | `ProfilingManager.requestProfiling` (API 35). Button, then busy state (10 s progress, "Use the app now"), then done. Disabled with an explanation when 2 captures exist. Results in `captures/` (§7) |
| Exporter | Sheet with endpoint field, Test connection. `https` succeeds; plain `http` to a LAN host shows the one-time confirmation. Not configured means no worker and no socket |
| Delete telemetry | Destructive dialog stating bytes and consequences. Afterwards tiers show 0 and lists show "was deleted" empty states |

## 5. Chart rules (dataviz)

- Bars at most 24 dp thick (here 10 to 22), 4 dp rounded data end, square baseline; lines 2 dp round; markers 8 dp with a 2 dp surface ring; areas at 10% opacity; grid hairline solid, one step off the surface.
- Touching fills (stacked segments) are separated by a 2 dp surface gap, never a stroke.
- Text never wears a series colour: values and labels use `content` / `secondary`; identity comes from the mark beside the text.
- A legend is present for every chart with two or more encodings; direct labels only where they fit (stacks hide inline labels under 54 dp).
- One axis per chart, no dual axes. Four-way comparisons use small multiples with a shared scale.
- Every chart has a non-visual path: the Compose `semantics` summary states the headline, the tooltip data is reachable by TalkBack as a list, and the histogram has a table view. The lane timeline's table is Recent jobs plus the per-quantum tooltip content exposed as `CustomAccessibilityAction`s on a focused lane.
- Dark theme uses its own validated steps (table above), not an inversion.

## 6. Interaction

- Press or hover on any mark shows a tooltip (title bold, up to three lines). Touch uses press-and-hold (about 250 ms), the tooltip sits above the finger, clamped to the screen.
- **While a finger is on a chart, that chart stops updating.** Release restores updates after 1.5 s. This avoids content moving under the finger and also stops redraw work.
- Range chips apply to every tab at once; tabs that have no range meaning (Storage) ignore them.
- Scenario controls exist only in the prototype rail. In the real app they do not exist.

## 7. Update rates that do not perturb what they measure

Rules:

1. **Diagnostics reads, it never records into the series it displays.** It reads the same in-memory snapshot the overlay reads (§8). Its own frames are tagged `screen = Diagnostics` and excluded from all product views.
2. **One timer.** A single 4 Hz ticker owned by the screen's `LaunchedEffect`, started on `ON_RESUME` and cancelled on `ON_PAUSE`. Individual widgets subscribe to it at an integer divisor. No per-widget timers, no `Choreographer` callbacks.
3. **Hidden means off.** Only the selected tab's slots update. Backgrounded app: zero updates. Wall mode updates all visible panels at the same rates.
4. **Read, do not ask.** The `:ml` data (lane ring, queue depths, residency) is pulled over the existing binder as a delta since the last sequence number, at most 4 Hz and only while the ML tab is visible. It is a read of a ring, not a Conductor job, so it never enters the admission queue and cannot be preempted or preempt anything. Payload at 4 Hz is below 1 KiB.
5. **No binder calls of our own for system signals.** Thermal, battery and memory come from the governor's pushes (§6.4 of telemetry); the screen never calls `getThermalHeadroom` or `getMemoryInfo` itself.
6. **Skip while scrolling.** While the Diagnostics list is itself scrolling or flinging, the ticker coalesces: it skips ticks and applies one catch-up on settle. The screen therefore never competes with its own gesture.
7. **Canvas draws only when dirty and only the dirty chart.** The timeline redraws into a bitmap at 4 Hz and is slid with a `graphicsLayer` translation read in the draw phase (no recomposition). Under power saver or thermal headroom above 0.7 the slide is dropped and it steps at 4 Hz, which was the budget in §12 of telemetry. Reduced motion does the same.
8. **Update in place, never rebuild.** Every slot updates only its leaves: in Compose, each slot is its own composable reading its own snapshot of the ticker (`derivedStateOf` on the value rounded to its displayed precision), numbers are `Text` leaves with tabular figures, and charts read their series in `drawWithCache`/`onDrawBehind`. A slot whose displayed value did not change does no work at all. The prototype follows the same rule (`put()` in `design/explorations/_lib/patch.js`); the audit measured 0 nodes added or removed per tick on every tab, against a full subtree swap per slot per tick before.
9. **History reads are on demand.** Range changes read segment files on `luma-telemetry`'s lowest priority, one tier at a time, and cache the decoded result per `(range, minute)`; the 1 s and slower slots never re-decode.

| Slot | Rate | Source | Cost note |
|---|---|---|---|
| Frame ribbon | 4 Hz | frame ring (600 x 8 B) | One 600-bar canvas pass, under 0.3 ms |
| Frame strip, lane timeline | 4 Hz, only on that tab | frame ring, lane ring (2,048 x 24 B), `UiContext` log | Lane ring read is a delta; draw is the largest item, budget 1.5 ms |
| Overview hero, screens table, memory, thermal, indexing | 1 Hz | in-memory histogram snapshot, gauges | Percentiles from buckets, 70 series |
| ML head, queue depth, residency, recent jobs, speculation | 1 Hz (recent jobs 0.67 Hz) | `:ml` delta | |
| Frame distribution | 1 Hz | `frame.total_us` buckets | 40 bars |
| Small multiples, startup, media tiers | 0.5 Hz | window aggregates | Window tier changes only once a minute |
| Decode by format, DB, sync, exits, errors, caches | 0.25 Hz | segment files and slow gauges | |
| Storage tiers | 0.5 Hz | `tel.disk_bytes` gauge | No file listing on tick; sizes come from the quota manager |
| Capture progress | 2 Hz while capturing | local clock | |

The prototype follows these rates through the slot table in `app.js` (`slot(id, tab, ms, fn)`) so the numbers are checkable.

## 8. States

| Surface | States |
|---|---|
| Whole screen | Level Off: all charts show "Recording is off" with the Change chip; stored history stays readable. Level Basic: Full-only slots (janky phases, lane timeline, funnels) show a one-line "needs Full level" state. |
| Frame ribbon | Moving, still (caption says so), no data yet (flat line, "Waiting for frames"). |
| Strip, timeline | Live, frozen (button reads "Frozen", chart stops), non-Live range (strip explains, offers Go to Live), `:ml` unreachable (timeline greys and shows "ML process restarting", the UI keeps working). |
| Tables and lists | Empty (designed, with direction), partial (range has no data yet: shows what exists and the span), loaded. |
| Export, capture | Idle, busy, done, disabled (limit), failed (inline reason, retry). |
| Delete, level Off | Confirmation dialog with consequence text. |
| Status | ok (check), near (half circle), over (triangle), always with words. |

Copy rules: sentence case, plain verbs, errors name what happened and what to do; no emoji; tooltips never use jargon where a plain phrase exists ("Past the deadline", "Mapped weights cost almost nothing").

## 9. Accessibility

- TalkBack order: top bar, ribbon summary ("Last 600 frames, 1 missed"), tabs, range chips, then sections in visual order. Each section header is a heading. Tables use `Role.Table` semantics with row and column headers.
- 48 dp targets; chips 32 dp visual. Status never colour alone. Contrast: text 4.5:1; marks at least 3:1 except the lightest class steps (2 to 3:1) which are always labelled with letters or tooltips, as the dataviz rules require.
- Font scale 1.3 to 2.0: the section control becomes scrollable, two-column stat tiles stack to one, tables keep their first column and horizontally scroll the rest; chart text scales with the user's size up to 1.3 and caps there (chart height grows instead).
- Reduced motion: no pulsing dot, no timeline easing, no thumb slide, sheets fade.
- Haptics: tab change `SEGMENT_TICK`; Freeze `CONTEXT_CLICK`; destructive confirm `CONFIRM`; capture done `CONFIRM`.

## 10. New components and tokens (flagged)

| New | Notes |
|---|---|
| `DiagnosticsRibbon` | Canvas, frame ring |
| `HistogramBars`, `FrameStrip`, `LaneTimeline` | Canvas, feature-local (telemetry.md §12) |
| `MeterWithTicks` | Wraps `LumaLinearProgress` with target ticks and zones |
| `StatusMark` | Check, half, triangle plus text, used in rows and headers |
| `SmallMultiple` | 2 dp line, area wash, reference line, end dot |
| `ClassBadge` | C0 to C4 letter badge, hatched for C2 |
| Tokens | `diagClass0..4` (table in §4.4), `diagBar`, `diagBarStrong`, `diagTrack`, `diagGrid`, `diagErrTint`, neutral steps `diagN1..N6` (content mixed into surface at 78, 56, 40, 27, 17, 10%). There is no new warning hue: "near" is the half-circle shape in `secondary-on-tint`. |

Reused: `LumaTopAppBar`, `LumaSegmentedControl`, `LumaChips`, `LumaButtons`, `LumaBottomSheet`, `LumaDialog`, `LumaStatePanel`, `LumaIndexingStatus`, `LumaTextFields`.

## 11. Edge cases

- Clock jump or partial minute block: the affected window shows a small "partial" caption and is excluded from p-values.
- A series never written yet (fresh install, level just raised): the row says "No data yet" instead of 0.0.
- Percentile from a handful of samples: shown dimmed with the sample count in the tooltip below 100 frames.
- `:ml` killed while the ML tab is open: lanes go idle and grey, a toast "ML process restarted" appears, residency shows Absent until the rebind; the UI session is unaffected.
- Quota eviction while open: Storage shows the eviction count and which tier shrank.
- 60 Hz device: deadline line and thresholds derive from `frame.refresh_hz`; the histogram axis does not change.
- Screen rotation: tabs and range persist; wall layout engages at 840 dp width.
