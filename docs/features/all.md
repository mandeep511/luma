# feature/all: the All timeline

Current status: [project state](../project-state.md), [verification ledger](../development/verification-ledger.md) and [roadmap](../roadmap.md) govern implementation and qualification. Dated integration notes below preserve historical scope.

The interaction study behind the 25 November date instrument is [Google Photos 8.0.0: the date
instrument](../research/competitive/google-photos-ui-re-2026-11-25.md).

## 1. What it does

All shows every photo and video Gallery can access in one stable, date-sectioned grid (mocks 01/02):

- day headers, square `LumaMediaTile` cells;
- pinch density with a live "per row" readout;
- a date rail that rests as a quiet mark, then becomes a de-clicked instrument with a
  speed-adaptive label;
- a floating day pill that takes over when the real header scrolls away;
- long-press and drag selection;
- permission, limited-access, discovering and empty states;
- position restore across process death.

## 2. Entry points

| Symbol | File | Role |
|---|---|---|
| `AllRoute`, `AllScreen(onOpenMedia, dock, debugTools, onOpenRecentlyDeleted)` | `AllNavigation.kt` | Nav 3 key and screen. `:app` passes the root dock, debug tools and the Recently deleted route. |
| `AllViewModel` | `AllViewModel.kt` | Snapshots the catalog, relayouts, stages new items, sort, share URIs, and runs the shared photo-action runner for trash, Locked moves and Locked delete. |
| `AllMessage`, `CollectAllMessages`, `AllConsentEffect` | `AllTrash.kt` | Snackbar copy (from `core:designsystem`'s photo-action strings), Undo forwarding and the one system-dialog effect. The write itself is `core:data`'s `PhotoActionRunner`, shared with the viewer. |
| `GridController` | `AllViewModel.kt` | What the VM needs from the grid (anchor, at-top, scroll). Registered only while composed. |
| `AllFirstGrid`, `AllFirstGridState` | `AllFirstGrid.kt` | The app bridge: the first-run warm-up probe (`bounds`, `thumbnail`, counters), and the viewer flight's `boundsOf(id)`, `ensureVisible(id)`, `setHidden(id)`/`isHidden(id)`. |
| `TimelineWindow` | `TimelineWindow.kt` | Resident media blocks over a `TimelineLayout`. |
| `TimelineGrid`, `PrefetchEffect`, `GridProbe` | `TimelineGrid.kt` | Renderer, prefetch, test probe. |
| `DateRail`, `DateRailMath` | `DateRail.kt`, `DateRailMath.kt` | Rail wiring, rest mark and gesture, detent level/label/settle math, a11y actions. |
| `lumaGridGestures`, `lumaGridIndexAt`, `LumaGridDragSelection` | `core/designsystem/.../gesture/LumaGridGestures.kt` | The one long-press drag-select (slop-gated) and pinch owner, shared with Folders, People and Trash, in the Initial pass. |
| `SelectionState` | `SelectionState.kt` | Id-based selection with inverted select-all, `sticky` mode for the viewer round trip, day holds ("the day closes"), saveable. |
| `DayHold`, `DaySweep`, `heldDaySpans` | `DayPivot.kt` | The day-as-a-batch-unit scope: one day's ids plus the ordinal span they came from, and the one shared 160 ms sweep a whole day joins or leaves on. |
| `ViewerReturnRequest`, `viewerReturnOrdinal` | `ViewerReturn.kt` | The continuity/jump request (`revealAlways` for Details > Show in All) and the pure "should the grid move, and where" rule. |
| `LumaTileExpandButton` | `core/designsystem/.../component/LumaTileExpand.kt` | The in-selection expand affordance (bottom-end) on every tile, subdued when unselected; shared with Folders, People and Search. |
| `ViewOptionsSheet`, `DatePickerSheet` | `AllSheets.kt` | Density/sort sheet and month picker. |
| `AllTitle`, `PermissionPanel`, `FloatingDatePill`, `DensityReadout`… | `AllStates.kt` | Title and state panels, the header-replacing date pill, the live pinch readout. |
| `DateLabels` | `DateLabels.kt` | Cached, localized day, month and year strings. |

Data comes from `core/data` (`TimelineRepository`, `LibrarySync`, `MediaRepository`, `TrashRepository`). Pixels come from `core/imageloading`.

## 3. How it works

```
date_buckets ──layout(sort)──► TimelineLayout (IntArrays: days, counts, header positions)
                                  │ itemCount, isHeader(i), mediaOrdinalAt(i), monthStart(m)
media rows ──block(start,256)──► TimelineWindow slots[ordinal/256]  (snapshot state per block)
                                  │ item(ordinal) in a cell → loads its block on demand
LazyVerticalGrid: [title] [header d0][cells d0…][header d1]…   (grid index = 1 + layout index)
```

- **Layout first, rows later.** The grid knows its exact count and every header from the buckets before any row loads. Unloaded cells draw the tile placeholder.
- **Blocks.** Each block holds 256 ordinals and is loaded by keyset when the previous block is resident, or by day seek for far jumps. At most 24 are resident; the block accessed longest ago is evicted. A block that disagrees with the layout sets `stale`, and the VM re-snapshots.
- **Relayout** (`AllViewModel.publish`):
  1. capture the anchor (media id, day, sort key, pixel offset);
  2. build a new layout;
  3. `ordinalOf(anchor)`;
  4. `window.replace` pre-loads the blocks around the anchor, then swaps layout and blocks in one snapshot;
  5. `requestScrollToItem` lands in the same frame.
- **Catalog changes.** Mutations relayout immediately. Inserts only relayout when the user is at the top; otherwise they wait behind "New items". Snapshot queries filter `id <= snapshotSeq`. Version updates are throttled to about 4 Hz.
- **Keys.** Media ordinals for cells, `HEADER_KEY_BASE + day` for headers, `contentType` TITLE/HEADER/MEDIA.
- **Viewer hole.** Each cell derives its own hidden flag from the shared media id. Opening or
  landing recomposes only that source cell to invalidate its draw node, preserving the other
  visible cells. `AllScreenTest.viewerHoleRecomposesOnlyTheSourcePhoto` counts both edges.
- **Pinch** (`AllGestureHandler`). Densities are `DENSITIES = 3, 4, 5, 7` (`GridDensity.kt`).
  - The grid layer scales live around the centroid.
  - At ×1.22 (or ÷1.22) the next column count commits. The item under the fingers is re-anchored with `requestScrollToItem(index, -newTop)`, and the layer scale divides by the size ratio, so the zoom stays continuous.
  - On release the layer eases back to 1.
  - The committed count is written to `appearance.grid_columns`, the same key Settings → Appearance edits; `AllViewModel.columns` adopts a change made there. The grid waits for the store to load (`densityLoaded`) so it never lays out at the default and reflows.
- **Rail.** The scale is photo count: fraction = grid index / last index.
  - Month ticks are header fractions; year starts are major. A month tick closer than 24dp to the
    previous tick is omitted rather than smeared into a comb. Year landmarks are drawn as small
    surface pills with collision culling (the Google `DateScrubberView` grammar), so the rail reads
    as a labeled index instead of a ruler. The stride grows if a library has more years than fit.
    A label is also faded by its distance from the thumb (full within ~5% of the rail, gone beyond
    ~23%), so the years around the current place lead and distant ones do not read as permanent
    chrome.
  - **At rest it is a mark.** A 2dp pill with a 1dp canvas edge sits at the current place in the
    library, using the same two-tone grammar as the list scroll thumb. It is ink, not a control:
    the 48dp finger strip exists only while the rail is really up, so it never eats a photo's tap.
    A scroll brings the full rail, ticks and thumb in; 1.5s after motion stops it fades back to the
    mark. Reduced motion snaps the fade and keeps the mark.
  - **De-clicked detents.** The content follows `LumaDetentWarp`: it lingers at a year or month
    boundary while the finger keeps moving, then catches up. The finest level whose neighbours are
    at least 16dp apart under the finger wins (months in a small library, years in a large one);
    detent strength fades out between 80 and 240dp/s, so a fast scrub is never slowed. The thumb is
    drawn at the finger; only the content is warped.
  - **Release** settles with `animateScrollToItem` only when the detent was on (>0.5), the finger is
    inside half its window and the content is within 1.5 rows. Otherwise the library stays where
    the finger left it.
  - **Label.** The bubble says the year above 700dp/s, the month above 150dp/s and the day below
    (`RailLabelLevel`). The level changes only when the smoothed speed crosses a threshold, so no
    recomposition per frame. Haptics fire on real boundary crossings: a year always, a month only
    below 400dp/s, never per row.
  - A cancelled gesture restores the previous viewport. A drag of 120 items or more offers "Back to
    where you were". A tap on the mark (or a no-move press on the visible rail) opens the date
    picker. The rail's semantics live on its own 48dp node, never the width of the grid; the
    full-size drawing layer carries no semantics at all (D40, guarded by
    `AllScreenTest.noWideSilentSemanticsNodeCoversThePhotoGrid`).
- **Floating day pill.** Once the real day header has scrolled off (first visible item is media, or a
  header dragged past 28dp), a sand pill at the top centre says the full day and opens the date
  picker. It stays while the header is gone instead of fading after scroll, and yields to the "New
  items" pill and to an active pinch. The date text is a derived state at day granularity, so
  scrolling does not recompose it per row.
- **Density readout.** A pinch names the stop it is on ("4 per row") in a leaf pill over the grid,
  with one `Detent` tick per committed stop. `PinchState.previewColumns` changes only on commit;
  the readout is not chrome and is absent when the fingers are.
- **Selection.** Long press (Initial pass, consumed only once recognized) starts it, selecting exactly the pressed photo. Extending the range — and the 72dp edge auto-scroll that moves content under the finger — waits for a real drag past touch slop, so a still press can never sweep the row and the row below. Dragging applies a range relative to the press, and leaving the range restores each cell's prior state. Selection is by stable `MediaId`; select-all is stored inverted (all minus exclusions), so the count covers the whole snapshot including unloaded blocks. The top bar says “Select” and owns Select all / Deselect all and the close control; the **live count and the actions live in `SelectionActionSheet`** at the bottom (see [create.md](create.md)). That sheet is a non-modal card: Create, Open (one photo), Share, Add to collection, Move to Locked and Trash in a horizontally scrolling rail, with Create's Collection/Collage tray opening in place. The order photos were picked is kept (`SelectionState.explicitIds`), so a collage and a share receipt read in the owner's order. Tapping a selected tile toggles it off; a selection that reaches zero exits unless it is `sticky`.
- **The day is a batch unit (the header pivot).** A day header is a handle for its own day. From a
  cold grid, a **long press** on the header opens selection mode (`SelectionState.begin()`, so Back
  and the close control are live while ids resolve) and takes the day; while selecting, a tap does
  the same. It resolves that day's ids against the layout the header was under
  (`AllViewModel.dayIdsNow` from the resident window, else `dayIds` in bounded pages off Main), adds
  them in **one** `SelectionState.hold(DayHold)` call, and starts the day's single sweep. A second
  press calls `releaseHold`, which removes exactly those ids.
  The header then reads `24 · 24 Aug` with tabular figures and a bronze rule in place of the
  hairline; the selection bar's count becomes a sentence with a scope (`24 photos · one day`, and
  `All 1 204` for inverted select-all). While a day is held the date rail appears as a read-only
  instrument and marks that day's interval on its photo-count scale. Leaving selection mode restores
  the plain date. Nothing outside the tapped day is ever touched, and select-all semantics are
  unchanged (it still clears holds). See [the day pivot](#16-november-2026--the-day-pivot) below.
- **Expand into the viewer (`onOpenMediaInSelection`).** Two entry points share one contract. Every tile in the grid carries a quiet on-media expand disc at its bottom-end while selection is active — the chosen photos at full strength, the rest subdued — so any photo can be read without dropping the selection. It is a 26dp disc with a 48dp target in cells at least 96dp wide, and a 24dp disc with a 36dp target in denser cells. Independently of density, the selection bar leads with a full-size **Open** action (`LumaIcons.FitScreen`) whenever exactly one photo is selected (and never on picker tasks). Either path marks the selection `sticky` and opens `ViewerRoute(selecting = true)`, which shows a persistent Select / Deselect pill. Back from the viewer returns to this same selection — count, select-all and tap-to-toggle intact, even with nothing selected — and the next Back or the cross leaves selection mode. The selection itself is hoisted to `:app` (`AllScreen(selection = …)`) so the viewer overlay can read and toggle it without features depending on each other, and it is saveable across process death.
- **Return to the photo last read (`viewerReturn`).** `:app` records the viewer's settled photo per entry (`onCurrentChanged`) and hands it back only when the close animation starts (`onCloseStarted`), so the grid is positioned once, while the viewer's fade still covers it. `AllViewModel.revealOnReturn` resolves the id through the current `TimelineLayout` — one indexed row read for its day/sort key, then its rank inside that day (`TimelineRepository.ordinalOf`) — and calls `requestScrollToItem` once. The offset is `viewerReturnScrollOffset(statusBar, one gutter)`: the settled row's top is one gutter below the status bar and the previous row ends exactly at the bar edge, so no clipped sliver leaks below it (14 November 2026). The viewer only flies when the tile is already at that resting line (or is the opened photo); otherwise it fades and this path scrolls under the fade, so a fast swipe-and-close is deterministic. Nothing scrolls on a swipe, nothing composes the hidden grid per page, and no catalog scan happens. If the id is gone (trashed or deleted elsewhere) the grid stays put rather than jumping to the top; if it is the photo the viewer opened at, no scroll is needed. The shared-element flight now uses the same id: `:app` passes a `ViewerReturnTarget` over this bridge, so the close lands in the tile (see below).
- **Show in All (`revealAlways`, 25 November 2026).** Details > When is a deliberate jump, not a close: the viewer may sit over a folder, person or search result, so `:app` trims to the All root and sends a `ViewerReturnRequest` with `revealAlways = true`. All waits out Loading/Discovering instead of dropping the request, resolves the id, and verifies the ordinal really holds that media before moving (a one-row block read) — `ordinalOf` otherwise falls back to a neighbour, which would land on a stranger. The landed tile wears a 2dp accent `RevealHalo` for about a second (one cell composes it, read in `graphicsLayer`), and the floating day pill names the section. A hidden, deleted, permission-blocked or absent target shows `all_reveal_missing`; it never jumps to index 0. Full contract and edges: [Show in All](#25-november-2026--show-in-all).
- **Grid-follow while the viewer is open (`followSettled`).** The same machinery runs once per
  *settled* viewer page, not at close: `ViewerFlight.onSettle` → `AllFirstGrid.ensureVisible` →
  `AllViewModel.followSettled` — one id→ordinal read and one `requestScrollToItem` at the same
  status-bar + one-gutter reveal offset the close lands on — behind an opaque viewer. It exists so
  the close flight's `boundsOf(id)` has a tile that is really laid out **at its final resting rect**;
  a close from a tile that is not at that line fades and scrolls instead of flying, so the target is
  never stale. A newer settle cancels the previous request and the
  close cancels whatever is still resolving. Nothing runs per drag frame, per recomposition, or for
  the photo the viewer opened at (already on screen).
- **The shared-element hole (`setHidden`).** `AllFirstGridState` holds the one media id whose tile
  draws as a hole (no image, badges or ring) while its photo is in flight. It is read in the tile's
  own `draw` (`LumaMediaTile.hidden`), so hiding or showing it invalidates draw and never recomposes
  the grid or rebinds a cell. `boundsOf(id)` scans only the composed cells and only cache hits, and
  returns null unless the item is loaded and at least half of its tile is inside the grid viewport —
  an honest "no tile", never a guess. A half-clipped tile still flies, because the window clips it
  exactly as the grid does.
- **Trash.** The selection bar's Trash asks first ("Move N items to Trash?") and then calls `AllViewModel.trashSelection(SelectionSnapshot)`. The ViewModel resolves the snapshot against the exact timeline layout: explicit ids directly, or a bounded 1,000-row keyset walk for an inverted select-all. `core:data`'s `PhotoActionRunner` calls the existing `TrashRepository`; MediaStore sources raise the system consent dialog through `AllConsentEffect`, everything else completes immediately. Nothing is permanently deleted here - the result carries the repository's `UndoToken`. On success the timeline re-snapshots at the current anchor (so rows leave without a jump) and a snackbar says "N items moved to Trash" with **Undo**; Undo restores the same token and re-snapshots. A declined dialog or a failure never claims success; failures use the same plain-language `LumaError` copy as Folders. A failed vault move is the one move-specific line, `AllMessage.MoveFailed` — “Couldn't move this photo.” or “Not enough space to move this photo.” — because `PhotoActionRunner` catches a thrown or starved writer and names it instead of letting it escape. The same runner and the same words are used by the viewer's More sheet, so the two surfaces cannot drift.
- **Recently deleted entry.** View options offers "Recently deleted" in the places group above the display settings, which pushes `RecentlyDeletedRoute` above the All entry. The back stack keeps All's scroll, sort and anchor, so Back returns to exactly the same place. The screen itself (restore, Delete forever, Empty, expiry groups, empty state, consent) lives in `:feature:folders`; All does not duplicate it.
- **Restore.** `ScreenMemory`'s saver computes the anchor at save time. `onScreenStart` lands on it after the first layout. In-process returns use the saveable `LazyGridState`.
- **Chrome and insets.** `AllScreen` composes `LumaRootScaffold`, which owns the root dock, its clearance and the window insets. The grid pads with `LumaRootInsets.contentPadding(OUTER_INSET)`; the date rail and Return pill use `LumaRootInsets.contentBottom`. The root bar is the grid's title item (it scrolls); it carries the real count and View options, never the word "All" — the dock already names the page. The picker's bar is a Column sibling above the grid, while the selection bar floats over the grid without changing its viewport or scroll offset (see 25 November below), and `dockVisible = false` in both modes. All never reads `dock.contentClearance` or applies status-bar padding itself. Since 14 November 2026 the scaffold also hosts the All/Folders/Explore swipe (`paging?.swipe(…)`, gated by `RootPageGesture`) and the active-tab reselect (`reselectToken` → `animateScrollToItem(0)`), both suppressed by a sheet, dialog, picker task or batch selection. See [interaction polish](../development/interaction-polish-2026-11-14.md).
- **Arrival (26 November 2026).** All deliberately has no page entrance: it is the anchor you return to, the dock pill is that travel, and the grid is simply there. Folders and Explore use the shared `Modifier.lumaPageArrival()` (opacity only: the final 8% over 160 ms, draw-phase; the page never translates, so the title, tabs and their selection rule stay put; reduced motion uses the short fade) because they are spaces you enter and their content can load or replace.

## 4. Decisions and why

| Decision | Why |
|---|---|
| Custom window, not Paging 3 | Paging's placeholders and `insertSeparators` shift positions as pages land. Headers are known up front from buckets, so nothing moves. |
| Keys by ordinal and day, not media id | Ids are unknown until a block lands. Id keys would flip from placeholder to id and dispose and recompose every cell. A snapshot never shifts items, and relayouts reposition by anchor. |
| Photo-count rail scale | Monotonic, no blank travel for empty years; month ticks show calendar context (spec). |
| Rows ordered by `(day, key, id)` | Row order is identical to bucket order by construction, even across time-zone changes. |
| Gestures in the Initial pass | A tap still reaches the tile and a drag still scrolls; a recognized long press or pinch consumes, so no stray click or scroll. |
| Drag-select starts only past touch slop | The press alone selects one tile. Auto-scroll moving content under a still finger was selecting the rest of the row and the row below (reported). |
| Expand affordance on every photo while selecting | Selection is a mode, not one disc. Chosen tiles use the full 48dp target; unselected tiles keep the same target but a subdued disc, so any photo can be opened without leaving the mode. Denser cells use a 36dp target and a 24dp disc so the affordance never disappears. The selection bar's **Open** action remains the full-size path at every density. |
| Selection hoisted to `:app` | The viewer overlay reads and toggles the same selection while features stay independent; saveable with the back stack. |
| Return scroll once, at close, never per swipe | Swiping is reading, not grid navigation; moving the hidden grid per settle would recompose it and could fight the pager. The close hook runs while the viewer still covers the grid, so the user never sees the reposition. The id is resolved through the layout (two indexed reads), not by scanning. Rejected: a per-swipe `ensureVisible`, and jumping to index 0 when the photo is gone. |
| Follow the settled tile once, for the close flight | The shared-element flight needs the tile laid out at close time; one scroll per settle, behind an opaque viewer, is invisible and cheaper than resolving bounds at close (which may not be laid out yet). Rejected: scrolling on every drag frame, or composing the covered grid per page. |
| Bounds only for a tile that is really there | A close flight into a guessed or clipped rect is a jump; returning null makes the viewer fade, which is the honest fallback when a photo was trashed or the follow has not landed. Rejected: index arithmetic or a cached rect from tap time. |
| The hole is draw-only and by media id | The grid never recomposes or rebinds for a flight: `LumaMediaTile.hidden` is read in draw, and the id is the identity the host already has. Rejected: an ordinal-keyed hole (stale after a relayout) or a per-cell alpha state. |
| Open leads the selection bar only at exactly one selected photo | Reading while selecting is a single-photo task; batch selection has no single "current" photo to open. It reuses the tile path's contract (sticky + `selecting = true`) instead of a second viewer mode. Rejected: a density-aware overlay affordance, which would eat the tile's toggle. |
| Densities 3/4/5/7 | One value set, owned by `DENSITIES` (`GridDensity.kt`) and persisted in `appearance.grid_columns`; pinch, the View sheet and Settings → Appearance all read and write it (`GridDensityTest` asserts the registry offers exactly this set). Rejected: Settings' old 2/3/4/5 set, which the grid could not name and never read. |
| Trash uses the shared `TrashRepository` | One real recycle bin for All, Folders and the Viewer; no card can drift from the others. Rejected: a second All-only trash table or immediate permanent delete. |
| One action provider for grid and viewer | `core:model`'s `PhotoActions` decides availability, `core:data`'s `PhotoActionRunner` performs the write and `core:designsystem` owns the words. The batch bar cannot offer a different delete or a different Locked rule from the viewer. Rejected: a second menu serializer per surface. |
| Confirmation before trash | The action removes items from the library; one explicit step keeps a mis-tap reversible and the copy states the 30-day window. Rejected: silent long-press delete. |
| Resolve select-all against the snapshot | Inverted selection is free to store but an action needs concrete ids; a 1,000-row keyset walk is bounded and truthful without loading the library on Main. Rejected: materializing every id in `SelectionState` or disabling select-all. |
| A day hold stores ids, not an ordinal range | Membership must stay in one place: `ids` is the selection, and a hold only remembers which ids it put there plus the ordinal span they came from (for the sweep and the rail mark). An ordinal-range selection would need a second answer to `isSelected` and a second count. Rejected: a range-based day scope. |
| The day handle is unavailable under select-all | With everything already selected, a day tap would have to *exclude* a range; the inverted model cannot address that day exactly without loading ids the user never asked for. The header stays a plain label there rather than becoming a control that lies. Rejected: resolving the day during select-all. |
| A held day is swept on one shared clock | The day must arrive as one motion, not 24 springs. `DaySweep` owns a single 160 ms progress (`LumaDurations.SELECTION`); each changed cell derives its own 0..1 slice in draw and only cells whose answer changed take part. No per-item effects, no layout animation, no list restructure. Rejected: per-cell `LaunchedEffect` delays. |
| Dropping a day sweeps upward | Taking it gathers downward from its date; dropping it returns toward the date in the mirror. The ids leave at the same instant either way; the direction is the only difference. |
| Re-snapshot after trash/undo instead of a local list | All's layout is the catalog's source of truth; a local removal would disagree with `date_buckets` and the next block query. Rejected: splicing rows out of `TimelineWindow`. |

## 5. Performance contracts (CLAUDE.md rules)

- One composition per cell binding: `remember { CellBinding }` (painter plus click lambda). Nothing allocates per recomposition or per frame.
- Pixels arriving never recompose: painter state is read in draw.
- A selection toggle recomposes only that cell, through a per-cell `derivedStateOf { isSelected(id) }`.
- Scroll reads stay in draw/layout lambdas: rail thumb, visibility, pinch layer.
- Month and day labels are derived states with coarse steps.
- `status` is read inside `derivedStateOf` (`mode`) or in leaves. The title reads its own state.
- The grid modifier chain is remembered once. Gesture handlers write fields in `SideEffect`, never in composition.
- No I/O on Main: blocks query on IO and map on Default.
- Trash changes are observed as a single count (idle otherwise), and a change re-snapshots once. The
  detached anchor is captured at dispose, so a restore/empty while All is off screen does not reset
  the scroll position on return.
- The viewer's return scroll is one `requestScrollToItem` at close: two indexed reads (the row's
  day/sort key and its rank in that day), no block loads, no composition of the covered grid, and
  nothing on any swipe path. A close with nothing settled never reaches All; the same-as-opened and
  photo-gone cases cost only the two indexed reads and issue no scroll.
- The follow is the same cost, once per settled page, and the close cancels a follow still
  resolving. It composes at most the settled tile's row under the viewer, never a block load.
- The flight's hole is a draw-phase read (`LumaMediaTile.hidden`): toggling it invalidates draw,
  never composition, and `boundsOf` only walks the composed cells (a screenful) with cache hits.
- The day sweep is a draw-phase read too (`LumaMediaTile.sweepSelection`): `DaySweep.progress` and
  `running` are snapshot floats consumed inside `drawTile`, so a 160 ms sweep invalidates only the
  draw of the cells whose ring it owns. Composition happens once per taken cell (its selection
  answer changed) and never for the rest of the grid; `AllScreenTest` bounds it (`< every cell of
  the day + 6`). The per-cell lambda is remembered on `(sweep, ordinal)`, so it is stable for the
  cell's life and its identity never forces a redraw.
- A day's ids cost one window read when its blocks are resident, and one bounded page walk per
  1,000 photos otherwise; nothing scans the library and nothing runs on Main.

## 6. How to extend

- **New sort or filter.** Add a day/key column pair and index in `MediaEntity`, plus bucket triggers and `TimelineSql`. The layout and window are generic.
- **New item kind** (stack, burst). Add a `GridContentType` constant and a branch in `TimelineGrid`'s `items` content. Keep the content lambda allocation-free.
- **New overlay** (pill, banner). Add a leaf composable in the screen `Box` that reads its own state; never read scroll state in `AllScreen`.
- **Viewer hand-off.** The settled-photo return (`viewerReturn` / `onViewerReturnHandled`) and the shared-element flight are wired by `:app`. All supplies both through `AllFirstGrid`: `boundsOf(id)` over `layoutInfo` plus the root offset, `ensureVisible(id)` via the ViewModel's follow (one id→ordinal resolve and one `requestScrollToItem`), `setHidden(id)`/`isHidden(id)` for the hole. A second grid surface needs the same four members plus its own close-start hook and id→ordinal resolver, and `:app` can then hand the viewer a target for that origin too. `AllScreenTest`'s quarantined bridge test and `GridScrollContractTest` pin the handle's contract.

## 7. Gotchas and TODOs

- `TimelineWindow.item()` loads blocks from composition (the same pattern as `LazyPagingItems`). The loads are idempotent.
- `requestScrollToItem` with a negative offset (pinch) still needs checking on device.
- `boundsOf(id)` deliberately answers null for a sliver of a tile (less than half inside the
  viewport). The follow always lands a full tile, so this is the open-from-a-mid-scroll edge; the
  viewer then fades instead of flying. That is the designed fallback, not a missing case.
- The selection bar's Open needs a known single id, so an inverted select-all reduced to one photo
  does not show it; that state requires deselecting the rest by hand, and the tile disc (or a
  normal single selection) still reaches the viewer.
- Share is disabled under select-all. Organize is not built. Trash is wired through `TrashRepository`; Explore is registered by the app host.
- Deleting a very large select-all is bounded but has no determinate progress: the confirmation closes, the system consent dialog may appear, and the success snackbar (with Undo) arrives when the repository completes. The action is disabled while one trash command is in flight.
- A failed or declined trash leaves the library untouched but clears the All selection (the same as Folders); the snackbar says nothing changed and the user reselects. A system-trash consent ticket lives in memory, so process death while the dialog is open is resolved by sync rather than by the snackbar.
- A trash command that needs system consent is optimistic in the catalog before the dialog returns; leaving the app or process death while the dialog is open is resolved by the next sync, exactly like Folders. Do not add a second permanent-delete path to All.
- The bubble only shows while scrubbing. The date picker opens from a no-move press on the rail,
  from the resting mark, or from the floating day pill.
- Robolectric tests must `Dispatchers.setMain(main looper)`. The first test in a JVM can take 100 s or more to warm up.
- The module build enables `androidResources` and Roborazzi; this should move into the feature convention plugin.

## 8. Tests

`src/test/.../AllScreenTest.kt` runs Robolectric with native graphics, an in-memory catalog, the real `CatalogTrashRepository` and 3k synthetic items:

- thumbnail delivery recomposes zero cells;
- one toggle recomposes exactly one cell;
- scrolling composes each cell at most twice;
- light and dark screenshots;
- Trash asks first, moves the selected row to the real Gallery-managed trash, removes it from the grid, and Undo restores it;
- cancelling the dialog keeps the selection and the library unchanged; Back leaves selection without deleting;
- every explicitly selected item is trashed; select-all is resolved across the whole timeline and trashed;
- View options opens Recently deleted and closes the sheet.

`SelectionStateTest` covers stable-id multi-selection, inverted counts, select-only, clear, sticky mode (viewer round trip), the single-selected-photo query used by the bar's Open action, the cold `begin()` mode (active, empty, non-sticky, and never clearing a chosen item), and the saveable snapshot (including select-all exclusions). `DayPivotTest` covers the day scope: taking a day selects exactly its ids and no neighbours, a second tap drops exactly that day, single selections and holds compose (full → partial → outside → release), the scope sentence counts days only when the whole selection is inside them, select-all/clear leave no scope, a hold is refused under select-all, a held day survives the saveable round trip (process death / rotation), the sweep's wave is exact at both ends for every row and lower rows lag, only changed cells take part, and the rail interval maps a day onto the photo-count scale. `LumaGridDragSelectionTest` covers the slop gate, a still press, header gaps, reversing and de-selecting drags, and the per-crossing write count. `DateRailMathTest` pins the second-generation instrument: month/year legibility at a given track length, nearest-boundary choice, the speed-to-label thresholds, one-pole smoothing (one sample cannot flip the label), the release-settle conditions, one-sided end spacing and the row conversion. `ViewerReturnTest` pins the close-time rule (settled photo present / gone / same as opened), the explicit Show in All reveal (an opened photo still moves; a missing ordinal never jumps) and the ordinal→grid-index mapping through a real `TimelineLayout`. `AllScreenTest` covers long-press selecting exactly one photo, the pressed photo keeping its exact bounds when selection opens, every selected photo carrying its own expand disc, the tile expand affordance opening the viewer with the mode kept, and the selection bar's Open action existing only at exactly one selected photo (leading, sticky, opening the selecting viewer). It also covers the day pivot end to end: long-pressing a header takes the whole day from a cold grid (no photo selected first, mode opened first), a drag that starts on a header still scrolls the grid, tapping a header while selecting selects exactly the day's items with no neighbour and a bounded recomposition count, a second press drops only that day, the header reports full/partial/none through its label and `stateDescription`, leaving selection mode restores a plain, non-clickable date with nothing selected, the rail interval exists while a day is held, and the rail's accessible node is 48dp wide rather than the grid (the previously ignored case now runs). `GridScrollContractTest` pins the contract the close flight relies on: after the follow's `requestScrollToItem(index, 0)` the tile is fully inside the viewport, even with content padding. `AllMessageTest` pins the move-failure copy and its neutral, actionless tone. The shared `PhotoActionRunner` and its copy moved to `core:data`/`core:designsystem`; `PhotoActionRunnerTest` covers the same consequence matrix, the vault move-in consent, a refused move and a thrown move, `PhotoActionsTest` pins the availability matrix, and `ViewerNoticeMappingTest` pins the viewer's Undo token per action and its single `VaultMoveFailed` notice. Recently deleted restore/empty/permanent-delete and consent remain covered by `:feature:folders` (`ChildScreensTest`).

Record with `-Proborazzi.test.record=true`; goldens are in `src/test/snapshots/`. Data-layer coverage is in `core/data` tests (keyset, seeks, anchors, plans).

**Quarantined (12 November 2026):** `AllScreenTest.firstGridBridgePublishesRealBoundsAndOnlyCachedPixelsWithoutRebindingShell` hangs under Robolectric — 25+ minutes with no assertion failure — and blocked the whole module suite. It is `@Ignore`d with the reason in its KDoc; the grid-bridge contract is still covered by the three passing recomposition/scroll tests above. Re-enable it when the Robolectric/Compose-clock interaction is understood.

## Locked folder (16 November 2026)

The same `AllScreen` also renders `GridSurface.Locked` (`LockedRoute`). It uses a second
`TimelineWindow` over `VaultTimelineRepository`, the same `TimelineGrid`, `SelectionState`,
`GridGestures`, `DateRail`, `ViewOptionsSheet` and `ViewerRoute` (`ViewerOrigin.Locked`). The
surface flag changes copy and the two scope actions only: library selection offers **Move to
Locked**, Locked selection offers **Move out of Locked** and **Delete**; both share the share
receipt. The door (`VaultDoor`) owns `BiometricPrompt` + device credential and replaces the grid
until a real check succeeds. The full contract, invariants, parity matrix, migration and
UNVERIFIED device list are in [locked-folder.md](locked-folder.md).

## Catalog photo tasks (11 October 2026)

`AllScreen` accepts optional `AllPhotoPicker`: a single photo returns its real catalog ID immediately; multi-photo tasks require explicit taps and an enabled **Use photos** confirmation. Video taps and held presses never choose a photo or enter root batch actions. The task replaces root title/dock/share/select-all controls with a cancel top bar and, for multiple selection, the confirm action. It reuses the bounded timeline window and thumbnail pipeline rather than loading the library into a result list.

The app's `CatalogPhotoPickerBroker` has one pending request and a saveable token route. Cancelling the caller, Back, or the close control resolves null and removes stale routes; late results cannot resolve a different request. Navigation gives the task its own All ViewModel and saveable selection, preserving root All's anchor. Search image-query and Wardrobe reference/setup purposes use this same broker. This is the ordinary catalog browse seam; ranked reference suggestions, quality checks and AI inference remain separate work.

Confirmation suspends while `CatalogPhotoSelectionValidator` rechecks only the distinct selected IDs against current visible photo rows, in queries of at most 900 IDs. Validation runs outside the broker lock; after it returns, the original task identity/token must still match. Any revoked, hidden, deleted, inaccessible or non-photo selection cancels the whole result; catalog failure or malformed validator output also returns null. Valid results keep explicit selection order. Cancelling validation propagates cancellation and releases its pending caller. The navigation callback launches completion in its existing coroutine scope.

Behavioral tests cover single/multiple selection, video and held-press rejection, hidden root/batch chrome, cancel, stale tokens without lookup, deduplicated IDs, concurrent callers, suspended-validation races and fail-closed results. The [verification ledger](../development/verification-ledger.md) records the historical 13 broker and 2 validator cases, plus separately scoped integration evidence. The shared host callback remains saved/uncommitted; these results do not qualify every caller or the complete current app flow.

## View options order and reachability (16 November 2026)

The sheet now reads as two groups: places, then display settings. **Locked** is the first row, with
its real count and visible at zero; **Recently deleted** follows it; a hairline separates both from
Density and Sort. Both are doors, not preferences, and the old order pushed them below the fold on a
short phone or at font scale 2.0.

`LumaBottomSheet` now scrolls its body while the handle and title stay fixed, and it disables nested
overscroll, so a tall sheet — including the debug tools block — reaches every row without a one-off
wrapper in this call site. Drag-to-dismiss still works from the handle, the title and the body; an
inner scrollable hands its leftover drag to the sheet. The last row clears the navigation-bar inset.
Tests: `ViewOptionsSheetTest` (font scale 2.0, 320dp height, debug tools, group order, zero count) and
`LumaBottomSheetScrollTest` (a tall body reaches its last row, the title stays fixed, a fitting body
has no scroll range, and a body drag dismisses). Real-device feel is still pending.

## Recently deleted count in View options (11 November 2026)

The View options row now shows how many items are actually waiting in the trash. The number is the
repository's own `TrashRepository.observeCount()`, forwarded by `AllViewModel.trashCount` from the
same collector that already re-snapshots the timeline after another surface restores or empties the
trash. It is never inferred from the trash command that just ran.

- `RecentlyDeletedRow` (`AllSheets.kt`) collects the count only while the sheet is mounted, so a
  trash change outside the sheet does not recompose All.
- `recentlyDeletedBadgeCount(count)` returns `null` at 0 (and for the initial 0 before the flow's
  first emission), so the row shows no badge rather than a fabricated zero. The supporting line uses
  `all_recently_deleted_count` ("1 item" / "3 items").
- The row is still only shown when `:app` supplies `onOpenRecentlyDeleted`; the photo-picker task
  never shows it.

Copy and continuity that were checked but not changed: the confirmation is "Move N items to Trash?"
with "Items stay in Recently deleted for 30 days and can be restored.", the success snackbar is
"N item(s) moved to Trash" with **Undo**, a declined system dialog says "Nothing was changed.", and
Back from Recently deleted returns to All's entry with its scroll/sort intact. The empty state,
restore, delete-forever and Empty copy live in `:feature:folders` and were not edited here; the empty
state correctly explains the 30-day window and SD-card trash.

Tests: `RecentlyDeletedBadgeTest` pins the no-fake-zero rule; `AllScreenTest.viewOptionsShowsTheRealRecentlyDeletedCount`
trashes one item, waits for the repository count and asserts the row reads "1 item". Device walk still
needed for the system-consent path (MediaStore trash) and for the count after a restore from the
Recently deleted screen.

## 13 November 2026 — the designed access panel (audit #14)

All no longer decides "denied" from an `askedPermission` session flag. `:app` passes an
`accessPanel` slot built from `accessPanelFor(access, prefs.lastOutcome, prefs.everGranted, 0)` and
`rememberAccessRecovery(onboardingController)`, and `AccessPanelHost` renders the designed copy for
None, Denied, Blocked, Revoked and PartialNone. `AllScreen` gives a None grant precedence over any
stale catalog rows (revocation while running), and shows PartialNone whenever partial access has no
selected photos; a partial grant with photos keeps the grid.

The action is honest per state: Blocked (and a blocked Allow-all on the limited card) opens
Android's app settings via `openAppSettings`; None/Denied/Revoked launch the system permission
request; PartialNone opens the system photo picker. `onResult` calls `AllViewModel.refreshAccess()`,
and the existing `LifecycleResumeEffect` re-reads the grant after returning from settings, so a
grant or revocation updates the panel without a restart. The old fallback panel (only for hosts that
do not pass the slot, i.e. previews/tests) now always offers both "Allow access" and "Open settings",
so even it cannot dead-end.

Tests: `feature/onboarding/.../AccessRecoveryTest` pins the blocked/app-settings and
picker/permission actions; `OnboardingFlowTest.accessPanels` covers never asked, denied once,
blocked, revoked, partial-none, partial-with-selection and full; `AllScreenTest` composes an empty
catalog and asserts the host panel replaces the legacy panel. Device walk still needed for the
real Android 14/15 blocked dialog and the settings round trip.

## 16 November 2026 — the day pivot

Source proposal: the competitive gallery-patterns study of 2026-11-16 (kept in the workspace's
`ui/docs/research/competitive/`, outside this checkout), improvement #1 and signature moment #1
("the day closes"). The date under the header becomes a batch unit while selection is active, and
only then.

**The scope.** `SelectionState` gained `holds: List<DayHold>` next to the id set it already had. A
hold carries the day, the ids it put in, the ordinal span they occupied and the snapshot sequence
that span describes. Membership, `count`, select-all, share and trash keep reading the same id set;
a hold adds one query (`daySelected`) and one removal path (`releaseHold`). Nothing forked.

**Copy.** Header while held: `24 · 24 Aug 2026` (count, middle dot, existing date label; tabular
figures). Selection bar: `24 photos · one day`, `48 photos · 2 days`, and `All 1,204` for inverted
select-all. TalkBack: the header's action is "Select 24 photos from 24 Aug 2026" (or "Deselect …"),
and its `stateDescription` is "All 24 selected" or "23 of 24 selected"; outside selection the header
is a plain, non-clickable date again.

**The sweep.** One `DaySweep` per screen. `progress` is a single 0..1 float animated over
`LumaDurations.SELECTION` (160 ms) with `LumaEasing.Standard`; every cell whose membership changed
derives its own slice from its row inside the day and reads it in `drawTile`, so the day arrives as
one wipe instead of a pop of springs. Taking a day sweeps down from its header; dropping it sweeps
back up. Cells outside the changed set keep their own settlement spring, so the photo the user
long-pressed does not blink. Reduced motion performs no sweep at all: the state changes and each tile
keeps its usual short fade. The rail is drawn as a read-only instrument while a day is held — no
scrub gesture, no picker from it — with that day's span marked in bronze on the photo-count scale.

**Reversibility.** Dropping a day is undone by tapping the same header again, which is the same
gesture in the same place. All does not have a snackbar/undo path for selection changes (only for
trash, whose `UndoToken` belongs to the repository), and none was invented here.

**Known limits, stated rather than hidden.**

- The day handle does not exist under inverted select-all; the header stays a plain label there.
- The day's full/partial/none state is exact for a *held* day (it has its ids). A day that only has
  hand-picked photos in the selection shows a plain date, because answering that exactly would need
  a per-day index the selection does not keep.
- A hold's ordinal span is only trusted while the layout's snapshot sequence is unchanged. After a
  relayout the ids are still exact and still selected; the header degrades to a plain date and the
  rail mark to nothing rather than pointing at the wrong rows.
- No device was attached. Nothing about the 160 ms feel, the draw-phase redraw cost of a swept day
  (each swept tile re-records its image layer while its ring and check animate) or the haptic is
  measured; those are **UNVERIFIED** until a frame capture on the Pixel 9.

Tests: `DayPivotTest` (17 cases) pins the scope, the wave, the changed set and the rail mapping;
`AllScreenTest` adds four end-to-end cases (take, drop-only-that-day, full/partial/none + scope
sentence + restored plain date, rail interval).

## 25 November 2026 - selection that does not move the grid

Selection used to replace the scrolling title with a shorter contextual bar above the grid. On a
library scrolled away from the top that moved every visible cell under the finger; a press that
wobbled by a pixel could then extend the range across a whole row. The fixed chrome now floats as
an overlay: the title item stays composed (so its height never disappears), the grid keeps its
viewport and scroll offset, and the pressed photo keeps its exact bounds. `AllScreenTest`
`enteringSelectionDoesNotMoveThePressedPhoto` pins the bounds.

The photo itself no longer shrinks when selected. `LumaMediaTile` used a 4dp inset to "focus" a
selected image; at grid scale that read as the whole contact sheet breathing. The ring, scrim and
check carry the state at the photo's real bounds now, which also matches the shared-element source
rect.

The selected-tile expand affordance is present on **every** selected photo, not only cells ≥96dp.
Comfortable cells keep the 48dp target; dense cells use a 36dp target and a 24dp disc. Two selected
photos therefore show two discs (`everySelectedPhotoCarriesTheViewerAffordance`).

Gesture ownership moved to `core/designsystem/.../gesture/LumaGridGestures.kt` so All and the other
photo grids cannot drift: one slop gate, one edge auto-scroll, one range rule, one `LumaGridDragSelection`
that applies only the delta each move and restores the previous state when a drag reverses.

## 25 November 2026 - Show in All

Details > When sends a photo back to its place in the library timeline: one quiet chip, one exact photo, no new scroll model.

| Owner | Fact / action |
|---|---|
| `DetailsSheet` + `canShowInAll` | Offer only for a loaded library photo with an All row: `inLibrary` (not Locked) and `!storage.hiddenFromAll`. The chip is absent, never disabled, where All cannot honour it. |
| `ViewerDestination.ShowInAll(mediaId)` | Intent and exact photo. No route, date or scroll position is chosen in the viewer. |
| `LumaNavDisplay` | Set `ViewerReturnRequest(openedId = settledId = mediaId, moveGrid = true, revealAlways = true)` first, then trim to `AllRoute`; skip the root reselect when All is already visible. |
| `AllViewModel.revealOnReturn` | Resolve id → current layout ordinal; verify the ordinal is that exact id with a one-row block read; one `scrollTo` at the existing status-bar + one-gutter return offset. |
| `RevealPulse` / `RevealHalo` | One short 2dp accent ring on the landed tile: one cell, `graphicsLayer` alpha only; reduced motion snaps. |
| `AllScreen` | Waits out Loading/Discovering; applies pending new items once when the photo is newer than the layout; otherwise snackbars `all_reveal_missing`. Never index 0. |

Flow: `When chip` → `ShowInAll(id)` → `:app` request + trim → All resolves and verifies → `requestScrollToItem` → pulse → **Back** is a normal All Back (the viewer is not resurrected).

Edge cases, all deliberate:

- **Viewer over any library surface** (folder, person, search, document, collection): All may not be composed; the request precedes the stack trim and All composes into it.
- **Locked, or a folder excluded from All**: no chip, because there is no All row.
- **All loading or discovering**: the request stays pending instead of being dropped; a settled empty result says so.
- **Photo newer than All's snapshot**: one `showNewItems()` retry, guarded by `settledId > layout.snapshotSeq`.
- **Deleted, inaccessible, hidden or bad ordinal**: snackbar, never a neighbour and never the top.
- **Selection mode**: preserved; a selected target keeps its selection ring instead of the halo.
- **Reduced motion**: the ring snaps; the reveal scroll was already instant.
- **Process death**: the in-memory request dies with the viewer; All restores its own saved anchor.
- **Repeat tap**: impossible once the viewer is gone; `onViewerReturnHandled` clears any late request.

Tests: `ViewerReturnTest` (explicit opened-photo reveal, missing ordinal), `DetailsRevealTest` (library / loading / Locked / hidden folder), `:feature:all:testDebugUnitTest`, `:feature:viewer:testDebugUnitTest`, `:app:compileDebugKotlin`. Design contract: [viewer-details.md §5.3](../design/viewer-details.md#53-when); viewer hand-off: [viewer.md](viewer.md#3-how-it-works).

## Covered by a viewer: no work behind the glass (25 November 2026)

- **Inserts wait.** `AllViewModel`'s catalog collector used to publish (reload three timeline
  blocks, swap the layout, scroll) when All was detached behind the viewer, up to 4×/s during
  indexing. Pure inserts while `controller == null` now only set `newItemsPending`; `attach()`
  publishes once at the detached anchor. Mutations (a photo left, a day changed) still settle
  under the viewer, because the covered grid must be right when it returns.
- **The first-viewport sampler stops.** `AllFirstGrid.sample` used to poll visible tiles at 5 Hz
  for the life of the screen. It now stops as soon as `viewportCompletedAtMs` is set.
- **The opening rect is read on the tap event**, not from grid layout state during the viewer's
  composition (`PendingOpening` in `LumaNavDisplay`). A restored entry falls back to one live
  `boundsOf` read.
- **A scrub survives a relayout.** The date rail's pointer input is keyed on `motion`/`scrub` only;
  it refreshes the current layout's month/year landmarks from a plain holder on each pointer event.
  Discovery publishing a new layout no longer restarts the gesture and cancels a finger mid-scrub.


## 3 December 2026 freshness and navigation amendment

Explicit dock switches use the root body arrival; launch, child return and reselect do not replay
it. The scrolling All bar stays outside that drawing transform, while retaining its lazy-grid
position. Root swipes do not add a second arrival. The three roots no longer repeat their dock label
in display type: the bar carries the real count (All, Folders) or actions only (Explore).

The photographic header is not a paging surface. A horizontal drag that begins on the All title, on
the Memories shelf or in the gap between them is claimed by that region (`rootSwipeGuard`) and never
changes All ↔ Folders ↔ Explore; a drag beginning on the timeline still pages. This is separate from
the shelf's own horizontal scroll, which the guard does not interrupt.

New catalog rows publish with the current photo/offset anchor when All is visible and idle,
instead of waiting indefinitely for a return to the top. Inserts during scrolling or pinch wait
for idle; a final publication guard also covers a gesture beginning during async block reads.
Covered grids still defer insert-only work until attach. Mutations such as removal keep their
immediate publication path. Verification and physical timing evidence are recorded by the parent
integration pass; these rules alone do not establish measured latency.
