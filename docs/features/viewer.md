# Viewer (`:feature:viewer`)

Current status: [project state](../project-state.md), [verification ledger](../development/verification-ledger.md) and [roadmap](../roadmap.md) govern implementation and qualification. The 9/11 October integration sections and 119-test result are historical evidence, not a current whole-Viewer pass.

## 1. What it does
Full-screen photo/video viewer ([spec 09](../spec.md)). It pages through the opening All/folder/manual-collection order and supports zoom, pan and fling, tiled decoding for huge images, a single shared video decoder, the lens open/close and drag-to-dismiss. Details is the "Story" sheet on phones and a side pane in larger windows, with people corrections, edits and AI info ([viewer-details.md](../design/viewer-details.md)).

## 2. Entry points
| API | File |
|---|---|
| `ViewerRoute(mediaId, details, origin, selecting)`, `ViewerScreen(..., origin, selecting, selection, onMediaGone, onCurrentChanged, onCloseStarted)` | `ViewerNavigation.kt`, `ViewerOriginSerializer.kt` |
| `ViewerSelection` (the grid's selection, host-wired) | `ViewerSelection.kt` |
| `ViewerDestination` (hand-offs), `ViewerNotice` / `NoticeKind` / `UndoRef` (snackbars) | `ViewerContract.kt` |
| `ViewerContent(...)` (stateless, used by previews and tests), `ViewerLayout` | `ViewerContent.kt` |
| `ViewerReturnTarget` (grid tile bounds by id) | `transition/ViewerMotion.kt` |
| `ViewerDetailsSource`, `DetailsActions`, `ViewerDetailsLayer`, `ViewerDetailsPane` | `details/` |
| Fakes: `FakeViewerMediaSource`, `FakeFavoritesRepository`, `FakeDetailsActions`, `FakeViewerDetailsSource` | `fake/`, `details/ViewerDetailsSource.kt` |

## 3. How it works
```
ViewerMediaSource ─item/neighbours/mutations─▶ ViewerPagerController ─window─▶ HorizontalPager ─▶ ViewerPage
FavoritesRepository ─observeIsFavorite──────────┘    (in ViewerViewModel)        ├ ViewerPhoto: thumb → preview → tiles
                                                                                 └ ViewerVideoSurface: shared ViewerPlayer
details, provenance, people, edits, collections, folders, indexing, settings
   ─▶ RepositoryViewerDetailsSource ─▶ storyDetails() ─▶ UI MediaDetails ─▶ DetailsSheet / ViewerDetailsPane
sheet buttons ─▶ DetailsActions (ViewerViewModel) ─▶ repositories ─▶ ViewerNotice ─▶ snackbar (+Undo)
```
- `ViewerWindow` is an immutable, bounded slice of the collection: at most 240 items, loaded 24 at a time, keyed by media id.
- `ViewerMotion` holds the open/close progress, dismiss drag, predictive back and chrome alpha. `ViewerZoomState` is per page. `ViewerDetailsProgress` is the sheet's `p`.
- `details/DetailsMapper.kt` is a pure mapping from repository facts to the sheet model, and `DetailsCopy` writes every sentence.
- **Things and text** come from the catalog, not fixtures: `CatalogMediaDetailsRepository` joins
  `media_objects` and `media_text` on the media row's current revision, so the sheet only shows
  labels and OCR the photo really has right now. `OcrEvidence` marks card/email/phone-like
  substrings for the cautious note; nothing is redacted or hidden automatically.
- **Index this photo for search** (`DetailsActions.understandNow`, labelled "Index this photo for search" in the People panel; formerly "Understand this photo now") is whole-image understanding, not face analysis. `ViewerViewModel` owns `PhotoUnderstandingController`, which asks `MlGateway.understandImage` for one `IndexSpace.Visual` item at the supported viewport (C1) priority. It never reads the People/faces switch: understanding works with face grouping off. The sheet renders `Idle / Queued / Working / Done / Failed(reason) / NeedsConsent / NeedsModel`. Queueing is never "understood"; `Done` appears only when `MlGateway.observeImageIndexed` sees the committed `model:revision` identity in the catalog.
- The settled-photo callback cancels the previous photo's observation. Swiping, leaving the viewer or revoking understanding consent stops observation; a durable plan already in the ledger is not deleted, and its eventual completion can only appear when that photo is observed again.
- `NeedsConsent` / `NeedsModel` show a snackbar with **Open AI settings** and an inline chip in the People panel. `:app` pushes `SettingsRoute(highlightKey = "ai.understand_enabled", from = "Viewer")` over the Viewer entry; Back restores the same entry and the settled photo (`pager.currentId`), not the route's opening id.
- Layout classes: `Portrait` (phone portrait and Medium), `Landscape` (end-edge action column plus a 320dp pane) and `Expanded` (floating pill plus a 360dp pushing pane), per [adaptive-layouts.md](../design/adaptive-layouts.md). Motion: [motion.md](../design/motion.md).
- **Photo develop:** the first frame is the grid's cached thumbnail. The pipeline stores the
  **whole frame** at the source's aspect ratio, sized by its short side with a bounded area
  (4x the square cell, `MAX_AREA_RATIO` in `core/imageloading/ThumbnailFrame.kt`), so the
  placeholder is drawn contain-fitted at the same rect as the screen preview
  (`image/ThumbPlacement.kt`) and the develop is a focus pull over one picture, never a crop that
  jumps to a different one. Extreme panoramas shrink both sides together, so the aspect stays true.
  The preview crossfades over it
  (`DEVELOP_FROM_THUMB_MS`, 160ms). Nothing waits for the decode, and a cold photo simply holds the
  softer frame longer.
- **Pager anchoring is by media id, never by page number** (`pager/ViewerPagerAnchor.kt`). The
  window starts as the opened item and grows in front of it, which moves the anchor's index without
  moving the pager; a window change re-anchors before any page can be adopted, and only a page the
  user settled on (never the collector's first value, never our own `scrollToPage`) may replace the
  anchor. Share, Edit and More resolve the photo from that same anchor at click time, so a swipe
  followed by Share sends the photo on screen.
- **Settled-photo continuity on close** (`onCurrentChanged` + `onCloseStarted`). Every settled page
  is reported once (`onCurrentChanged`), and `:app` keeps the last id for that viewer entry. When the
  close animation starts, `onCloseStarted` fires before the canvas fades, which is when `:app` hands
  the id to the grid under the viewer: All resolves it through its layout and scrolls once, so the
  grid is already on the last-read photo when it becomes visible. Nothing scrolls per swipe, and a
  photo deleted while reading falls back to the neighbour the pager already adopted (or leaves the
  grid alone if it is gone).
- **Selection context** (`selecting` on `ViewerRoute`): opened from a selected tile's expand
  affordance or the selection bar's **Open** action, the viewer shows a persistent on-media
  **Select / Deselect** pill under the top bar
  (`chrome/ViewerSelectionPill.kt`). It reflects the current photo, follows the pager, and stays
  even when the selection empties, because the grid underneath keeps selection mode (`sticky`) until
  the cross or Back closes it. The host wires `ViewerSelection` to the grid's `SelectionState`
  (`:app` adapter), so features still never depend on each other; a photo deleted elsewhere is
  reported through `onItemGone` and pruned from the selection.

## 4. Decisions & why
| Decision | Why | Rejected |
|---|---|---|
| Own snapshot transforms for open/close | Close flies home from any zoom, drag or back-gesture state | `lumaSharedMedia` bounds morph, which can't start mid-gesture |
| Feature-local UI `MediaDetails` built by a pure mapper | Copy rules are unit-testable on the JVM, and repositories stay free of presentation | Rendering `core.model.MediaDetails` directly |
| Commands run on the ViewModel scope; results come back as notices | Corrections and reverts finish even if the user leaves at once, and the sheet is never rebuilt | Launching from composable scopes |
| Catalog `mutations` (`LibrarySync.version`) drive deletion and refresh | One indexed row read per change | Observing details for every settled page, which costs an EXIF read |
| Info is a side pane in landscape | The 384dp print band doesn't fit a 412dp-tall window | The sheet in landscape |
| TextureView for video | Follows the graphicsLayer scale and alpha during dismiss | SurfaceView |
| Whole-image "Understand now" uses `MlGateway` directly | Visual understanding is independent of People consent, and the catalog identity is the only honest completion signal | Reusing `PeopleRepository.analyzeNow` (face-only) or a timer |
| Understanding status is per settled photo and observation is cancelled on switch | A completion for another photo can never appear as this photo's result | A global spinner or app-wide snackbar |
| Setup blockers return through the Viewer entry | Consent/model fixes must land back on the exact photo and origin | Replacing the back stack or resetting the pager |
| Layout class from `derivedStateOf` over the window size | A resize inside one class recomposes nothing | `BoxWithConstraints` |
| Whole-frame thumbnails (aspect preserved, short side = cell) | The viewer's placeholder must be the same picture as the preview at the same geometry; a square crop stood in for a different image and flashed on open. The grid still centre-crops, so its sharpness is unchanged | Keeping the square crop and letterboxing it inside the photo box (still the wrong picture), or stretching edge strips into the bands (fabricated content) |
| Pager anchored by media id with an explicit adoption guard | The window grows in front of the anchor; a page number is not an identity. Only a user settle may move the anchor | Adopting `settledPage` unconditionally (opened a neighbour), or trusting `rememberPagerState(initialPage)` alone (stale after the first prepend) |
| Viewer selection via a host-wired `ViewerSelection` | Features never depend on each other, and the grid under the overlay owns the real selection | Passing `SelectionState` into `:feature:viewer`, or duplicating selection inside the viewer |
| The settled photo is returned from the close-start hook, not `onBack` | `onBack` runs after the close lands, when the grid is already visible, so a scroll there would be seen. The close-start hook fires before the canvas fades and covers every path (Back, predictive-back commit, drag-to-dismiss, Escape) | Scrolling the hidden grid on every settle; a per-swipe `ensureVisible`; moving the scroll into `onBack` |

## 5. Performance contracts
- Zoom, drag, `p`, open progress, pane shift and the playhead are read only in `graphicsLayer`, layout or draw lambdas. Composition reads only coarse flags: phase, chrome shown, details open, layout class.
- Pixels arrive through `ViewerPhotoNode`, which invalidates draw only. Tiles are planned only when zoom settles, and the tile cache has a byte budget (an LRU).
- Gesture callbacks write float state only. Details drags are coalesced by `DragPump`.
- Pager keys are media ids. Trimming or prepending never remounts the current page.
- A swipe reports the settled id (a state write on the viewer entry) but never touches the grid.
  The one grid scroll per close is a `requestScrollToItem` resolved from two indexed reads; no
  block load and no composition of the covered grid.
- Thumbnails are sized by their short side with a bounded area (4x the square cell,
  `ThumbnailFrame.MAX_AREA_RATIO`), so a whole-frame placeholder costs at most that budget and
  extreme panoramas keep their true aspect instead of being squashed; the memory cache
  stays byte-bounded (`CacheBudgets`), and the disk format tag (`_f2`) invalidates the old squares
  instead of misreading them.
- Details are collected only while engaged (`DetailsHost`), merged and mapped on `Default`, with a distinct output.
- All decode, database and EXIF work happens in loaders and repositories on IO. Nothing runs on Main except drawing.
- There is one video decoder in total. Neighbouring pages show posters only.

## 6. How to extend
- **Details row:** add a key to `Keys` and a section to `sectionsFor`, a composable in `DetailsSheet.kt`, copy in `DetailsCopy`, a field on the UI `MediaDetails`, a mapping in `storyDetails`, and a test in `DetailsMapperTest` / `DetailsCopyTest`.
- **Details command:** add it to `DetailsActions`, then to `None` and `FakeDetailsActions`. Implement it in `ViewerViewModel`, and add a `NoticeKind`, a string and a branch in `noticeText`.
- **Hand-off:** add a `ViewerDestination` subtype and map it in `:app`.
- **Another collection** (folder, person, search): implement `ViewerMediaSource` and select it from a route field. This needs bidirectional keyset paging in `:core:data`.
- **Shortcut:** add it to `onKeyEvent` in `ViewerContent`. Current map: Left/Right page, `F`
  favourite, `E` edit, `I` info, `Esc` close, and `S` toggles the current photo's selection when the
  viewer was opened in selection context.

## 7. Wiring
- **Route** in `app/navigation/LumaNavDisplay.kt`:
  ```kotlin
  entry<ViewerRoute> { key ->
      val memory = rememberSaveable(saver = ViewerReturnMemory.saver(key.mediaId) { settled ->
          // Only All, directly under the viewer, can honour it.
          if (backStack.size >= 2 && backStack[backStack.lastIndex - 1] is AllRoute) {
              viewerReturn = ViewerReturnRequest(key.mediaId, settled)
          }
      }) { ViewerReturnMemory(key.mediaId, requestReturn) }
      ViewerScreen(
          mediaId = MediaId(key.mediaId), openDetails = key.details,
          onBack = { backStack.removeLastOrNull() },
          onCurrentChanged = { memory.onSettled(it.value) },
          onCloseStarted = memory::onClosing,
          onNavigate = { d -> if (d is ViewerDestination.Editor) backStack.add(EditorRoute(d.mediaId.value)) },
          onOpenAiSetup = { backStack.add(SettingsRoute(highlightKey = "ai.understand_enabled", from = "Viewer")) },
      )
  }
  ```
  All then receives `viewerReturn`/`onViewerReturnHandled` and resolves the id once through its own
  layout. `onCloseStarted` fires before the canvas fades, so the grid is positioned while covered.
  Edit (from the bar and from Details › Edits) arrives as `ViewerDestination.Editor`. There is no
  `onEdit` parameter. Settings is pushed above the Viewer entry, so Back restores the same Viewer entry, pager window and settled photo.
- **Shared element:** the grid only shows through the fading canvas if :app keeps All composed under the viewer (an overlay scene strategy) and turns NavDisplay transitions off for this entry. All then supplies a `ViewerReturnTarget` (`boundsOf` in root px, `ensureVisible`, `setHidden`). Without that, pass `null` and the viewer fades in place. That flight is deliberately **not** wired yet: the settled-photo return above is the cheap continuity fix, and the tile-bounds handle is a separate, riskier change.
- **Contributed here:** `CatalogViewerMediaSource` (bound as `ViewerMediaSource`), `PlatformViewerImageLoader` (`ViewerImageLoader`), `RepositoryViewerDetailsSource` (`ViewerDetailsSource`), and `ViewerViewModel` through `@ContributesIntoMap`.
- **Consumed** (AppScope):
  - From `:core:data` api: `FavoritesRepository`, `MediaDetailsRepository`, `EditRepository`, `PeopleRepository`, `ProvenanceRepository`, `CollectionsRepository`, `FoldersRepository`, `IndexingStatusSource`.
  - From `:core:data`: `TimelineRepository`, `MediaRepository`, `LibrarySync`.
  - `SettingsStore` from `:core:preferences`, `ThumbnailPipeline` from `:core:imageloading`.
  - From the app graph: `Context` and the `@Dispatcher(IO)` / `@Dispatcher(Default)` dispatchers.
- **Build:** `feature/viewer/build.gradle.kts` adds `projects.core.preferences`. `:core:preferences` must stay a direct `:app` dependency. No version-catalog changes.

## 8. Gotchas & TODOs
- **Integration:** production catalog and details adapters are implemented; current full-flow qualification remains open in the [roadmap](../roadmap.md).
- **Understanding truth:** `Accepted` means one Visual item was queued, never that a model is downloaded, loaded, ran, or that the photo is indexed. `Done` requires the catalog's committed identity for the current revision. `RuntimeUnavailable` is a setup/runtime fact; it is not an inference failure with a result.
- **Device qualification:** no physical-device image-inference or model-quality claim is made here. Missing consent and an unverified pack (including a complete `.part`) route to Settings; the action must not be used to imply the search pack is installed.

- **Theme:** when Viewer background is "dark" (the default) and the app theme is light, the whole viewer, chrome included, switches to Umber night.
- **Paging:** bounded origin paging supports All sort, physical folders and manual collections. Person/Single and live or task results without a durable ordered context remain single-photo contexts; broader result-order continuity remains open.
- **TODO, no API yet:**
  - point-to-find (Find similar / Add to wardrobe)
  - things, text and similar-shot data
  - Download original
  - copy for the opt-in AI classifier
- **TODO, UI not built:**
  - the date-adjust and edit-location sheets
  - manual face Tag
  - OCR Select text and Share safely
  - tabletop and book postures
  - `#ai` / `#edits` deep-link sections
  - hover arrows
- **TODO, behaviour gaps:**
  - Share sends the original, so "Remove location" isn't applied yet (private share)
  - video mute isn't persisted
- **Hand-off URLs:** the URLs in `details/DetailsSheets.kt` need product confirmation.

## 9. Tests
Viewer tests are in `feature/viewer/src/test` (Robolectric + Roborazzi), with goldens in `src/test/snapshots`; the app route test is in `app/src/test`.

| Test | Covers |
|---|---|
| `pager/ViewerPagerControllerTest`, `ViewerWindowTest` | Window loading and trimming; favourites, including optimistic flips and failures; deletion and refresh |
| `details/DetailsMapperTest`, `CatalogDetailsTest`, `DetailsCopyTest` | Repository-to-story mapping and the sentence rules |
| `details/PhotoUnderstandingControllerTest`, `UnderstandingCopyTest` | Accepted waits for committed identity before Done; consent/model/runtime failures; consent revocation; switching photo cancels the old observation; copy never claims understanding while queued |
| `app/navigation/ViewerAiSetupNavigationTest` | Settings is pushed over the exact Viewer entry; Back restores that same entry |
| `zoom/*`, `image/TileMathTest`, `TileLruTest`, `transition/PhotoSnapshotTest`, `video/VideoTimeTest` | Gesture, tile and transition maths |
| `image/ThumbPlacementTest` | The placeholder is the whole frame, contain-fitted and centred; a disagreeing aspect is letterboxed, never stretched |
| `pager/ViewerPagerAnchorTest` | Prepend-while-open re-anchors by id, the first observation never adopts, a user settle does, and the share target follows the settled page |
| `app/navigation/ViewerReturnMemoryTest` | Swipes only record the settled photo; the close asks for it exactly once; two stacked viewers keep their own target; the saved settle survives restore |
| `pager/ViewerPagerControllerTest` | Window growth/removal, favourites, and `onItemGone` for selection pruning |
| `ViewerScreenshotTest`, `ViewerAdaptiveScreenshotTest` | Portrait, landscape, Expanded and the pane, in light and dark |
| `details/ViewerDetailsScreenshotTest`, `DetailsPaneScreenshotTest` | Sheet, pane and correction sheets |
| `image/ViewerPhotoScreenshotTest`, `video/ViewerVideoScreenshotTest` | Progressive photo and video controls |

Run them with `./gradlew :feature:viewer:testDebugUnitTest`, and record goldens with `:feature:viewer:recordRoborazziDebug`.

## Integration update (9 October 2026)

App now maps ViewerDestination callbacks to Editor, Person, Folder, Sources and wardrobe routes and gives Viewer its Back callback and details deep-link flag. A Navigation3 OverlayScene preserves the originating entry, including its rail inset. Actual tile-bound return targets remain unexposed by All. AAPT failures in viewer string resources were caused by unescaped ASCII apostrophes; they are escaped without changing displayed copy.

ViewerViewModel explicitly contributes binding<ViewModel>() alongside its details action interface.

Viewer overlay eligibility uses public NavEntry metadata (luma.viewer.overlay), so originating entries remain composed without accessing the private route key. Playback commands use updateMuted to avoid the isMuted property setter signature.

Shutter reciprocal denominators use localized digits without thousands grouping (1/1250 s); other counts and dimensions retain their normal locale grouping. Existing hero/copy tests reproduce the former 1/1,250 s formatting defect.


## Viewer copy and test scheduling corrections (11 October 2026)

Shutter reciprocal denominators retain locale digits without grouping (1/1250 s). Pager tests use a drainable StandardTestDispatcher scope parented to backgroundScope so finite collector work completes before assertions. Existing behavior assertions are unchanged. Build 23 passed all 119 Viewer tests.

## Origin paging integration (11 October 2026, verification pending)

`core.model.ViewerOrigin` records All sort, physical folder plus sort, manual collection, Person or Single. A viewer-local wire serializer keeps serialization dependencies out of core:model. `ViewerPagerController` retains its origin per entry; the catalog source is stateless, so overlapping entries cannot change one another's scope. All and Folder callbacks capture the current grid sort at the tap.

`CatalogViewerNeighborsRepository` uses an indexed anchor read in the same origin, a strict directional keyset LIMIT (capped at 48), and one bounded batch of full media records inside a read transaction. Before queries read nearest-first ascending and reverse the bounded result into display order; equal timestamps use ID ties. All includes day in its ordering; folders intentionally permit excluded-but-accessible photos, matching their grid; manual collections follow mirrored membership keys. There is no full-library materialization, offset walk or fallback to All.

Person and task results without a durable ordered context show the selected photo only. Live collections likewise have no manual membership traversal. Search/Find Similar need a durable frozen result order; person bidirectional paging and returning the newly settled photo as a grid scroll anchor remain unfinished. Existing originating grid composition/scroll remains retained by the overlay. See the [current roadmap](../roadmap.md) for remaining origin continuity work and the [verification ledger](../development/verification-ledger.md) for recorded evidence.

## 11 November 2026 — whole-image action

"Understand this photo now" now queues one Visual viewport item through `MlGateway.understandImage`
and observes the catalog's committed identity for the current revision; consent/model gaps open
Settings AI over the Viewer entry so Back returns to the same photo. Compile + full `feature:viewer`
and `core:data` suites passed. Not yet exercised end-to-end on device against a real inference
result.

## Video and People-panel polish (11 November 2026)

Small UI/copy corrections on top of the video-editor entry and the thumbnail-placeholder fix. No
identity or model-quality claim is made, and the details mapping still derives everything from
repository facts.

**Video Edit entry.** The viewer keeps the label **Edit** for clips. It opens
`ViewerDestination.VideoEditor`, which `:app` maps to `VideoEditorRoute`, and that screen titles
itself **Trim video** (Cancel / Trim video / Export). The label is deliberately not "Edit video":
the phone-landscape action column is a fixed 64 dp wide (`ViewerActionColumn`), so a longer label
would ellipsize in exactly the layout where the entry is hardest to find. Confirming the wording and
the one-tap path is a device check.

**People panel copy.** The panel reports the face pass only: "People appear once Gallery scans this
photo. 4,200 of 8,240 photos scanned for people." The remote-original line no longer says
"understood" (it now says "downloaded and scanned on this phone"); "understood" is reserved for the
visual index. The panel's action queues one `IndexSpace.Visual` item, not a face scan, so its label
is now **Index this photo for search** (`details_understand_now`; the key is kept for history). The
existing `UnderstandingNote` still says Queued / Working / "Visual index saved on this phone" and
never claims understanding early.

**Videos have no People section without indexed frames.** `DetailsMapper.peopleFacts` returns the
new `PeopleFacts.NotApplicable` for a video whose faces are empty, so the sheet omits the section
instead of showing a photo-scan coverage panel about a clip. A video with indexed faces still maps to
`PeopleFacts.Found`. This follows `viewer-details.md` §10 ("no People row unless indexed frames
exist"). The design doc's §5.6 still prints the older "photos understood" sentence and the old action
label; it is outside this change's file ownership and should be reconciled by its owner.

**Hidden chrome stops the video control loops.** The video controls are now given
`visible = interactive`, so tapping the photo to hide chrome stops the rail's per-frame draw
invalidation *and* the 4 Hz elapsed-time sampling. Both restart with the chrome and write the current
second immediately. Playback itself is untouched.

Checked and unchanged: the video controls row (56 dp) fits the portrait docked bar and the landscape
bottom-start column with the date caption; the elapsed/total slots are measured from a tabular
template so numbers never shift; the details sheet scrolls as one column, so long video spec lines do
not clip. At font scale 2.0 on a narrow window the time slots plus two icon buttons leave the scrub
rail very short — a device/accessibility walk item, not a layout bug fixed here.

Tests: `DetailsCopyTest.peoplePanelSaysScannedNotUnderstood` (no "understood", `NotApplicable` has no
panel), `DetailsMapperTest.videoWithoutIndexedFramesHasNoPeopleSection`. Device walk still needed for
the video Edit → Trim video round trip, chrome-hidden playback, and the details sheet on a clip.

## 12 November 2026 — emulator walk fixes (details inset, bar icons, Undo placement)

Three defects from the emulator walk ([REPORT.md](../../validation/emulator-2026-11-12/REPORT.md)
F7, F8, F11; screenshots 12/13, 62/63, 70) are fixed in the viewer.

**Details sheet bottom inset (F8, screenshots 12/13).** The navigation/gesture inset is now applied
to the sheet's scroll **viewport** (`Modifier.padding(bottom = inset)` inside the sheet's draw node),
not only to the end of the content. The paper still paints behind the inset, so the surface reaches
the screen edge, while no row is drawn under the gesture handle at the fold. The content keeps its
48dp tail, so the last row (AI info and the footer) rests fully above the bar when scrolled to the
end. `rememberDetailsBottomInsetPx()` takes `max(navigationBars, mandatorySystemGestures)`:
immersive viewing hides the navigation bar and reports 0 while the gesture handle remains, and the
max is stable while the bars come and go on a gesture-navigation device (no layout jump). The side
pane passes the same inset to the same sheet.

**System bar icons (F7, screenshot 70).** `ViewerSystemBars` replaces `ImmersiveSystemBars`. It
still follows the chrome for immersive hide/show, but also sets `isAppearanceLightStatusBars` and
`isAppearanceLightNavigationBars` from the viewer's own theme (`!LumaTheme.colors.isDark`) while the
viewer entry is `RESUMED`, and restores the values captured before the viewer changed them on pause
or dispose. Because the effect lives in `ViewerContent`, the light icons survive predictive back and
drag-to-dismiss and are restored only after the close lands and the entry pops; a screen pushed over
the viewer (Settings) gets the app's own appearance back. It is viewer-local: no other screen
inherits it. The default "Always dark" viewer therefore gets light icons on its black ground; a
viewer that follows a light app theme keeps dark icons.

**Undo reachability (F11, screenshots 62/63).** The viewer's snackbar host moved above the details
sheet, the side pane and More, so an Undo from a details action (revert edits, a people correction)
is not covered while the sheet is open. It keeps the navigation-bar ∪ mandatory-gesture inset and
the 88dp (portrait) / 16dp (pane) bottom clearance. The shared host owns the window:
`LumaDurations.SNACKBAR_UNDO_VISIBLE`
(6s), stretched to the platform accessibility timeout; it is not indefinite. No feature-local
duration is introduced.

Tests: no new goldens. The existing `ViewerScreenshotTest`, `ViewerAdaptiveScreenshotTest` and
`details/ViewerDetailsScreenshotTest` still cover the layouts. Emulator re-check needed: details at
scroll 0 and fully scrolled on a gesture-nav device, the viewer status/nav icons on a light app
theme and after predictive back/drag-to-dismiss, and an Undo from a details action.
