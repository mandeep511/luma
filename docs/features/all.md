# feature/all: the All timeline

Current status: [project state](../project-state.md), [verification ledger](../development/verification-ledger.md) and [roadmap](../roadmap.md) govern implementation and qualification. Dated integration notes below preserve historical scope.

## 1. What it does

All shows every photo and video Gallery can access in one stable, date-sectioned grid (mocks 01/02):

- day headers, square `LumaMediaTile` cells;
- pinch density;
- a transient date rail with soft month attraction;
- long-press and drag selection;
- permission, limited-access, discovering and empty states;
- position restore across process death.

## 2. Entry points

| Symbol | File | Role |
|---|---|---|
| `AllRoute`, `AllScreen(onOpenMedia, dock, debugTools)` | `AllNavigation.kt` | Nav 3 key and screen. `:app` passes the root dock and debug tools. |
| `AllViewModel` | `AllViewModel.kt` | Snapshots the catalog, relayouts, stages new items, sort, share URIs. |
| `GridController` | `AllViewModel.kt` | What the VM needs from the grid (anchor, at-top, scroll). Registered only while composed. |
| `TimelineWindow` | `TimelineWindow.kt` | Resident media blocks over a `TimelineLayout`. |
| `TimelineGrid`, `PrefetchEffect`, `GridProbe` | `TimelineGrid.kt` | Renderer, prefetch, test probe. |
| `DateRail` | `DateRail.kt` | Rail wiring, scrub gesture, attraction, a11y actions. |
| `gridGestures`, `hitTest` | `GridGestures.kt` | Long-press drag-select and pinch, in the Initial pass. |
| `SelectionState` | `SelectionState.kt` | Id-based selection with inverted select-all. |
| `ViewOptionsSheet`, `DatePickerSheet` | `AllSheets.kt` | Density/sort sheet and month picker. |
| `AllTitle`, `PermissionPanel`, `FloatingMonth`… | `AllStates.kt` | Title and state panels, floating pills. |
| `DateLabels` | `DateLabels.kt` | Cached, localized day and month strings. |

Data comes from `core/data` (`TimelineRepository`, `LibrarySync`, `MediaRepository`). Pixels come from `core/imageloading`.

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
- **Pinch** (`AllGestureHandler`). Densities are `DENSITIES = 3, 4, 5, 7`.
  - The grid layer scales live around the centroid.
  - At ×1.22 (or ÷1.22) the next column count commits. The item under the fingers is re-anchored with `requestScrollToItem(index, -newTop)`, and the layer scale divides by the size ratio, so the zoom stays continuous.
  - On release the layer eases back to 1.
- **Rail.** The scale is photo count: fraction = grid index / last index.
  - Month ticks are header fractions.
  - A slow drag near a month boundary gets `LumaDateAttraction` pull; a slow release settles with `animateScrollToItem`.
  - Haptics fire on month and year crossings. A cancelled gesture restores the previous viewport.
  - A drag of 120 items or more offers "Back to where you were". A tap on the rail opens the month picker.
  - The hit area exists only while the rail is visible.
- **Selection.** Long press (Initial pass, consumed only once recognized) starts it. Dragging applies a range relative to the press, and leaving the range restores each cell's prior state. The view auto-scrolls within 72dp of the top and bottom edges.
- **Restore.** `ScreenMemory`'s saver computes the anchor at save time. `onScreenStart` lands on it after the first layout. In-process returns use the saveable `LazyGridState`.
- **Chrome and insets.** `AllScreen` composes `LumaRootScaffold`, which owns the root dock, its clearance and the window insets. The grid pads with `LumaRootInsets.contentPadding(OUTER_INSET)`; the date rail and Return pill use `LumaRootInsets.contentBottom`. The root header is the grid's title item (it scrolls); while selecting or picking, the selection bar is a Column sibling above the grid and `dockVisible = false`, so no row hides under the bar or the dock. All never reads `dock.contentClearance` or applies status-bar padding itself.

## 4. Decisions and why

| Decision | Why |
|---|---|
| Custom window, not Paging 3 | Paging's placeholders and `insertSeparators` shift positions as pages land. Headers are known up front from buckets, so nothing moves. |
| Keys by ordinal and day, not media id | Ids are unknown until a block lands. Id keys would flip from placeholder to id and dispose and recompose every cell. A snapshot never shifts items, and relayouts reposition by anchor. |
| Photo-count rail scale | Monotonic, no blank travel for empty years; month ticks show calendar context (spec). |
| Rows ordered by `(day, key, id)` | Row order is identical to bucket order by construction, even across time-zone changes. |
| Gestures in the Initial pass | A tap still reaches the tile and a drag still scrolls; a recognized long press or pinch consumes, so no stray click or scroll. |
| Densities 3/4/5/7 | Current choices in both pinch and the View sheet (`AllSheets.kt`); a two-column View option remains a historical design recommendation. |

## 5. Performance contracts (CLAUDE.md rules)

- One composition per cell binding: `remember { CellBinding }` (painter plus click lambda). Nothing allocates per recomposition or per frame.
- Pixels arriving never recompose: painter state is read in draw.
- A selection toggle recomposes only that cell, through a per-cell `derivedStateOf { isSelected(id) }`.
- Scroll reads stay in draw/layout lambdas: rail thumb, visibility, pinch layer.
- Month and day labels are derived states with coarse steps.
- `status` is read inside `derivedStateOf` (`mode`) or in leaves. The title reads its own state.
- The grid modifier chain is remembered once. Gesture handlers write fields in `SideEffect`, never in composition.
- No I/O on Main: blocks query on IO and map on Default.

## 6. How to extend

- **New sort or filter.** Add a day/key column pair and index in `MediaEntity`, plus bucket triggers and `TimelineSql`. The layout and window are generic.
- **New item kind** (stack, burst). Add a `GridContentType` constant and a branch in `TimelineGrid`'s `items` content. Keep the content lambda allocation-free.
- **New overlay** (pill, banner). Add a leaf composable in the screen `Box` that reads its own state; never read scroll state in `AllScreen`.
- **Viewer hand-off** (planned). Add a grid handle with `tileBounds(id)` from `layoutInfo` plus the root offset, `ensureVisible(id)` via `requestScrollToItem` and `setHidden(id)`, which needs a tile alpha hook.

## 7. Gotchas and TODOs

- `TimelineWindow.item()` loads blocks from composition (the same pattern as `LazyPagingItems`). The loads are idempotent.
- `requestScrollToItem` with a negative offset (pinch) still needs checking on device.
- Share is disabled under select-all. Organize and Trash are not built. Explore is registered by the app host.
- The bubble only shows while scrubbing, so the date picker opens from a rail tap.
- Robolectric tests must `Dispatchers.setMain(main looper)`. The first test in a JVM can take 100 s or more to warm up.
- The module build enables `androidResources` and Roborazzi; this should move into the feature convention plugin.

## 8. Tests

`src/test/.../AllScreenTest.kt` runs Robolectric with native graphics, an in-memory catalog and 3k synthetic items:

- thumbnail delivery recomposes zero cells;
- one toggle recomposes exactly one cell;
- scrolling composes each cell at most twice;
- light and dark screenshots.

Record with `-Proborazzi.test.record=true`; goldens are in `src/test/snapshots/`. Data-layer coverage is in `core/data` tests (keyset, seeks, anchors, plans).

## Catalog photo tasks (11 October 2026)

`AllScreen` accepts optional `AllPhotoPicker`: a single photo returns its real catalog ID immediately; multi-photo tasks require explicit taps and an enabled **Use photos** confirmation. Video taps and held presses never choose a photo or enter root batch actions. The task replaces root title/dock/share/select-all controls with a cancel top bar and, for multiple selection, the confirm action. It reuses the bounded timeline window and thumbnail pipeline rather than loading the library into a result list.

The app's `CatalogPhotoPickerBroker` has one pending request and a saveable token route. Cancelling the caller, Back, or the close control resolves null and removes stale routes; late results cannot resolve a different request. Navigation gives the task its own All ViewModel and saveable selection, preserving root All's anchor. Search image-query and Wardrobe reference/setup purposes use this same broker. This is the ordinary catalog browse seam; ranked reference suggestions, quality checks and AI inference remain separate work.

Confirmation suspends while `CatalogPhotoSelectionValidator` rechecks only the distinct selected IDs against current visible photo rows, in queries of at most 900 IDs. Validation runs outside the broker lock; after it returns, the original task identity/token must still match. Any revoked, hidden, deleted, inaccessible or non-photo selection cancels the whole result; catalog failure or malformed validator output also returns null. Valid results keep explicit selection order. Cancelling validation propagates cancellation and releases its pending caller. The navigation callback launches completion in its existing coroutine scope.

Behavioral tests cover single/multiple selection, video and held-press rejection, hidden root/batch chrome, cancel, stale tokens without lookup, deduplicated IDs, concurrent callers, suspended-validation races and fail-closed results. The [verification ledger](../development/verification-ledger.md) records the historical 13 broker and 2 validator cases, plus separately scoped integration evidence. The shared host callback remains saved/uncommitted; these results do not qualify every caller or the complete current app flow.
