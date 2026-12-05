# :feature:folders

Folders root (physical folders + virtual collections), folder/collection detail, Organize (add to collection, move, copy), Recently deleted, and Sources & recovery. Spec: [docs/spec.md](../../docs/spec.md) (Folders, mocks 03/04/18), [research](../../docs/research/folders-organization.md), [edge states](../../docs/design/empty-edge-states.md), [adaptive](../../docs/design/adaptive-layouts.md).

## Entry points

| Key (`FoldersNavigation.kt`) | Composable | Notes |
|---|---|---|
| `FoldersRoute(initialScope = FoldersScope.Folders)` | `FoldersScreen(onOpenFolder, dock, onOpen*, splitAt, initialScope, onScopeChange, ...)` | Root tab; list-detail at >= 840dp wide, >= 480dp high. `initialScope` only seeds the first composition |
| `FolderDetailRoute(folderId)` | `FolderDetailScreen(folderId, onBack?, onOpenMedia, ...)` | `onBack = null` inside list-detail |
| `CollectionRoute(collectionId)` | `CollectionScreen(...)` | Same grid and VM as folder detail |
| `RecentlyDeletedRoute` | `RecentlyDeletedScreen(onBack, ...)` | Grouped by days left. Opened from Folders, Sources and (since the All trash slice) All's View options. |
| `SourcesRoute` | `SourcesScreen(onBack, ...)` | Mock 18 |

Public ViewModels: `FoldersViewModel`, `FolderDetailViewModel`, `RecentlyDeletedViewModel`, `SourcesViewModel`. Public port: `FileActivitySource`.

## Local scope and root continuity

**26 November 2026 visual polish:** Folders/Collections uses shared `LumaUnderlineTabs`: left-aligned
text, a short 2dp selected rule, no enclosing track, and minimum 48dp targets. Large text and
translated labels can scroll horizontally; direct entry and restoration reveal the selected tab.
The first grid row has 16dp top clearance and subsequent rows 24dp spacing. Cover labels use the
existing 16sp item-name and 12sp caption roles, retaining full overflow targets. Root header actions
and saved grid/tab state keep their existing owners. All, Folders and Explore share the unified
60dp `LumaRootDock` capsule, including its distinct Search action and readiness ring.

`FoldersScope` (`Folders` = physical folders, `Collections` = virtual collections) is the route's
explicit serializable intent. `FoldersScreen` seeds its tab from it once
(`rememberSaveable { mutableIntStateOf(initialScope.tabIndex) }`), then the saved tab owns the
screen: Back from a child, rotation and process recreation restore the user's own choice and never
re-apply the route intent. The same hoisted `tab` drives the grid and the Expanded list-detail.

`:app` uses the intent for two flows:

- The dock's Folders tab creates `FoldersRoute()` (physical folders). Re-tapping it reuses the
  entry already in the stack, so the tab, scroll and selection never reset and no duplicate entry
  appears.
- Explore's Collections card (open and setup) pushes `FoldersRoute(FoldersScope.Collections)` as
  its own entry above Explore. Back returns to Explore, and the physical Folders entry underneath
  keeps its tab and scroll. `onScopeChange` reports the user's tab choice back to `:app`, which
  reopens this root on that scope after a trip through All.

## How it works

```
Repos (cached catalog) --Flow--> VM (partition on Default) --StateFlow<immutable UiState>--> Screen
FoldersRepository.mediaPage --keyset--> FolderDetailViewModel.items (PersistentList) --> MediaGrid
Selection (ids, inverted select-all) --snapshot--> VM.resolve --> trash | organize | share
OrganizeController: Menu -> Choose* -> Review(MovePlan) -> Running -> Idle | Result
TrashCoordinator: WriteAttempt.NeedsConsent -> PendingConsent -> ConsentEffect -> onConsentResult
```

- `FoldersUiState`: pinned / folders / excluded / collections / ambiguous ids, built by `buildFoldersState` (pure).
- Physical folders and Collections have independent readiness (`loaded` and `collectionsLoaded`).
  A delayed collection cover query cannot hold the physical grid in its skeleton, and the
  Collections tab does not declare an empty result until its own query answers. Either observer
  can fail into a terminal retry panel; previously loaded rows stay visible, and `retryCatalog()`
  restarts observation while preserving those rows. Compact grids and Expanded lists use the same
  readiness/failure state. `FoldersViewModelTest` gates each source independently and exercises
  both failure/retry paths; physical frame-time qualification remains separate.
- `GridItems`: loaded media, append-only; keys are media ids. `reload()` re-reads the loaded extent and swaps once.
- `CoverImage` on each folder/collection row: the cover's `uri`, `revision` and orientation arrive with the listing query, so a card binds its thumbnail in the first frame (D38). There is no separate cover-resolution pass.
- `SelectionState` + `SelectionSnapshot`: by id, "select all" stored as exclusions so unloaded items count.
- `FolderMessage` + `CollectMessages`: every outcome is a snackbar; Undo routes to `undo(message)`.
- Chrome/insets: `FoldersScreen` composes `LumaRootScaffold`, which owns the dock (hidden at Expanded/rail), the dock clearance, the snackbar position and the safe horizontal/navigation insets. The header is a Column sibling above the grid; the grid pads with `LumaRootInsets.contentPadding` plus its own `coverGrid.outerInset`. List-detail consumes only the navigation inset plus 24dp. No screen code reads `WindowInsets.navigationBars` or `dock.contentClearance`.

## Decisions and why

| Decision | Why | Rejected |
|---|---|---|
| One detail VM for folder and collection (`GridSource`) | Same grid, selection, trash, organize | Two VMs duplicating paging |
| Route carries the local scope as a one-shot intent | Explore can open Collections without a second dock tab or a mutable global | Resetting the tab whenever the screen recomposes |
| Tab choice reported through `onScopeChange` | The root can be rebuilt after a trip through All and still open where the user left it | Reading the tab from the VM or persisting it in preferences |
| Media-id keys in the detail grid | Ids known per page; reload never re-anchors | Ordinals like the timeline (needs a layout) |
| Selection stored inverted | Select-all over 100k photos is free | Materializing ids |
| Move is always reviewed first (`MovePlan`) | Spec: capability-aware review; no silent overwrite | Instant move with undo only |
| Undo of move = reverse move to origin | Contract has no `undoMove` | Hiding Undo entirely |
| Hide = app exclusion, rename = label only | Never touch disk; reversible | Writing `.nomedia` / renaming dirs |
| Fixed header above the folder grid | No double inset, simpler grid | Title as a scrolling grid item |
| List-detail is a custom `Row`, selection is a draw-phase read | Selecting recomposes no row | `ListDetailPaneScaffold` |
| `FileActivitySource` port | Core exposes no ledger yet | Reaching into repository internals |

## Performance contracts

- Opening Folders reads cached rows only; never walks storage. All repository calls are main-safe; partitioning runs on `Dispatchers.Default`.
- Lazy grids have stable keys and `contentType`; item lambdas (`FolderGridActions`, `CellActions`) are one instance per screen; key/type lambdas are top-level vals.
- Pinning/excluding one folder must not recompose other cards (`FolderProbe` test). Selection toggles recompose only the toggled cell and the count text.
- Pixels arrive via `ThumbnailPainter` (read in draw). A cover that exists but has not decoded yet draws the shared `lumaSkeleton` sweep, so a cold visit reads as loading rather than as an empty card.
- The grid settles in with the shared `lumaPageArrival(tab)` over the whole page (the compact bar, Folders/Collections tabs and grid; opacity only - the final 8% over 160 ms, draw-phase, no translation). All deliberately has no entrance (it is the anchor); Folders and Explore are the spaces you enter.
- Move progress is read only inside `MoveProgressLine` lambdas (<= ~4 Hz from the repo). Never read `progressDone` in a screen-level composable.
- No I/O, hashing or JSON on main. The shared `DeviceStorageSource` measures free space on IO. No allocations in cell composition (no per-cell strings except `remember`ed captions).

## How to extend

- **New folder action:** `FolderActionsSheet` row (FolderSheets.kt) -> `FolderOverlays` flag + dialog in `FoldersOverlays` -> `FoldersViewModel` method -> `FolderMessage` + `render` if undoable.
- **New selection action:** `SelectionActionBar` (FolderDetailScreen.kt) -> `FolderDetailViewModel` method using `resolve(snapshot)`.
- **New Organize step:** add an `OrganizeStage`, a transition in `OrganizeController`, a sheet in `OrganizeSheets.kt`, a branch in `OrganizeHost`.
- **New edge state:** add a branch in `DetailContent` / `EmptyFolders` (priority order in empty-edge-states.md), strings, one test.
- **New source row on Sources:** extend `SourceRow`/`buildSourceRows`, render in `Sources.kt`.
- **Any number on Sources:** read the owning fact, not a copy. Free space comes from the shared
  `DeviceStorageSource` (the same flow Settings → Library reads), and "Photo understanding" counts
  committed Visual vectors from `SearchRepository.observeCoverage()` (the same `SearchCoverage` the
  Search line shows) — never `IndexingStatus.understood`, which is pass-relative ledger progress and
  reads zero until the runtime answers. A fact that has not reported shows no line.
- **New string:** `res/values/strings.xml` (`folders_` prefix); plurals for any count.

## Gotchas and TODOs

- `hiddenByNoMedia` has no Gallery-side override API; "Show in Gallery" only clears exclusions.
- Excluded destinations are hidden from the move picker; new folders are created under `Pictures`.
- Cancelling a running move (Stop) leaves moved items moved; reload shows truth.
- Trash writes chunk both the hidden-bit update and the trash mirror at 900 rows, so a large
  select-all stays inside SQLite's bind-variable budget; the system-trash consent request still
  carries every URI in one list. Gallery-managed rows expire after the user's `library.trash_days`
  (read at trash time); MediaStore rows follow Android's own 30-day trash. Recently deleted states
  each item's real "days left" and never promises one fixed period for a mixed list.
- List-detail selected row keeps `contentSecondary` (spec wants `contentSecondaryOnTint`).
- Hinge/posture come from `:app` via `splitAt`; no `androidx.window` dependency here.
- TODO: grid/list toggle and sort for the root, breadcrumbs/hierarchy browse, drag-and-drop onto folder rows, folder cover picker, per-source "Show source" sheet, interrupted-move resume (needs ledger), pin reorder UI (`reorderPinned`).
- TODO: macrobenchmark for the detail grid (`FOLDER_GRID_TEST_TAG`).
- Tests and snapshots were written but not run; first run: `./gradlew :feature:folders:recordRoborazziDebug`.

## Wiring

See [WIRING.md](../../feature/folders/WIRING.md): nav entries, required bindings, and the `:core:data` contract gaps.

## Tests (`src/test`)

| File | Covers |
|---|---|
| `FoldersModelsTest` | partition, ambiguity, excluded, days left, trash grouping, source rows |
| `FoldersViewModelTest` | pin/exclude+undo, label, collections, access refresh |
| `FolderDetailViewModelTest` | paging, reload, resolve, trash + consent, organize move/copy/undo/partial failure |
| `FoldersScreenTest` | light/dark/expanded snapshots, recomposition scope, empty and unavailable states, route intent -> Collections tab, tab choice across recreation, one-shot scope reporting |
| `ChildScreensTest` | folder detail (selection, trash, move flow, edge states), Recently deleted, Sources |
| `Fakes.kt` | in-memory repos, scripted consent, solid-colour thumbnails |

## Integration update (9 October 2026)

App registers folder detail, collections, recently deleted and Sources routes with Back and media callbacks; Folders uses its own dock slot. Expanded roots use the app-owned navigation rail. NoFileActivitySource remains necessary because no public ledger read/resume API exists; there is no duplicate core/data binding to replace yet.
Validation: source wiring applied; awaiting first full assembleDebug and device checks. No performance targets are claimed as measured.

ViewModels with additional action interfaces declare Metro binding<ViewModel>() explicitly; annotated status text imports its Compose builder extension.

FolderDetailViewModel exposes updateSort as its user command; this avoids the observable sort property setter signature.

## Root scope continuity (10 November 2026)

`FoldersRoute` is now a data class carrying `initialScope`, so Explore's Collections card opens the
Folders root's Collections tab instead of the physical folder grid; the dock's Folders tab still
defaults to `FoldersScope.Folders`. The scope seeds the screen once and the saved tab wins after
that. `:app` keeps one entry per root (All pinned at the bottom), reuses a root that is already on
the stack and pushes Explore's Collections scope as its own entry so Back returns to Explore.
Regression tests: `FoldersScreenTest.theRouteIntentOpensTheCollectionsScope`,
`FoldersScreenTest.theUsersTabChoiceSurvivesRecreation`, and (in `:app`)
`RootNavigationTest`. Validation: awaiting the orchestrator's compile/test run.

## Card captions (12 November 2026)

The one-line folder card subtitle no longer truncates to a meaningless tail ("30,000 items · Sam…",
screenshot 21). `folderCaption` composes the count, a compact source label, the parent path only
when two folders share a name, and the `.nomedia` note, then fits the result to a character budget
derived from the 14sp card width and the current font scale (`FOLDER_CAPTION_BUDGET` = 20 at scale
1.0, the width of the design's own "86 photos · Internal"; `folderCaptionBudget(fontScale)` shrinks
it as text grows, never below 12).

- `compactSourceLabel` shortens only a generic tail: "Sample library" → "Sample", "Internal
  storage" → "Internal"; labels that already fit ("SD card", "USB drive") stay whole. The full label
  remains in the folder detail header and Show source, so nothing is hidden.
- `fitCaption` drops whole tokens before cutting a word: the `.nomedia` note, then the count unit
  ("30,000 items" → "30,000"). For two folders that share a name, storage + place are the identity,
  so the count gives way before the source or the parent path ("Internal · DCIM"); an ordinary
  folder keeps its count and drops the source instead.
- `truncateAtWord` is the last resort: it cuts on the last space inside the budget and ends in an
  ellipsis, so there is no bare mid-word tail and no dangling separator.
- The grid card (`FolderCardItem`) and the list-detail row (`FolderRow`) both pass
  `rememberCaption(..., budget)`; the caption is remembered by count, source, parent, `.nomedia`,
  ambiguity and budget, so a pin/selection recomposition does not re-format it.

Tests (`FoldersModelsTest`, pure JVM): `cardCaptionKeepsTheWholeSourceAtTheDefaultScale`,
`compactSourceLabelDropsOnlyTheGenericTail`,
`overBudgetCaptionsDropWholeTokensInsteadOfCuttingWords`,
`finalCutLandsOnAWordBoundaryAndEndsInAnEllipsis`, `captionBudgetScalesWithTheFont`, and
`reversibleMessagesOfferUndoSoTheFullWindowIsUsable` (which messages carry Undo; the shared host
owns the 6s window). Emulator re-check: Folders root at font scale 1.0 and 1.3, light and dark, with
a five-digit count and an ambiguous "Camera" on two sources.

## 13 November 2026 — collection sort and per-tab scroll (audit #6/#7)

**A collection's "sort by" now changes the order.** `CollectionsRepository.mediaPage` takes the
`MediaSort` again. Manual collections order by `cm.sort_key` (Taken, the trigger-maintained value and
its index), `m.date_added` (Added) or `m.date_modified` (Modified), with the matching `day_taken` /
`day_added` / `day_modified` on the date rail (`PageSql.members`). Live collections re-evaluate their
saved query and fetch the same keys, and the live cache is keyed by (query, catalog stamp, sort). The
sort rows stay visible for both kinds because the data layer now honours them; nothing in the More
sheet moves without changing the order.

**Each tab keeps its own scroll.** `FoldersScreen` holds two `rememberLazyGridState`s (Folders and
Collections) instead of one shared state, so scrolling Collections and switching to Folders lands at
the Folders top, and switching back returns to the Collections row.

Tests: `FolderDetailViewModelTest.collectionSortReachesTheRepository` (a collection load and a sort
change both pass the sort through) and `FoldersScreenTest.switchingTabsKeepsEachGridsScrollPosition`
(scroll Collections to row 50, Folders still starts at Folder 1, Collections returns to row 50).


## 13 November 2026 - list-detail identity, sort anchor, and the last page

**Switching Folders ⇄ Collections in list-detail changes the detail source.** The list pane's
`selected` long kept a folder id across the scope switch, so the Collections list could sit beside a
folder's grid with no row highlighted. `FoldersListDetail` now resets the selection to "first item
of this scope" when the tab changes (remembered previous tab, so a restored rotation does not clear
a user's selection). Test: `FoldersScreenTest.switchingScopeInListDetailShowsTheNewScopesFirstItem`.

**Scroll is per folder/collection in list-detail.** One `LazyGridState` per source id is held by
`FoldersListDetail` and passed to `FolderDetailScreen`/`CollectionScreen`, so A → B → A returns to
A's row. The routed (non-list-detail) path still gets its state from Navigation 3's saved entry.
Selection remains per composition (`key(id)`), so B never shows A's checks.

**A sort change no longer keeps a stale anchor.** `MediaGridScreen` scrolls to the first item when
the user changes the sort (guarded by the previous sort, so entering a folder does not jump to the
top and restored continuity is kept). The order itself is the data layer's; folders had the same
`sort` pass-through as collections since `FolderDetailViewModel.fetch` always passed `MediaSort`.

**Deleting the only loaded page no longer leaves a skeleton.** When `removeLocally` empties the
grid while the last page was believed to have more rows (a folder with exactly 120/256 items), the
grid disappears and its paging effect with it, so the screen sat on `LumaSkeletonGrid` forever.
The VM now re-reads the loaded extent in that case: zero rows marks `endReached`, and the empty
folder state appears. Test:
`FolderDetailViewModelTest.trashingTheOnlyPageReachesTheEndInsteadOfLeavingASkeleton`.

**An empty folder is no longer a dead end.** When `onAddPhotosHere` is not wired (the current
`:app` state), the empty state now says how to add photos (select in All, then Organize › Move to
this folder) instead of only stating that the folder is empty. The `Move photos here` button still
appears when the host supplies the callback. Wiring that callback needs an app-level photo picker
plus a move-plan entry point for a known destination; it is recorded as accepted in the audit
rather than faked.

**Switching sources drops a pending retry selection.** `FolderDetailViewModel.load(next)` clears
`restoreSelection`; a failed-move subset from folder A must not re-select those ids in folder B.
Test: `FolderDetailViewModelTest.switchingSourceDropsThePreviousFoldersPendingRetry`. A
`StateRestorationTester` test (`FolderDetailScreenTest.selectionSurvivesRecreation`) locks the
selection saver across rotation.

Walked but accepted (not changed): selection counts include unloaded items by spec (select-all is
inverted), root folder cards have no selection (only list-detail has a single selected row), and
the viewer origin for folders already pages through `ViewerOrigin.Folder(folderId, sort)`.

## 14 November 2026 - active-tab reselect and root swipe

Tapping the already-active Folders dock item now animates the visible tab's grid to the top instead
of doing nothing. The two `LazyGridState`s are hoisted to `FoldersScreen` (still one per tab, still
saveable) so the reselect token can animate the active one; a sheet or dialog consumes the request
without moving the list, and list-detail suppresses the root swipe because it has two panes. The
scaffold also hosts the All/Folders/Explore swipe (`paging?.swipe(…)`) with the shared
`RootPageGesture` gate. See [interaction polish](../development/interaction-polish-2026-11-14.md).

### Scroll labels (25 November 2026)

The shared thumb now names what is under it while the list moves. Folders passes the folder's
display label; Recently deleted passes the trashed item's name. Both use the design system's small
`surfaceRaised` label pill (the scrub bubble remains sand), and long names ellipsize instead of
running off screen. Full-span notices and section titles carry no label, so the thumb stays quiet
over them. `folderScrollLabels` mirrors `foldersTab`'s item order exactly; a new item in that DSL
needs the sibling list updated. Collections keep the quiet thumb because a collection card's name is
the card itself, not a section.

### Indexing controls

Sources resumes the shared background queues with an immediate optimistic phase change.
A failed acknowledgement restores the observed state and posts an error card in the design
system's stacked feedback host (dismissible by its close button or a horizontal swipe, above the
keyboard and navigation insets).
Numeric coverage stays throttled; control phase changes are immediate. Resume does not
block on a library scan, and automatic startup scheduling preserves an explicit user pause.

## AI folder scope (25 November 2026)

A folder now has two independent preferences: `folder_prefs.excluded` (library visibility) and
`folder_prefs.ai_indexed` (whether its photos feed on-device AI). `ai_indexed` defaults to 1 and
absent rows mean included, so every existing and new folder starts in scope. `FolderSummary.indexed`
carries the effective value from `IFNULL(p.ai_indexed, 1)`.

`FoldersRepository.setIndexed` is the only writer. It updates the preference, gathers the person ids
with faces in that folder, refreshes their counts/covers in one bounded transaction, prunes only an
empty unnamed shell, invalidates the search visibility bitmap, and when re-enabling pages in-folder
media to `MlGateway.enqueueChangedMedia` (the runtime ledger skips completed work). It never deletes
a media row, vector, face, name or correction. The People overflow owns the UI (see
[People](../features/people.md) and [design](../design/index-scope.md)); Folders keeps its existing
Exclude action unchanged.

The indexing plan (`MediaDao.indexableIdsPage`), changed-media queue, Search vector bitmap/lexical
filters, People queries and AI coverage counts use the one `IndexScope` SQL predicate. Library
timeline/folder/viewer queries deliberately do not: deselected photos remain fully visible and
openable. See `IndexScopeTest` and `IndexScopeSqlTest` for the contract.

## Selection that stays still (25 November 2026)

Folder detail, collection detail and Recently deleted use the shared `lumaGridGestures` from
`:core:designsystem`, so long-press + drag-to-select is the same gesture as All: slop-gated, edge
auto-scrolling, delta-only range writes, reversible when the drag turns back, and paused over
section/date headers. The tile no longer owns a long-click; the grid gesture is the single owner,
which stops the two recognizers flipping the anchor twice. Accessibility keeps a non-gesture entry:
More > Select in folder detail, and a new **Select** action in Recently deleted's top bar.

The bar above the grid morphs in place: the same `LumaTopAppBar`, the same subtitle, the count in
the title and a close glyph leading. Entering selection therefore does not change the bar height or
move a cell under the finger (`ChildScreensTest.enteringSelectionDoesNotMoveTheGrid`).

Every photo carries the shared `LumaTileExpandButton` while the folder is selecting — chosen tiles
at full strength, the rest subdued. It opens the viewer while the selection stays in the screen's
saved state; the disc is 48dp in comfortable grids and 36dp in dense ones.

## Returning pages, a calm tab, and quiet catalogs (25 November 2026)

- **Pages stay warm.** A folder/collection detail, Recently deleted and Sources are in the
  bounded 60s page cache (`rememberPageCache`), so Back and a re-open restore their ViewModel,
  rows, paging window and saveable scroll instead of painting a skeleton from nothing. A warm page
  is never composed offscreen.
- **Warm is not awake.** `FolderDetailViewModel` now gates its header/catalog observer on
  `onScreenVisible`/`onScreenHidden`. A cached page stops observing counts and never reloads its
  grid behind the page the user is on. A header change is coalesced by 500ms
  (`RELOAD_COALESCE_MS`) so a discovery burst causes one re-read, not one per commit.
- **Folders ⇄ Collections is a focus arrival.** The list starts at 86% opacity, 6dp low, and
  settles on the lens `focus` spring; only draw-phase reads, and the segment thumb is still the
  travel. The old list is not kept composed: two grids in a crossfade cost more than the dissolve
  is worth.
- **The trash badge never flashes zero.** `FoldersViewModel` replays the last real count on
  resubscription instead of `onStart { emit(0) }`.
- **Recently deleted and People paint their shape while loading.** The skeleton is the real grid
  geometry, so the first data frame does not change the layout.
- **Sources distinguishes "loading" from "no recent activity".** `SourcesViewModel.activityLoaded`
  flips on the first answer; before that the activity block shows a quiet skeleton row instead of
  claiming there was no work. A resubscribe retains the last answer, so the copy does not flash.
- **The viewer now flies from the folder tile (later 25 November).** `FolderDetailScreen` registers
  a `LazyPhotoGridTarget` in the `LocalPhotoGridTarget` holder that `:app` creates for its
  navigation entry: root rect by media id, one hole, `ensureVisible` through the loaded list. A
  viewer opened over a folder or collection therefore opens and closes on the exact tile, not a
  fade; the same target is what `viewer.md` calls the grid under the viewer.

## Bounded detail refresh (26 November 2026)

Header invalidations enter one fixed 500ms admission window. Later invalidations never restart
that window or cancel an admitted read: one sequential reread finishes, with at most one trailing
refresh. Initial and append loads share a mutex with rereads, so a header update cannot starve the
first page or make a concurrent append duplicate rows. Changing the folder/collection resets the
old header comparison before starting its first page. Explicit mutation refreshes still supersede
stale reads immediately, preserving optimistic removal and undo behavior.

Hiding the page cancels queued/running speculative refresh, retains the displayed rows and records
the pending reconciliation. Returning restarts that refresh without a skeleton. A deliberate
initial/append load may finish after hiding; speculative catalog work does not continue. The
`FolderRefreshTest` regressions cover delayed source switches, sustained invalidations, both hide
boundaries and paging concurrent with a refresh. These are behavioral bounds, not measured device
frame-time claims.

