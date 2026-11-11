# Viewer (`:feature:viewer`)

Current status: [project state](../project-state.md), [verification ledger](../development/verification-ledger.md) and [roadmap](../roadmap.md) govern implementation and qualification. The 9/11 October integration sections and 119-test result are historical evidence, not a current whole-Viewer pass.

## 1. What it does
Full-screen photo/video viewer ([spec 09](../spec.md)). It pages through the opening All/folder/manual-collection order and supports zoom, pan and fling, tiled decoding for huge images, a single shared video decoder, the lens open/close and drag-to-dismiss. Details is the "Story" sheet on phones and a side pane in larger windows, with people corrections, edits and AI info ([viewer-details.md](../design/viewer-details.md)).

## 2. Entry points
| API | File |
|---|---|
| `ViewerRoute(mediaId, details, origin)`, `ViewerScreen(..., origin)` | `ViewerNavigation.kt`, `ViewerOriginSerializer.kt` |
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
- **Understand this photo now** (`DetailsActions.understandNow`) is whole-image understanding, not face analysis. `ViewerViewModel` owns `PhotoUnderstandingController`, which asks `MlGateway.understandImage` for one `IndexSpace.Visual` item at the supported viewport (C1) priority. It never reads the People/faces switch: understanding works with face grouping off. The sheet renders `Idle / Queued / Working / Done / Failed(reason) / NeedsConsent / NeedsModel`. Queueing is never "understood"; `Done` appears only when `MlGateway.observeImageIndexed` sees the committed `model:revision` identity in the catalog.
- The settled-photo callback cancels the previous photo's observation. Swiping, leaving the viewer or revoking understanding consent stops observation; a durable plan already in the ledger is not deleted, and its eventual completion can only appear when that photo is observed again.
- `NeedsConsent` / `NeedsModel` show a snackbar with **Open AI settings** and an inline chip in the People panel. `:app` pushes `SettingsRoute(highlightKey = "ai.understand_enabled", from = "Viewer")` over the Viewer entry; Back restores the same entry and the settled photo (`pager.currentId`), not the route's opening id.
- Layout classes: `Portrait` (phone portrait and Medium), `Landscape` (end-edge action column plus a 320dp pane) and `Expanded` (floating pill plus a 360dp pushing pane), per [adaptive-layouts.md](../design/adaptive-layouts.md). Motion: [motion.md](../design/motion.md).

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

## 5. Performance contracts
- Zoom, drag, `p`, open progress, pane shift and the playhead are read only in `graphicsLayer`, layout or draw lambdas. Composition reads only coarse flags: phase, chrome shown, details open, layout class.
- Pixels arrive through `ViewerPhotoNode`, which invalidates draw only. Tiles are planned only when zoom settles, and the tile cache has a byte budget (an LRU).
- Gesture callbacks write float state only. Details drags are coalesced by `DragPump`.
- Pager keys are media ids. Trimming or prepending never remounts the current page.
- Details are collected only while engaged (`DetailsHost`), merged and mapped on `Default`, with a distinct output.
- All decode, database and EXIF work happens in loaders and repositories on IO. Nothing runs on Main except drawing.
- There is one video decoder in total. Neighbouring pages show posters only.

## 6. How to extend
- **Details row:** add a key to `Keys` and a section to `sectionsFor`, a composable in `DetailsSheet.kt`, copy in `DetailsCopy`, a field on the UI `MediaDetails`, a mapping in `storyDetails`, and a test in `DetailsMapperTest` / `DetailsCopyTest`.
- **Details command:** add it to `DetailsActions`, then to `None` and `FakeDetailsActions`. Implement it in `ViewerViewModel`, and add a `NoticeKind`, a string and a branch in `noticeText`.
- **Hand-off:** add a `ViewerDestination` subtype and map it in `:app`.
- **Another collection** (folder, person, search): implement `ViewerMediaSource` and select it from a route field. This needs bidirectional keyset paging in `:core:data`.
- **Shortcut:** add it to `onKeyEvent` in `ViewerContent`.

## 7. Wiring
- **Route** in `app/navigation/LumaNavDisplay.kt`:
  ```kotlin
  entry<ViewerRoute> { key ->
      ViewerScreen(
          mediaId = MediaId(key.mediaId), openDetails = key.details,
          onBack = { backStack.removeLastOrNull() },
          onNavigate = { d -> if (d is ViewerDestination.Editor) backStack.add(EditorRoute(d.mediaId.value)) },
          onOpenAiSetup = { backStack.add(SettingsRoute(highlightKey = "ai.understand_enabled", from = "Viewer")) },
      )
  }
  ```
  Edit (from the bar and from Details › Edits) arrives as `ViewerDestination.Editor`. There is no `onEdit` parameter. Settings is pushed above the Viewer entry, so Back restores the same Viewer entry, pager window and settled photo.
- **Shared element:** the grid only shows through the fading canvas if :app keeps All composed under the viewer (an overlay scene strategy) and turns NavDisplay transitions off for this entry. All then supplies a `ViewerReturnTarget` (`boundsOf` in root px, `ensureVisible`, `setHidden`). Without that, pass `null` and the viewer fades in place.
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
