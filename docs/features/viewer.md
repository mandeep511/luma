# :feature:viewer

## 1. What it does
Full-screen photo/video viewer (spec 09): keyed pager over the library, zoom/pan/fling, tiled
decoding for huge images, one shared video decoder, lens open/close and drag-to-dismiss, and the
"Story" details sheet (or a side pane in larger windows) with people corrections, edits and AI info.

## 2. Entry points
| API | Where |
|---|---|
| `ViewerRoute(mediaId, details)`, `ViewerScreen(...)` | `ViewerNavigation.kt` |
| `ViewerDestination`, `ViewerNotice`, `NoticeKind`, `UndoRef` | `ViewerContract.kt` |
| `ViewerContent(...)` (stateless; previews/tests), `ViewerLayout` | `ViewerContent.kt` |
| `ViewerReturnTarget` (grid hand-off) | `transition/ViewerMotion.kt` |
| `ViewerDetailsSource`, `DetailsActions`, `ViewerDetailsLayer`, `ViewerDetailsPane` | `details/` |

Wiring, DI and build changes: [WIRING.md](WIRING.md).

## 3. How it works
```
ViewerMediaSource ──item/neighbours/mutations──▶ ViewerPagerController ──window──▶ HorizontalPager
FavoritesRepository ─observeIsFavorite────────────┘   (ViewModel)                 └ ViewerPage
                                                                                      ├ ViewerPhoto (thumb → preview → tiles)
repos (details, provenance, people, edits,                                            └ ViewerVideoSurface (shared ViewerPlayer)
 collections, folders, indexing, settings) ─▶ RepositoryViewerDetailsSource ─▶ storyDetails() ─▶ MediaDetails (UI) ─▶ DetailsSheet
DetailsSheet buttons ─▶ DetailsActions (ViewerViewModel) ─▶ repos ─▶ ViewerNotice ─▶ snackbar (+Undo)
```
- `ViewerWindow`: immutable bounded slice (≤240 items, loads 24 ahead), keyed by media id.
- `ViewerMotion`: open/close progress, dismiss drag, predictive back, chrome alpha (float states).
- `ViewerZoomState`: per page scale/offset; `ViewerDetailsProgress`: sheet progress `p`.
- `details/DetailsMapper.kt`: pure mapping repo facts → `MediaDetails`; `DetailsCopy` builds every
  sentence. Design: [viewer-details.md](../../docs/design/viewer-details.md),
  [motion.md](../../docs/design/motion.md), [adaptive-layouts.md](../../docs/design/adaptive-layouts.md).

## 4. Decisions & why
| Decision | Why | Rejected |
|---|---|---|
| Own motion (snapshot transforms) instead of `SharedTransitionLayout` | drag-to-dismiss, zoomed close and predictive back fly home from wherever the photo is | `lumaSharedMedia` bounds morph (can't start from a zoomed/dragged state) |
| Feature-local UI `MediaDetails` built by a pure mapper | copy rules unit-testable without Android; repos stay presentation-free | rendering `core.model.MediaDetails` directly |
| Commands on the ViewModel scope, results as notices | corrections/reverts finish if the user leaves; sheet never rebuilt | composable-scope launches |
| Catalog `mutations` signal for deletion/refresh | one indexed row read per change | observing details (EXIF read) per settled page |
| Side pane in landscape and Expanded | 384dp print band doesn't fit a 412dp-high window | sheet in landscape |
| TextureView video surface | follows graphicsLayer scale/alpha during dismiss | SurfaceView |
| Layout class via `derivedStateOf` over window size | resizes inside a class recompose nothing | `BoxWithConstraints` |

## 5. Performance contracts
- Per-frame values (zoom, drag, `p`, open progress, pane shift, playhead) are read only in
  `graphicsLayer`/layout/draw lambdas. Composition reads only coarse flags (phase, chrome shown,
  details open, layout class). A pinch, drag or sheet glide recomposes nothing.
- Pixels land via `ViewerPhotoNode` (draw-only invalidation); tiles plan only when zoom settles.
- Gesture callbacks write float state, never allocate or launch per event (except details
  `dragBy`, which is coalesced in the layer by `DragPump`).
- Pager: stable keys = media id; window trims, never remounts the current page.
- Details: collected only while engaged (`DetailsHost`), mapped on `Default`, distinct output.
- Threading: all decode/DB/EXIF work in loaders/repositories on IO; nothing on Main but drawing.
- One video decoder total; neighbours show posters.

## 6. How to extend
- **New details row**: add a key in `Keys` + section in `sectionsFor`, a composable in
  `DetailsSheet.kt`, copy in `DetailsCopy`, field in UI `MediaDetails`, mapping in `storyDetails`,
  test in `DetailsMapperTest`/`DetailsCopyTest`.
- **New command from details**: add to `DetailsActions` (+ `None`, `FakeDetailsActions`),
  implement in `ViewerViewModel`, add a `NoticeKind` + string + `noticeText` branch.
- **New hand-off**: add a `ViewerDestination` subtype; map it in `:app`.
- **Another collection (folder/person/search)**: implement `ViewerMediaSource` and choose it from a
  route field; needs bidirectional keyset paging in `:core:data`.
- **Keyboard shortcut**: `onKeyEvent` in `ViewerContent`.

## 7. Gotchas and open TODOs
- The `core.data.api` implementations don't exist yet; the graph won't resolve until they do.
- Shared-element return needs :app to keep All composed under the viewer (see WIRING.md).
- `CatalogViewerMediaSource` pages the All timeline only (Taken sort); per-id item reads.
- Not built yet (TODO in code): point-to-find object actions (Find similar / Add to wardrobe; no
  per-photo objects API), date adjust and location edit sheets, manual face Tag, OCR select /
  Share safely, Download original, privacy share honouring "Remove location" (Share sends the
  original), things/text/similar data (no API), opt-in classifier copy, persisted video mute,
  tabletop/book postures, deep-link sections (`#ai`, `#edits`), hover prev/next arrows.
- Hand-off URLs (`DetailsSheets.kt`) need product confirmation.
- `ViewerLayout.Landscape` uses a 320dp pane; spec only fixes 360dp for Expanded.

## 8. Tests (`src/test`, Robolectric + Roborazzi, goldens in `src/test/snapshots`)
| Test | Covers |
|---|---|
| `pager/ViewerPagerControllerTest`, `ViewerWindowTest` | window loading/trim, favourites (optimistic, failure), deletion/refresh |
| `details/DetailsMapperTest`, `CatalogDetailsTest`, `DetailsCopyTest` | repo → story mapping, sentence rules |
| `zoom/*`, `image/TileMathTest`, `TileLruTest`, `transition/PhotoSnapshotTest`, `video/VideoTimeTest` | gesture/tile/transition math |
| `ViewerScreenshotTest`, `ViewerAdaptiveScreenshotTest` | viewer portrait, landscape, Expanded + pane, light/dark |
| `details/ViewerDetailsScreenshotTest`, `DetailsPaneScreenshotTest` | sheet, pane, correction sheets |
| `image/ViewerPhotoScreenshotTest`, `video/ViewerVideoScreenshotTest` | progressive photo, video controls |

Record: `./gradlew :feature:viewer:recordRoborazziDebug`; verify: `verifyRoborazziDebug`.
