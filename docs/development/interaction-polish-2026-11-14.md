# Interaction polish — 14 November 2026

Status: implementation record for the bug batch reproduced on the Pixel 9 (1080 × 2424, 420 dpi,
`app.luma.gallery.debug`). Source of truth for the product contract remains
[`docs/spec.md`](../spec.md); this document records what changed, the rules the code now enforces,
and what is deliberately left.

## 1. Inset policy

Edge-to-edge is a property of a **surface**, not a screen. One of these three classes applies to
every surface, and the class decides who owns the inset:

| Surface class | Examples | Rule | Owner |
|---|---|---|---|
| Immersive media | Viewer, video editor, full-bleed editor canvas | May draw under the system bars on purpose. Its chrome is inset-aware and every control that sits over the photo is backed by a scrim (see §4). | The surface, via `WindowInsets.statusBars` / `navigationBars` at the chrome, never the content. |
| Root browsing with the floating dock | All, Folders, Explore | The grid may bleed under the status bar while scrolling, but it comes to rest **below** it (the header is inset and scrolls with the content; programmatic returns leave a reveal margin). The dock owns the bottom clearance and the safe horizontal insets. | `LumaRootScaffold` → `LumaRootInsets`. |
| Reading / task surfaces | Settings, About, dialogs, sheets, search and Documents, People, Folders detail, Recently deleted, Wardrobe, Sources | Always padded: the app bar is a Column sibling above content (`LumaScaffold` / `LumaChildScaffold`), content never starts under the status bar. | `LumaScaffold` / `LumaTopAppBar` / `LumaChildScaffold`. |

Cross-cutting:

- **Toasts and snackbars never cross the system bars.** They are anchored above the navigation
  inset with `navigationBarsPadding()` and placed inside a full-size host box. A `fillMaxWidth()`
  wrapper is not a host: it lands at the parent's top-start, which is how the Settings message used
  to appear over the status bar.
- **No per-screen magic padding.** A screen asks the central helper for its insets
  (`LumaRootInsets.contentPadding`, `contentBottom`, `statusBar`) or uses a scaffold. A bare
  `WindowInsets.navigationBars` read in a feature is a bug; Explore's was removed in this pass.
- **`LumaRootInsets.statusBar`** was added so scrolling roots can compute a reveal/return offset
  without re-measuring the window in every feature.
- **Sheets** are bottom-anchored and their footer already clears `navigationBars`. A sheet whose
  content is taller than the window still relies on the sheet's own bounded content; that is an
  open design task, not a per-screen padding rule.

### Code map

| Helper | File | What it owns |
|---|---|---|
| `LumaRootScaffold`, `LumaRootInsets`, `rememberLumaRootInsets` | `core/designsystem/.../LumaRootScaffold.kt` | Root dock, dock clearance, safe horizontal/bottom insets, the root swipe, the status-bar fade and snackbar placement. |
| `LumaScaffold`, `LumaChildScaffold` | `core/designsystem/.../LumaScaffold.kt` | Child-task bar above content; bottom bar and snackbar above the navigation inset. |
| `LumaTopAppBar`, `LumaRootHeader` | `core/designsystem/.../LumaAppBars.kt` | One status-bar inset per bar. |
| `ViewerTopScrim`, `ViewerBottomScrim` | `feature/viewer/.../chrome/ViewerScrim.kt` | The only scrim over media chrome. |

## 2. Root paging gesture

The owner asked for a swipe between All / Folders / Explore that cannot misfire. This is a
**settle-on-release custom gesture**, not a real pager: the three roots are separate Navigation
entries with their own ViewModel, scroll anchor, selection and process-death state. A pager would
require all three composed at once and would duplicate that state. The gesture is recognised at the
root scaffold and calls the same `selectRoot` path as the dock, so the existing stack transition is
the only page motion.

### Gates

All of these must allow the gesture. The first table row is the current root surface itself; the
rest are the reasons a tap is **not** a root swipe.

| Gate | Allowed | Blocked by |
|---|---|---|
| Surface is a root entry | `AllRoute`, `FoldersRoute`, `ExploreRoute` | any child route (folder/collection/person/search/viewer/settings/editor) |
| No batch selection | idle grid | `selection.active` (All), selection chrome |
| No photo picker task | library All | `AllPhotoPicker` route (`paging = null` there too) |
| No sheet or dialog | idle grid | View options, date picker, trash confirm; Folders action/rename/inspect/more/excluded/new-collection/delete; Explore add-space/Places |
| No overlay | root only | viewer (different scene), evidence/filter/coverage sheets |
| Not while the list is scrolling | stopped grid/list | `grid.isScrollInProgress` / `list.isScrollInProgress` |
| Not in a system back-gesture edge | centre of the window | left/right `systemGestures` ∪ `mandatorySystemGestures`, minimum 24dp each (RTL-aware start/end) |
| Direction lock | horizontal beats vertical by 1.25× after touch slop | any vertical-dominant movement (the list wins; nothing is consumed) |
| Direction | LTR: left = next; RTL: right = next | first/last root never wraps |
| Commit | ≥ 18 % of the window width (≥ 60 dp), or ≥ 24 dp with a ≥ 900 dp/s fling | wobbles and slow short drags |

Pure decisions live in `RootPageGesture` (`core/designsystem/.../LumaRootPaging.kt`) and are covered
by `RootPageGestureTest`; the recogniser is `Modifier.rootPageSwipe`. The dock is untouched in
geometry and position, so the two gestures cannot fight: the swipe owns horizontal drags on the
content, the dock owns its own lift-off.

### Reselect

Tapping the **already-active** root animates that root's list to the top (All grid, Folders' active
tab, Explore list). Tapping a different root navigates exactly as before. A reselect is consumed
without moving the list when the surface is not the list: picker task, selection mode, a sheet,
dialog or confirm, or Explore's Edit mode. The dock does not appear over a detail entry (and the
rail is only drawn on roots), so "reselect while a detail is open" is not reachable; if a future
host shows the dock there, the rule is **pop to root, then scroll**, because that is the same
behaviour as tapping the active tab in the platform's tab bars. `RootReselect` is keyed by root so
it can never scroll a root the user already left.

## 3. Bug record

### 3.1 Documents did not swipe

- **Repro:** Explore → Documents → open a document → swipe. The pager never moved; the date stayed
  `2 Nov 2026`.
- **Root cause:** `:app`'s `viewerOrigin()` only mapped All, folder, collection and person. A
  `DocumentsRoute` fell through to `ViewerOrigin.Single`, and the viewer's pager had exactly one
  page. The same mapping also silently downgraded a person (the repository refused `Person`) even
  though the route was correct.
- **Fix:** `ViewerOrigin.Documents` (durable catalog scope: current-revision document labels, in
  timeline order) and a real `Person` shape in `ViewerNeighborsRepository` (faces with assignment
  1–3, deduplicated by media via `IN`). At the time, reverse-ranked text search, Things, Find similar
  and a wardrobe item were left `Single` because relevance ordering needed a frozen result context
  owned by the search pipeline. That follow-up landed on 14 November: search, Things, Find similar,
  in-place People/Folders/Collections and collection sort now page their own order. See
  [`viewer-paging-matrix-2026-11-14.md`](viewer-paging-matrix-2026-11-14.md); wardrobe and
  single-item tasks remain deliberately single.
- **Test:** `RootNavigationTest.everyDurableBrowsingSurfaceOpensAPageableOrigin`,
  `ViewerNeighborsTest.documentsAndAPersonPageThroughTheirRealCatalogOrder` (documents and a person
  with two faces in one photo page once, in timeline order).

### 3.2 People lost its scroll after a person page

- **Repro:** People → scroll to a lower row → open a person → Back. The grid was at the top again.
- **Root cause:** the in-place person page and the root grid share one composition slot (`when`
  branch). When the root leaves composition its `rememberLazyGridState` is forgotten; it is not a
  Navigation entry, so no entry `SaveableStateHolder` saved it.
- **Fix:** the in-place page stack is wrapped in a `rememberSaveableStateHolder` keyed by page
  identity (`root`, `person:<id>`, `review:<id>`, `choose-me`). The root's grid scroll, search
  query, hidden filter and cover selection are saved on push and restored on pop, rotation and
  process death. List-detail already keeps the root composed, so it is unchanged.
- **Test:** `PeopleRootScrollRestoreTest` (Compose; scroll to row 12, push a page, pop, row 12 is
  still the visible row).

### 3.3 Return scroll was flush against the status bar

- **Root cause:** `revealOnReturn` issued `requestScrollToItem(index, 0)`. Offset 0 is the viewport
  top, which is the window top: the settled row was under the status bar. A later attempt used a
  12 dp margin, which left the **previous** row's bottom 21 px below the bar (a clipped sliver),
  even though the settled row was technically at 205 px.
- **Fix:** the reveal margin is now **one grid gutter** (4 dp = 11 px at 420 dpi). With
  `targetTop = statusBar + gutter`, the previous row's bottom is exactly the status-bar edge
  (173 px on the Pixel 9), so it cannot show a clipped sliver below the bar. The settled row's top
  is 184 px: below the inset with a deliberate gutter.
- **Deterministic close:** the viewer flies only when the settled tile is already **at rest** on
  that line, or when it is the photo the viewer opened at. In every other case (the settle follow
  has not landed, the tile is elsewhere, or the target is missing) it hides nothing, fades, and the
  host scrolls the grid to the settled row underneath the fade. A late follow is cancelled by that
  request, so it cannot move the grid after the landing. This covers a fast swipe-and-close.
- **Tests:** `ViewerReturnTest.theRevealMarginIsOneGutterSoThePreviousRowStaysBehindTheBar`,
  `GridReturnOffsetTest` (both `scrollToItem` and `requestScrollToItem` put a row below the top for
  a negative offset), and `ViewerReturnTargetTest.closingFromAnOffRestTileFadesAndClearsWithoutAskingForARect`.

### 3.4 Root reselect was a dead tap

- **Root cause:** both dock variants wrapped `onSelect` in `if (!selected)`, so the active tab never
  called back at all.
- **Fix:** the dock always reports the tap; `selectRoot` turns a same-root tap into a `RootReselect`
  token consumed by that root (`RootReselect(index, token)`). Nothing is added to the stack.
- **Test:** `RootNavigationTest.tappingTheActiveRootIsAReselectNotADeadTap`.

### 3.5 Viewer chrome lost contrast on bright photos

- **Fix:** a constant quiet canvas fade under the top chrome and a lighter one under the action bar
  (`ViewerTopScrim`, `ViewerBottomScrim`). It uses `colors.canvas`, so it is a dark scrim in Umber
  night and an ivory veil in the light viewer, and both the light and dark chrome keep their
  designed ink. It rides `chromeAlpha`, so it exists exactly while chrome does, including on white,
  sky, panorama and dark photos. No blur, no sampling, no new colour; reduced motion snaps with the
  chrome.

### 3.6 The About version feedback appeared under the status bar

- **Repro:** About Gallery → tap Version three times. "4 more taps to open Labs" appeared over the
  status icons.
- **Root cause:** `SettingsOverlays` placed the snackbar host in `Box(Modifier.fillMaxWidth())`
  with no size or alignment, so it was laid out at the parent Box's top-start; the host's
  `BottomCenter` alignment then referred to that shallow box at the top of the screen.
- **Fix:** a full-size host Box with the snackbar at `BottomCenter`, `navigationBarsPadding()` and
  the existing 72 dp dock clearance. Editor and video-editor snackbars also gained
  `navigationBarsPadding()`; the onboarding AI consent feedback does the same.
- **Test:** device (the toast's position is the assertion); `LumaRootScaffoldTest` covers the
  central snackbar placement for root screens.

### 3.7 Viewer open pre-shift

- **Repro:** All → tap a photo in the left, middle or right column. The opening image drifts
  slightly sideways before the grow.
- **Investigation:** the flight is `lerp(tileSnapshot, heldSnapshot, p)` with the layer's pivot at
  the fit box's top-left. For a tile that is a centre crop, `tileSnapshot` is exactly the tile,
  including its centre; the clip's local centre is the fit box centre, so the interpolated centre
  moves linearly from the tile centre to the fit centre. The new `PhotoSnapshotTest` cases pin that:
  a centred target is a pure grow and an off-centre target moves monotonically with no pre-shift.
  A lateral drift therefore requires the **tile rect** or the **fit rect supplied at t=0** to differ
  from the pixels on screen.
- **Instrumentation and result:** temporary `LumaFlight` logs printed `fit`, `tile`,
  `rootOffset`, `contentStart`, item offset/size and the per-frame centre; the logs and the
  `GridBoundsTest` measurement both showed the tile rect was short by the grid's content padding.
  The flight itself was centre-exact — `PhotoSnapshotTest` now pins that a centred target is a pure
  grow and an off-centre target moves monotonically (the clip's local centre is always the fit
  centre, so the centre path is linear). The mismatch was only the **tile rect**:
  `AllFirstGridState.boundsOf` used `grid position in root + LazyGridItemInfo.offset`, but item
  offsets start at the grid's **content**, excluding `contentPadding`. The grid pads its start by
  `OUTER_INSET + safe start` (8dp on the phone), so every flight began 8dp (21px) to the left of the
  tile it was hiding, then travelled back to the fit centre as it grew: the reported left pre-shift,
  identical in every column because the padding is constant. (The logs were removed after the
  measurement.)
- **Fix:** `AllFirstGridState.contentStart` is written in the same `onGloballyPositioned` as
  `rootOffset` from the live `contentPadding` and layout direction. `boundsOf`/`bounds` add it, so
  the first frame is exactly over the tile. The same rect is used for the hole, the open flight and
  the close flight, so all three agree. `GridBoundsTest` lays out a real `LazyVerticalGrid` with
  padding and asserts `root + padding + itemOffset == the cell's measured bounds`.
- **Regression test:** `GridBoundsTest.tileRectIsRootPlusContentPaddingPlusItemOffset` and the
  centre/monotonicity cases in `PhotoSnapshotTest`.

### 3.8 Hole lifecycle

- **Repro:** after a swipe-down dismiss, a tile could stay blank.
- **Two root causes, verified in the code:**
  1. `MediaTileNode` sets `shouldAutoInvalidate = false` (it records its own image layer), so a
     draw-only read of the hole is **not** observed. `setHidden(null)` changed the state but did
     not invalidate the tile's draw; the tile stayed blank until some unrelated redraw.
  2. The viewer entry had no dispose-time clear. `onClosed` covered the animated exits, but a pop
     or disposal by any other route (a host pop, system back handled by the nav host, recreation)
     skipped it and left the hole set.
- **Fix:** `AllFirstGridState.hiddenMediaId` is exposed as `State<Long?>`; each `MediaCell` reads it
  in composition and keys its hidden lambda on the value, so opening/clearing the hole recomposes
  the visible cell and the node's `update` invalidates draw. `TimelineGrid` takes the state, not a
  draw-only lambda. A `ViewerHole` owns the single id for the viewer entry: opening hides the
  tapped photo, a close after paging replaces it with the settled photo (so the tapped one returns),
  a null target clears, `onClosed` clears, and a `DisposableEffect` clears on dispose for every
  other exit. A cancelled drag changes nothing.
- **Tests:** `ViewerHoleTest` (opened → settled replacement, null target, idempotent landing/dispose,
  no target), `ViewerReturnTargetTest.disposingTheViewerEntryClearsTheHoleEvenWithoutAClose`, and
  `ViewerReturnTargetTest.closingFromAnOffRestTileFadesAndClearsWithoutAskingForARect`.

### 3.9 Adjacent findings

- Explore read `WindowInsets.navigationBars` and drew its own dock; it now uses
  `LumaRootScaffold` (dock, clearance, safe horizontal insets) like All and Folders.
- Root content is still allowed to scroll under the status bar; the header owns the top inset and
  programmatic landings now leave the reveal margin. The design system documents this as the root
  class in §1.
- Sheets already clear the navigation inset in `LumaBottomSheet`; no footer reaches the status bar
  because sheets are bottom-anchored. Tall-sheet top clipping at very large font scale remains a
  design task (the content is not scrollable today).

## 4. Verification status and what still needs a device

Built and tested on this checkout: `:app:assembleDebug` passes, and the affected suites pass
(`core:designsystem`, `feature:all`, `feature:viewer`, `feature:people`, `feature:folders`,
`feature:search`, `feature:settings`, `core:data`, `:app`). The final APK was **not** installed in
this pass: the owner is using the Pixel 9. The following device checks remain open:

- The viewer-open trace on the final build: tap left/middle/right columns at 3 and 7 columns; the
  first frame should sit exactly on the tile with no lateral step.
- Returns after swiping far at 3 and 7 columns, a settled photo at the top edge, and the last row.
- Gesture gates in every state: loading, empty, permission, grid, detail, picker, selection,
  viewer, sheet, Explore Edit, RTL.
- Both viewer themes over a white sky, a document scan, a panorama and a dark photo.
- Font scale 2.0 and TalkBack for the dock reselect and the 48 dp targets. The swipe itself has no
  announcement by design (the dock is the accessible equivalent).
