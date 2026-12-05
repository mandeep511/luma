# Root keep-alive: switching tabs without rebuilding the page

Status: **implemented and installed 5 December 2026. The layer halves late frames but does not meet
the acceptance bar; the surviving ~100-150 ms frame is un-attributed.** Measured need, scoped
approach, acceptance test. The recorded 4 December timings below are the pre-implementation
baseline, not a claim about the shipped build.
Owner-facing symptom: "pages feel sluggish when switching; pages should be cached for a while
instead of being repainted."

## What is measured today (Pixel 9, installed build 2026-12-04 19:48)

Per interaction, real touches, `dumpsys gfxinfo` reset before each:

| interaction | frames | janky | P50 | P95 | slow UI |
|---|---|---|---|---|---|
| tab → Folders | 15-16 | 18.75-20 % | – | 61-73 ms | 3 |
| tab → Explore | 16 | 6.25 % | – | 53 ms | 1 |
| tab → All | 17 | 11.76 % | – | 69 ms | 2 |
| photo open | 62 | 6.45 % | 8 ms | 65 ms | 3 |
| photo close | 15 | 6.67 % | 12 ms | 24 ms | 1 |
| idle | **0 frames** | – | – | – | – |

Frame-stage breakdown of a Folders switch (`gfxinfo framestats`):

- traversal (measure + layout): **0.0-0.5 ms** on every frame;
- draw (display-list recording): 1-3 ms, except **one frame at 36.9 ms**;
- Vsync → PerformTraversalsStart: 10-24 ms on the late frames;
- SyncQueued → FrameCompleted: 3-5 ms; GPU P50 3 ms / P95 4 ms.

Reading: nothing periodic is running (idle renders zero frames), the entrance animation and the dock
are not the cost, and the timeline reads happen off the main thread. The switch costs **one
recording pass over the incoming page** (~37 ms), which misses two vsyncs and drags the next frames
late. A root that is already composed does not pay that pass.

### Premise check (4 Dec, before implementing)

The last sentence above is the part that is **not yet proven**, and it decides whether this whole
document is worth building. Compose is immediate-mode: the draw phase re-records the visible content
on *every* frame. Steady frames during the arrival fade cost 1-3 ms, so the page is being re-recorded
cheaply frame after frame; the 37 ms frame must therefore contain something *transient*, not "the
first recording of content that later frames reuse". Candidates that fit the data:

- first-time **glyph** shapes for the page's strings (rasterised off the UI thread, but the UI thread
  still pays text shaping/blob creation on first layout of those strings);
- first draw of **new bitmaps** (covers) with a synchronous texture/upload path;
- a `drawWithCache`/shader/brush that is built once per item on first draw;
- the frame that draws **both** the outgoing and incoming page during the switch.

If any of those is the cause, keeping the roots composed does **not** remove the 37 ms - it may only
move when it happens. So step 0 below is an attribution step, not an implementation step.

## Step 0: attribute the 37 ms (decides everything else)

Two ways, in order of preference:

1. **Sampling/method trace of one switch.** `Debug.startMethodTracingSampling` around the switch (a
   debug-only build, instrumentation removed afterwards) or Perfetto/`atrace` with the owner's
   consent for `security.perf_harden=0`. This names the frames/lambdas that burn the 37 ms.
2. **Ablation** if tracing is unavailable: switch to a root whose incoming content is deliberately
   reduced (header only, then header + one card, then the full list) and watch the slow-frame count.
   Slower (one build per step) but needs no device-global change.

Only if the trace shows composition/layout/record retention does the root layer below pay off.


## Goal

A root switch must be a visibility change: the incoming page's display list already exists, so the
first frame after a tap is a normal ~6 ms frame instead of a 37 ms recording pass.

Acceptance (same harness, `validation/smoothness-2026-12-04/measure-phone.ps1` + dock-tap
per-switch gfxinfo):

- every root switch: **≤ 1 slow frame**, P95 **≤ 35 ms**, janky ≤ 7 %;
- idle still renders 0 frames;
- no regression in photo open/close (P95 65 / 24 ms) and insert→catalog (625 ms).

## Options

**A. Hand all cached entries to `NavDisplay`** (today: `decoratedEntries.takeLast(activeKeys.size)`).
Composes the roots, but the default scene draws the whole stack, so three pages would draw every
frame — trading a 37 ms one-off for a permanent 3× draw cost. Rejected unless a scene strategy can
cull covered entries, which Navigation3 does not expose here.

**B. A root layer outside `NavDisplay`** *(recommended)*. Compose the three roots once in a
`Box`; the back stack keeps only child routes above the active root. Switch = change which root is
visible and enabled.
- Cleanest result: warm display lists, and the outgoing page never leaves composition.
- Cost: the back stack no longer *is* the root (back on a root must exit, deep links must set the
  active root, and `viewerOrigin`/`gridTargets` must name the active root's grid instead of
  `backStack[lastIndex - 1]`).
- Touches `LumaNavDisplay.kt` (1700+ lines, actively edited by other agents) plus its tests.

**C. Snapshot the outgoing page into a `GraphicsLayer` and blit it on return** while the live page
composes underneath. Smallest diff (no navigation change), but each root pins a full-screen layer
(1080×2424, ~10 MB GPU), the snapshot goes stale on any catalog/theme/motion change, and it
reintroduces exactly the "recorded layer" cost that D44 removed - now once per switch instead of
once per frame. Viable fallback, not the target.

## Plan for B (implemented 5 December 2026)

1. **Done (4 Dec):** `RootScreens` in `app/navigation/RootScreens.kt` composes a root on its **first
   visit** and keeps it composed for the session, switching by visibility. Deferring composition is
   deliberate: composing three pages on the launch frame would charge startup for pages the user may
   never open. The active slot fills the screen; a hidden slot is measured at
   the same constraints (so composition *and* layout stay warm) but reports a zero-size layout,
   places nothing, and clears its semantics - it cannot be drawn, hit or read by a screen reader.
   `RootScreensTest` (7 tests) pins: every root composed exactly once across switches, hidden roots
   still measured at the full width, only the active root present in the merged semantics tree, and
   the active root filling its slot.
2. **Done (5 Dec):** the three root bodies are local `@Composable` lambdas
   (`allRootContent`, `foldersRootContent`, `exploreRootContent`) passed to
   `RootScreens(activeIndex = activeRootOf(backStack))`. `entry<AllRoute>` renders an empty frame, so
   `NavDisplay` owns child routes only. `root` still drives the dock, first-run overlay,
   `viewerOrigin` and automation `state`; the active root is derived from the layer.
3. **Done:** `selectRoot` keeps the root state (index plus per-root scope), pins All at the bottom,
   reuses a present root by trimming what sits above it, and pushes a new root above the ones already
   there. Back from a root exits; child routes keep using the back stack above the layer.
4. **Done:** `pendingOpening`, `viewerOrigin`, `firstGrid` and `gridTargets` are keyed by the active
   root. `GridViewerReturnTarget` and the existing viewer tests cover the return path.
5. **Done:** automation `root`/`state` report the active root from the layer.

Host coverage for the layer: `RootScreensTest` (7), `RootLayerNavigationTest` (6) and
`RootDockSceneTest` (2), alongside the pre-existing `RootEntryCacheTest`, `LumaNavTransitionTest`,
`RootPageArrivalTest`, dock and viewer return-target tests.

Measured on the Pixel 9 on 5 December (warm dock taps, indexing paused, load 6-7.7): the layer gave
folders 12.5-14.3 % janky / P95 65-133 ms, explore 13.3-15.4 % / 38-40 ms, All 12.5-13.3 % / 69-73
ms and a returning Folders 12.5-21.4 % / 73-109 ms (2-3 slow frames). The pre-layer host in the same
state gave 20-28.6 % / P95 93-129 ms (3-4 slow frames). The layer is a reproducible improvement and
stays installed, but the bar (<= 1 slow frame, P95 <= 35 ms, janky <= 7 %) is **not met**: one
~100-150 ms frame survives. The next step is attributing that frame (a consented method trace or an
emulator-only ablation), not more root-layer work. Full runs, the memory-starved comparison and the
aborted ablation attempt are in the [verification ledger](../development/verification-ledger.md).

## Invariants to keep (tests already pin some of them)

- `RootEntryCacheTest`, `LumaNavTransitionTest`, `RootPageArrivalTest`, the dock tap contract
  (20 tests), and the viewer return-target tests must stay green.
- Back from a root exits the app; back from the viewer lands on the tile it opened from.
- Folders scope (Folders/Collections tab) survives leaving and returning to the root.
- Hidden roots do no work: no paging, no observers firing layout, no semantics, no touches.
- Reduced motion: switching remains instant with no cross-fade.

## Why it waited for a single-owner pass

At measurement time `LumaNavDisplay.kt` carried uncommitted work from parallel agents (viewer origin,
dock, page cache). A navigation-model change there had to be a single-owner, verified pass -
otherwise a half-applied root layer breaks back, deep links, the first-run overlay and the viewer
origin at once, in a tree that cannot be reverted file-by-file without destroying someone else's
work. That pass landed on 5 December 2026; this section is kept as history.
