# Performance audit

Audit date: 9 October 2026. Rules audited against: CLAUDE.md, "Performance rules (non-negotiable)". These rules were written after a prototype rebuilt a whole screen with `innerHTML` every time one progress number changed, which caused visible flicker.

Scope:

- **HTML/JS prototypes:** everything under `design/explorations/**`.
- **Kotlin:** `core/designsystem`, `core/*`, `feature/*`, `app`, `baselineprofile`, `benchmark`.

Kotlin findings were read from the working tree, which other agents were editing at the time. Line numbers are as of the audit.

## Summary

**76 findings**: 2 Critical, 15 High, 24 Medium, 35 Low.

| Area | Critical | High | Medium | Low | Total | Fixed |
|---|---|---|---|---|---|---|
| Prototypes (HTML/JS/CSS) | 2 | 7 | 10 | 13 | 32 | 32 |
| `core/designsystem` | 0 | 5 | 6 | 12 | 23 | 22 (9fd04bf; K-DS-21 Accepted, K-DS-15 partly Accepted); guards in `RecompositionTest` |
| `core/*` data and imaging, `feature/all`, `app`, benchmarks | 0 | 3 | 8 | 10 | 21 | 1 partly (benchmark side of #K-12) |

Severity scale:

| Severity | Meaning |
|---|---|
| Critical | Visible flicker or jank. A whole screen re-renders or recomposes for one value. |
| High | Per-frame or per-tick rebuild, allocation or recomposition on a hot path. Or a measurement gap that hides one. |
| Medium | Unnecessary work that can't be seen yet but scales with library size or event rate. |
| Low | Hygiene. |

Worst five:

1. **Notifications prototype** (`notifications/index.html`, `render()`, about l.340). The 1 Hz progress tick rebuilt the whole phone with `innerHTML` and also rebuilt the families panel. This is the exact bug that led to the rules. It now patches in place: under a MutationObserver, 0 nodes are added or removed per tick, and only 9 text nodes and 27 attributes change in 3.5 s.
2. **Diagnostics prototype** (`diagnostics/app.js`, 40 slot renderers). Every slot replaced its subtree at 0.25 to 4 Hz, and the frame-strip note at 4 Hz. Now `put()` skips identical HTML and patches the rest: 0 to 7 nodes are added per 3 s per tab, against every slot subtree on every tick before.
3. **`LumaProgressRing`, `LumaIndexingStatus` and `LumaPartialNotice`** (`LumaProgress.kt:47-200`, `LumaStates.kt:102-114`). They take `Float` and data-class progress, so every indexing tick recomposes the whole status row and re-allocates the ring stroke. This is the Compose twin of #1.
4. **`LumaDateScrubber`** (`LumaDateScrubber.kt:147-224`). `bubbleText` and `monthLabel` are `String` parameters, so the whole scrubber recomposes on nearly every frame of a 120 Hz scrub. It also allocates a `TextStyle`, a draw-cache lambda and a `Stroke` per frame.
5. **`ThumbnailDiskCache.ensureLoaded`** (`ThumbnailDiskCache.kt:66-81`). It sorts about 25k files by `lastModified()` (one stat per comparison) while holding the cache lock, so every first thumbnail at cold start waits on it.

## Findings

Status values:

| Status | Meaning |
|---|---|
| Fixed `hash` | Committed. |
| Sent | Reported to the owner, not yet confirmed. |
| Accepted | Deliberate, annotated `perf-lint: ok`. |

Owner codes:

| Code | Owner |
|---|---|
| **DS** | Design-system agent |
| **CORE** | Data, imaging and app agent |
| **FR** | First-run agent |
| **SET** | Settings agent |
| **ST/AD** | States and adaptive agent |
| **MO** | Motion agent |
| **PERF** | This audit |

### Prototypes

| ID | Area | File:line | Sev | Problem | Fix | Owner | Status |
|---|---|---|---|---|---|---|---|
| P-1 | notifications | `notifications/index.html` render() l.346-373, renderMeta l.385, renderFams l.401 | Critical | The 1 Hz `setInterval` and every click rebuild the whole phone, the meta panel and the families panel with `innerHTML`. | `LumaPatch.put()`: identical HTML is skipped, otherwise only changed text and attributes are written. | PERF | Fixed 979de4f |
| P-2 | notifications | `notifications/index.html` `.pg .seg i` l.117 | High | The progress fill transitions `width`. | Full-width fill, `translateX(calc(var(--f) - 100%))`, transition on `transform`. The segment clips it, so it looks identical. | PERF | Fixed 979de4f |
| P-3 | notifications | `notifications/index.html` `.pg .tk` l.119 | High | The tracker dot transitions `left`. | A `.tkw` wrapper (`inset: 0`) moves with `translateX(frac%)`, and the dot stays at `left: 0`. | PERF | Fixed 979de4f |
| P-4 | notifications | `notifications/index.html` `.tgl::after` l.30 | Medium | `transition: all` animates the knob's `left`, `top`, `width` and `height`. | Fixed-size knob, moved with `translate() scale()`. | PERF | Fixed 979de4f |
| P-5 | notifications | `.n .tt`, `.n .tx`, `.chip-live` | Medium | Progress text ("248 of 480", "34%") uses proportional figures, so it shifts every second. | `font-variant-numeric: tabular-nums`. | PERF | Fixed 979de4f |
| P-6 | diagnostics | `diagnostics/app.js`, 38 slot renderers (l.74-343), `drawStripTab` | Critical | Each slot replaces its whole subtree with `innerHTML` at 0.25 to 4 Hz. The strip note does so at 4 Hz. | `put(el, html)` from `_lib/patch.js`. | PERF | Fixed 979de4f |
| P-7 | diagnostics | `app.js` place() l.57-58 | Medium | On pointermove the tooltip is rebuilt with `innerHTML`, then `offsetWidth` forces a layout, then it moves with `left`/`top`. | `put()` (no change, no layout) and `transform: translate()`. | PERF | Fixed 979de4f |
| P-8 | diagnostics | `app.js` drawTimeline l.248 | Medium | `void c.offsetWidth` forces a reflow at 4 Hz to restart the glide. | `c.animate([...], {duration: 250})`. | PERF | Fixed 979de4f |
| P-9 | diagnostics | `diagnostics.css` `.hero .big` | Medium | The 1 Hz hero number uses `proportional-nums`. | `tabular-nums`, with the spec updated (diagnostics.md, principle 1). | PERF | Fixed 979de4f |
| P-10 | diagnostics | `app.js` resize listener l.43 | Low | Every resize event runs `refreshAll()`, which re-renders every slot. | Coalesce to one rAF, and make the listener passive. | PERF | Fixed 979de4f |
| P-11 | diagnostics | `diagnostics.css` `.seg .thumb` | Low | The thumb transitions `width`, although tabs are `flex: 1` so the width never changes. | Transition `transform` only. | PERF | Fixed 979de4f |
| P-12 | diagnostics | `diagnostics.css` `.shim` | Low | The shimmer animates `background-position`, which repaints every frame. | A `::before` sweep moved with `transform` (same period and speed). | PERF | Fixed 979de4f |
| P-13 | diagnostics | `app.js` tick l.402 and the `-meta` slots | Low | The clock, ribbon label and meta captions are rewritten every tick even when unchanged. | `text()` writes only on change. | PERF | Fixed 979de4f |
| P-14 | diagnostics | `app.js` version-row shake l.378 | Low | `void ph.offsetWidth` is used as a restart trick. | `ph.animate()` with the same keyframes. | PERF | Fixed 979de4f |
| P-15 | details | `details/index.html` pointermove l.572 | High | `!$('sheetA').innerHTML` serialises the whole sheet's DOM to a string on every pointer move of the drag. | `!firstChild`. | PERF | Fixed 979de4f |
| P-16 | details | `details/index.html` renderA/B/C and render() l.676-748 | High | Every toggle (location strip, revert, reapply, watermark result, provider) rebuilds the whole sheet, the photo and the notes with `innerHTML`. Focus is lost and transitions can't run. | `LumaPatch.patch()`. | PERF | Fixed 979de4f |
| P-17 | details | `details/index.html` layout() l.518 | Medium | `--p` is set on `.phone` every frame, which restyles the whole subtree. | Set `--p` only on its four consumers (photo, annotations, caption card, grab hint). | PERF | Fixed 979de4f |
| P-18 | details | `.sw::after` l.143 | Medium | `transition: all` animates the knob's geometry. | `translate() scale()`. | PERF | Fixed 979de4f |
| P-19 | details | `.snack` l.196 | Low | `transition: all`. | `transform, opacity`. | PERF | Fixed 979de4f |
| P-20 | details | layout() `toggleDetails` | Low | The hint text is written every frame. | `text()` writes only on change. | PERF | Fixed 979de4f |
| P-21 | details | `.expand` l.122 | Low | `grid-template-rows` transition (a layout animation) on tap-to-expand. | Kept: it runs on tap only, never during scroll or drag. In Compose, use `animateContentSize` on the row. | PERF | Accepted |
| P-22 | first-run | `first-run.js` (16 sites), `first-run.css` (1 transition) | High | `innerHTML` in timer and handler paths, and a layout-property transition. | Leaf updates and scaleX. | FR | Fixed 2a63d35 |
| P-23 | first-run | `first-run.js:179`, `498` | Low | Forced-reflow animation restarts. One of them is reached from the setInterval path. | A class re-add two frames later, and `el.animate()`. | FR | Fixed 6cb36eb |
| P-24 | settings | `settings/app.js` (14 sites), `settings/index.html` (7 transitions) | High | Rebuilds in timer and handler paths, and layout transitions. | `setText` leaves, transform-only switches and thumbs, a scaleX meter. | SET | Fixed 0632ffe |
| P-25 | settings | `settings/app.js:464` | Medium | The battery-floor slider forces a reflow on every step while dragging. | `knob.animate()`. | SET | Fixed ef6be01 |
| P-26 | settings | `settings/app.js:325`, `578`, `580` | Low | Guarded one-time builds and pre-write rect reads are flagged by the checker. | Annotated. | SET | Fixed ef6be01 |
| P-27 | states | `states/index.html` setInterval draw() (5 sites), `width`/`left` transitions | High | Simulated progress rebuilt containers on the timer and animated layout. | Leaf `setText` and `setRing`. | ST/AD | Fixed 1edb06a |
| P-28 | states | `states/index.html:596`, `636`, `695`, `774` | Low | One-shot completion swaps through `innerHTML`/`outerHTML` inside timers. | Prebuilt alternatives toggled with `hidden`, and `textContent`. | ST/AD | Fixed 8010109 |
| P-29 | adaptive | `adaptive/index.html:471` (settle timer) | Medium | 160 ms after every pause in a resize drag, the whole app is rebuilt with `innerHTML` even when nothing structural changed. | Re-render only on a signature change, and through `LumaPatch.patch`. | ST/AD | Fixed 8010109 |
| P-30 | motion | `00-candidates.html` (scroll and pointer handlers) | Medium | `style.left`/`top`/`width`/`height` are written in scroll and pointermove handlers. | Transform. | MO | Fixed (owner) |
| P-31 | motion | `c-scrubber.html:220`, `lib/lens.js:188` | Low | Forced-reflow restarts. | `el.animate()`. | MO | Fixed (owner) |
| P-32 | motion | `lib/phone.js:29` | Low | Dock bounds are read inside rAF `place()`. | Cache them per tab change or resize. | MO | Fixed (owner) |

### `core/designsystem`

Paths are relative to `core/designsystem/src/main/kotlin/app/luma/designsystem/`.

Compose compiler report (`-Pluma.composeReports=true`, 9 Oct):

- 121 of 121 restartable composables are skippable. Strong skipping is on with Kotlin 2.4.21.
- 46 classes are stable and 1 is unstable: `LumaDateAttraction`, which is mutable gesture state held in `remember` and never passed as a parameter, so it causes no issue.
- `compose-stability.conf` treats `List`, `Map` and `Set` as stable.

| ID | File:line | Sev | Problem | Fix | Owner | Status |
|---|---|---|---|---|---|---|
| K-DS-1 | `component/LumaDateScrubber.kt:147,152,155-162` | High | `bubbleText: String` and `monthLabel: String?` recompose the whole scrubber on every date change while scrubbing. Each recomposition allocates `caption.copy()`, a new `drawWithCache` lambda (which drops the cache) and a new measure policy. | Take `() -> String` lambdas, read `bubbleText()` in a bubble-only child, measure the month label in `onDrawBehind`, and `remember` the label style. | DS | Fixed 9fd04bf |
| K-DS-2 | `LumaDateScrubber.kt:~208` | High | `Stroke(1.dp.toPx())` is allocated in `onDrawBehind` on every frame. | Hoist it into the `drawWithCache` scope. | DS | Fixed 9fd04bf |
| K-DS-3 | `component/LumaEditorControls.kt:236-243` | High | The straighten readout reads `degrees()` in composition, so it recomposes and allocates a String and a `TextStyle` on every drag frame. | `derivedStateOf` on the value rounded to 0.1°, plus a `titleNumeric` token. | DS | Fixed 9fd04bf |
| K-DS-4 | `LumaEditorControls.kt:495-501` | High | `ValueReadout` recomposes on every slider frame even when the integer is unchanged. | `derivedStateOf { value().roundToInt() }` and a token. | DS | Fixed 9fd04bf |
| K-DS-5 | `component/LumaProgress.kt:47-97,156-200`, `component/LumaStates.kt:102-114` | High | `Float` and data-class progress parameters recompose whole status rows on every tick and re-allocate the ring `Stroke`. | `() -> Float` overloads read in draw. State changes recompose; ticks only redraw. | DS | Fixed 9fd04bf |
| K-DS-6 | `LumaDateScrubber.kt:178-193` | Medium | The static rail and ~120 ticks are redrawn every frame. | Record them into a cached `GraphicsLayer` once per size and ticks, then draw only the thumb per frame. | DS | Fixed 9fd04bf |
| K-DS-7 | `LumaDateScrubber.kt:107` | Medium | The bubble text has no `tnum`, and the right-anchored bubble jitters. | A `controlSmallNumeric` token. | DS | Fixed 9fd04bf |
| K-DS-8 | `LumaProgress.kt:236`, `component/LumaAppBars.kt:105-112,248-256` | Medium | Counts lack `tnum`, and `countLabel: String` recomposes the whole card. | Numeric tokens, and `() -> String` read in a leaf. | DS | Fixed 9fd04bf |
| K-DS-9 | `component/LumaTextFields.kt:71-76,89-97` | Medium | `animateColorAsState` is read in composition, so the whole search field recomposes on each frame of the focus animation. | Read `.value` in `drawBehind`. | DS | Fixed 9fd04bf |
| K-DS-10 | `LumaAppBars.kt:37-61` | Medium | `lumaHeaderLight` creates a new `drawWithCache` per call and re-allocates 3 Brushes. | A `ModifierNodeElement`, or `remember`. | DS | Fixed 9fd04bf |
| K-DS-11 | `LumaChips.kt:70,136`, `LumaCards.kt:330`, `LumaEditorControls.kt:389,479`, `LumaOverlays.kt:471`, `LumaAppBars.kt:251` | Medium | `TextStyle.copy()` runs in item composition. | Precompute typography tokens. | DS | Fixed 9fd04bf |
| K-DS-12 | `LumaProgress.kt:56-66` | Low | The indeterminate ring re-records its arc every frame and keeps running in hidden pages. | Draw a static arc once and set `graphicsLayer { rotationZ }`. | DS | Fixed 9fd04bf |
| K-DS-13 | `component/LumaMediaTile.kt:349-358` | Low | The scrim Brush is keyed by size only, so it goes stale after a theme change. | Also key it on `badgeScrim`. | DS | Fixed 9fd04bf |
| K-DS-14 | `LumaMediaTile.kt:219-236` | Low | An `Animatable` is allocated on reuse, and a stale `justReset` makes the next toggle snap. | `mutableFloatStateOf` driven by `animate()` jobs. | DS | Fixed 9fd04bf |
| K-DS-15 | `LumaMediaTile.kt:161`, `foundation/LumaClickable.kt:28` | Low | `LumaIndication(shape)` is allocated per tile per recomposition. | Prebuilt indications per shape. | DS | Fixed 9fd04bf (tile: remembered indication). `lumaClickable` keeps a per-call `LumaIndication(shape)`: it is equal by shape, so the node is reused; Accepted. |
| K-DS-16 | `LumaMediaTile.kt:266-280` | Low | The image layer is re-recorded on press, hover and focus frames. | Re-record only on input change. | DS | Fixed 9fd04bf |
| K-DS-17 | `LumaMediaTile.kt:463,468-469` | Low | `Stroke` is allocated in `drawBehind`. | `drawWithCache`. | DS | Fixed 9fd04bf |
| K-DS-18 | `LumaEditorControls.kt:129-137` | Low | The `pointerInput` double-tap uses a stale `onValueChange`. | `rememberUpdatedState`. | DS | Fixed 9fd04bf |
| K-DS-19 | `component/LumaOverlays.kt:98,145,165` | Low | `sheetHeight` is snapshot state written during measure, and the fling threshold is in px. | A plain holder, and a threshold in dp. | DS | Fixed 9fd04bf |
| K-DS-20 | `foundation/LumaShimmer.kt:149-154` | Low | The clock subscription is written inside `draw()`. | Subscribe in `onAttach`. | DS | Fixed 9fd04bf |
| K-DS-21 | `foundation/LumaPrimitives.kt:204` | Low | `clip(shape)` on every clickable surface adds a RenderNode. | Drop the clip or make it opt-in. | DS | Accepted: the clip keeps card content (cover images) inside the rounded shape; the RenderNode is the cost of a clipped card. `perf-lint: ok`. |
| K-DS-22 | `catalog/DesignSystemCatalog.kt:147-193,266` | Low | Lazy items have no key or contentType, and the contrast ratio is recomputed on every composition. | Keys and `remember`. | DS | Fixed 9fd04bf |
| K-DS-23 | `foundation/LumaIndication.kt:67-68` | Low | `Pill` and `Circle` are identical instances. | Hygiene. | DS | Fixed 9fd04bf |

### `core/*`, `feature/*`, `app`, benchmarks

| ID | Module, file:line | Sev | Problem | Fix | Owner | Status |
|---|---|---|---|---|---|---|
| K-1 | imageloading, `ThumbnailDiskCache.kt:66-81` | High | The index is built under the lock, with one `lastModified()` stat per sort comparison over ~25k files, at the first lookup. | Stat once per file, build on the writer dispatcher at creation, answer with `isFile` until loaded, delete outside the lock. | CORE | Fixed 79f16c2 |
| K-2 | database, `MediaDao.kt:114-120` | High | `exifCandidates` has no index on `exif_pending`, so it likely does a scan plus a temp B-tree on every sync pass. | `Index("exif_pending","id")` and a plan assertion. | CORE | Fixed 1ab0168 (index + plan test) |
| K-12 | benchmark, baselineprofile, app | High | Benchmarks scroll an unseeded grid, and the profile generator silently skipped the grid. | The generator uses `checkNotNull` and launches with a 3k seed. The scroll benchmark seeds 30k once per run via the `luma.seedSynthetic` extra (CORE added it in debug and benchmark builds), waits for the grid to fill, and records Grid, Thumb and Timeline `TraceSectionMetric`s. Still open (CORE): microbenchmarks for `LaneScheduler`, `ByteLruCache` and `TimelineLayout`. | PERF, CORE | Fixed a969645 and this commit; microbenchmarks open. 26 Nov 2026: the generator now also records the measured warm-root journey (All → Folders → Explore twice) and waits on `viewer_root`/`viewer_close` instead of English copy; regeneration on a quiet device is pending |
| K-3 | database, `MediaDao.kt:103-109,134-140` | Medium | `keysPage` and `dayStampPage` probably sort on every page. | `Index("source_id")`. | CORE | Fixed 1ab0168 (index + plan test) |
| K-4 | database, `CatalogTriggers.kt:53-60` | Medium | The bucket triggers fire on every Room `@Update`, including revision-only rows. | `WHEN` guards on the changed columns. | CORE | Fixed 1ab0168 |
| K-5 | data and media, `SourceSyncer.kt:119-126`, `MediaStoreVolumeAdapter.kt:79-97` | Medium | Every pass pulls all ~100k `_ID`s across binder only to compare a count. | `presentCount()` first. | CORE | Fixed b986a6e, 1ab0168 |
| K-6 | feature/all, `AllViewModel.kt:150` | Medium | `collectLatest { delay() }` is a debounce, so the grid starves during discovery. | `conflate()` then `delay`, a throttle that runs at most 4 times a second. | CORE | Fixed e8a8e28 (StateFlow collect + delay: throttle-latest) |
| K-7 | data, `CatalogRepositories.kt:79-96` | Medium | `Timeline.mapBlock` runs on Main during scroll and double-allocates rows. | `withContext(default)`, mapping straight into the lean type. | CORE | Partly fixed 1ab0168 (mapping off Main via Default dispatcher; Room row to item copy remains) |
| K-9 | media, `MediaChangeObserver.kt:42` | Medium | The ContentObserver runs on the main looper, so bulk changes flood Main. | `ContentObserver(null)` or a HandlerThread. | CORE | Fixed b986a6e |
| K-10 | common and app, `Tracing.kt:19-27` | Medium | `LumaTrace.install` is never called, so every `traceSection` is a no-op. | Install an androidx.tracing-backed tracer in `onCreate`. | CORE | Fixed b363bf2, 3dbb61f |
| K-11 | app and imageloading | Medium | `onTrimMemory` never reaches the thumbnail pipeline. | `ComponentCallbacks2` that forwards only if the lazy pipeline exists. | CORE | Fixed 3dbb61f |
| K-8 | data, `SourceSyncer.kt:240-271` | Low | The EXIF backfill restarts from id 0 every pass. | An `EXISTS` early exit or a high-water mark. | CORE | Fixed 1ab0168 (EXISTS early exit) |
| K-13 | imageloading, `ThumbnailDecoder.kt:221,232-243` | Low | Synthetic thumbnails share one synchronized Paint and allocate 3 Shaders per tile, which skews the fixture benchmarks. | `ThreadLocal<Paint>`. | CORE | Fixed 79f16c2 |
| K-14 | imageloading, `ByteLruCache.kt:11` | Low | `(V) -> Long` boxes on every put and evict. | A `fun interface Sizer`. | CORE | Fixed 79f16c2 |
| K-15 | imageloading, `ThumbnailDecoder.kt:175,194` | Low | The `HashMap<Int, ArrayDeque>` pool boxes its keys. | `MutableIntObjectMap`. | CORE | Fixed 79f16c2 (SparseArray) |
| K-16 | imageloading, `compose/Thumbnails.kt:160-164` | Low | Each bind allocates a key, a request and a Work. | Cache the key in the node. | CORE | Fixed 79f16c2 |
| K-17 | imageloading, `ThumbnailDecoder.kt:135-141` | Low | Disk encodes copy the bytes twice. | Compress straight into the `.tmp` stream. | CORE | Fixed 79f16c2 |
| K-18 | model, `Timeline.kt:124` | Low | The public `IntArray` breaks the immutability contract. | Accessor functions or an `IntList`. | CORE | Fixed b363bf2 (monthCount/monthStart) |
| K-19 | data and imageloading | Low | `LibraryStatus`, `CatalogVersion`, `TimelineAnchor`, `TimelineBlock`, `ThumbnailPipeline` and `ThumbnailPainter` are in no stability config. | Add them to `compose-stability.conf`, and read `status` in leaves, not whole. | CORE | Accepted: status is read only inside derivedStateOf/leaf scopes; pipeline and painter live in @Stable CellActions/remember, never as skippable params (AllScreenTest asserts one-cell recomposition) |
| K-20 | feature/all, `AllNavigation.kt:39` | Low | The lazy key is the index, and there is no contentType. | Key headers by day and cells by media id, with contentType. | CORE | Fixed e8a8e28 (snapshot-stable ordinal and day keys, contentType; see TimelineGrid KDoc for why not media ids) |
| K-21 | feature/all, `DateLabels.kt:55` | Low | `year()` allocates on every call. | Cache it like `month()`. | CORE | Fixed e8a8e28 (removed) |
| K-22 | imageloading, `ByteLruCache.kt:41-51` | Medium | `get` took the same lock as decode inserts and eviction, so a cell attach/peek on Main could wait behind a decoder's order bookkeeping and trim. | `tryLock` for the exact LRU read; on contention answer from a lock-free `ConcurrentHashMap` value index. Puts/removes/trims update both inside one critical section; a concurrent put/get test guards it. | CORE | Fixed 25 Nov 2026 |
| K-23 | designsystem, `LumaTheme.kt:146-171` | Low | `rememberSystemReducedMotion` read `Settings.Global` through the ContentResolver during composition, on every theme (and every preview) entry. | Seed from `ValueAnimator.areAnimatorsEnabled()` (cached static) and keep the `ContentObserver` for real setting changes. | DS | Fixed 25 Nov 2026 |
| K-25 | core/data, `CatalogPeopleRepository.kt:844-960` | High | A delivery's write transaction ended with a catalog-wide duplicate scan (every person, constraint, face and visible face), holding the single writer past Room's 10 s acquire timeout; Room's invalidation-refresh coroutine then threw and killed the process (three tombstones, 25 Nov). The regroup snapshot also took the writer for three reads. | Duplicate scan runs after the commit, still under the ingest mutex; the snapshot uses `withReadTransaction`. | CORE | Fixed 26 Nov 2026 |
| K-24 | core/ml, `IndexingForegroundService.kt:86-110` | Low | Every changed indexing notice built and posted its notification on `Dispatchers.Main.immediate` (resource lookup, `NumberFormat`, `PendingIntent`, permission check and `notify`), on the looper that is finishing the app's last visible frames. | Resolve and post inside `withContext(Dispatchers.Default)`; the collector awaits, so posts stay ordered and the newest notice always wins. | CORE | Fixed 25 Nov 2026 |

Done right, worth keeping:

- **Design system:**
  - `LumaMediaTile` is one node with packed badges, cached paths and draw-only selection.
  - The indication is an `IndicationNodeFactory` node.
  - The shimmer uses one shared clock that stops when idle.
  - Sheet, snackbar and dialog read progress in placement or `graphicsLayer`.
- **Data:**
  - Every DAO method is suspend or Flow, on an IO query context, with keyset SQL and plan tests.
  - Startup is lazy, and StrictMode and JankStats are debug-only.
  - Thumbnail admission is lane-based, bitmaps are HARDWARE, and painters invalidate draw only.
  - Selection is read per cell.

## Keeping it from regressing

### Prototypes

Run this before committing any prototype:

```
node tools/perf-lint/check_prototypes.mjs [dir] [--strict] [--quiet]
```

It has no dependencies and exits 1 on errors.

What it flags:

- `innerHTML`, `outerHTML` or `insertAdjacentHTML` reachable through the call graph from `setInterval`, `setTimeout`, `requestAnimationFrame`, observers or high-frequency events. These are errors. The same in a click or key handler is a warning.
- Layout properties in transitions and keyframes.
- `style.width`, `left` and similar written in timers or frames.
- Layout reads in frames and high-rate handlers.
- `void el.offsetWidth` restarts.
- `setInterval` faster than 100 ms.
- Non-passive scroll and touch listeners.
- DOM growth on a timer with no visible cap.

To accept a deliberate exception, put `/* perf-lint: ok <why> */` on the line. To update a container, use `design/explorations/_lib/patch.js`:

| Function | What it does |
|---|---|
| `patch(el, html)` | Morphs the container to the new HTML, keyed by `data-key`, `data-k` or `id`. |
| `put(el, html)` | Same, but skips the work when the HTML is unchanged. |
| `text(el, s)` | Writes `textContent` only when it changes. |

Result at the end of the audit: **0 errors in 42 files**. Motion is now at 0 errors and 0 warnings (13 files). P-31 and P-32 are fixed, and the boot, resize and drag-start reads carry `perf-lint: ok` notes. A runtime MutationObserver replay of every motion demo confirms the per-frame writes are transform and opacity only. The one exception is the corner radius of a single shared-element layer, the equivalent of a draw-phase `graphicsLayer` shape (see `docs/design/motion.md` section 7.4).

### Compose

The [performance gates](../development/performance-gates.md) describe the native lint checks and behavioral tests enforced today. The remaining proposals below are candidates for measured hot paths.

Four layers, cheapest first:

1. **Static checks in CI.**
   - Add Slack's `com.slack.lint.compose:compose-lint-checks`, which flags unstable parameters, Modifier ordering and `remember` misuse.
   - Evaluate these additional custom lint rules for measured hot paths:
     - (a) `Stroke(`, `Path(`, `Paint(`, `Brush.*Gradient(` or `TextStyle.copy(` inside a `drawBehind`, `onDrawBehind`, `drawWithContent` or `Canvas` lambda, or in a composable body. Allowed only inside `drawWithCache {}` (outside its `onDraw*`) or `remember {}`.
     - (b) `Modifier.offset(x.dp)`, `.alpha(state)`, `.padding(state)` or `.size(state)` fed by an `animate*AsState` or `Animatable` value. Use `offset {}` or `graphicsLayer {}`.
2. **Compose compiler reports gate.** CI builds `-Pluma.composeReports=true` and runs a script over `build/compose-reports/*-composables.txt`. It fails on any `restartable` composable that is not `skippable` in `core/designsystem` or `feature/*`, and on any new `unstable class` used as a parameter. Baseline today: 121 of 121 skippable, 1 unstable class, which is internal.
3. **Recomposition-count tests** (Compose ui-test, JVM, Robolectric). Add a test-only `RecompositionCounter` (`SideEffect { count++ }`, wrapped around the composable under test and around its leaf). For each hot component, drive the moving input N times inside `composeRule.runOnIdle` and assert the counts:
   - `LumaDateScrubber`: 120 thumb moves and 10 label changes → outer at most 1, bubble leaf at most 10. Guards K-DS-1.
   - `LumaProgressRing`, `LumaIndexingStatus` and `LumaLinearProgress`: 100 progress steps → row at most 1, draw-only invalidation. Guards K-DS-5.
   - `ValueReadout` and the straighten readout: 120 drag frames across 3 integer values → text at most 3. Guards K-DS-3 and K-DS-4.
   - `LumaSearchField` focus animation: field at most 2. Guards K-DS-9.
   - Grid cell selection toggle: only the toggled cells recompose.

   Put these next to the existing designsystem tests, so a regression fails `./gradlew test`.
4. **Macrobenchmark on a device.** `AllGridBenchmarks.scrollAllGrid` reports `FrameTimingMetric` (p50, p95 and p99 frame overrun) plus `TraceSectionMetric` for `Grid.bindThumbnail`, `Thumb.loadThumbnail` and `Timeline.mapBlock`. It needs K-10 (the tracer install) and the seeded fixture library from K-12 to be meaningful. Compare against the release gates in `docs/spec.md`, never against averages.
