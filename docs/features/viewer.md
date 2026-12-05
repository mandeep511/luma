# Viewer (`:feature:viewer`)

Current status: [project state](../project-state.md), [verification ledger](../development/verification-ledger.md) and [roadmap](../roadmap.md) govern implementation and qualification. The 9/11 October integration sections and 119-test result are historical evidence, not a current whole-Viewer pass.

## 1. What it does
Full-screen photo/video viewer ([spec 09](../spec.md)). It pages through the opening All/folder/manual-collection order and supports zoom, pan and fling, tiled decoding for huge images, a single shared video decoder, the lens open/close and drag-to-dismiss. Details is the "Story" sheet on phones and a side pane in larger windows, with people corrections, edits and AI info ([viewer-details.md](../design/viewer-details.md)).

Text selection follows committed OCR for the current photo. A long press without a current read
can request a bounded, consent-gated OCR read for that photo before trying subject segmentation.
Existing geometry remains the immediate path. A failed speculative model load is contained in the
runtime, and point segmentation can try the other installed model if loading the preferred one fails.

## 2. Entry points
| API | File |
|---|---|
| `ViewerRoute(mediaId, details, origin, selecting)`, `ViewerScreen(..., origin, selecting, selection, onMediaGone, onCurrentChanged, onCloseStarted)` | `ViewerNavigation.kt`, `ViewerOriginSerializer.kt` |
| `ViewerSelection` (the grid's selection, host-wired) | `ViewerSelection.kt` |
| `ViewerDestination` (hand-offs), `ViewerNotice` / `NoticeKind` / `UndoRef` (snackbars) | `ViewerContract.kt` |
| `ViewerContent(...)` (stateless, used by previews and tests), `ViewerLayout` | `ViewerContent.kt` |
| `ViewerReturnTarget` (grid tile bounds by id) | `transition/ViewerMotion.kt` |
| `ViewerDetailsSource`, `DetailsActions`, `ViewerDetailsLayer`, `ViewerDetailsPane` | `details/` |
| `CutoutController`, `CutoutUi`, `CutoutPhase` (subject cutout) | `cutout/CutoutController.kt` |
| `TextSelectionController`, `TextUi` (on-photo text selection) | `text/TextSelectionController.kt` |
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
- Interrupted flights capture the displayed transform, clip and opacity before changing direction.
  A drag can catch a growing/closing photo and return it to fit; a disappearing or moved return
  tile cannot snap the photo to fit before closing. Predictive-Back cancellation is owned by a
  cancellable job so a fresh gesture or close cannot receive stale progress writes.
- A neighbour promoted to the settled photo restarts a pending decode in the active lane even
  when its requested size is unchanged. A demoted page yields its active request; completed
  previews are kept. The new photo never queues behind the previous page's preview job.
- **Chrome scrim (14 November 2026).** The date, Back and More sit over the edge-to-edge photo. A constant canvas fade under the top chrome (`ViewerTopScrim`) and a lighter one under the bottom action bar (`ViewerBottomScrim`) keep them legible on white skies, document scans, panoramas and dark photos in both viewer themes. The gradient uses `colors.canvas` (Umber night → a dark scrim; light viewer → an ivory veil), so it is the surface's own material, not a new overlay colour. It rides `chromeAlpha`: shown only while chrome is shown, reduced motion snaps with it. No blur and no per-photo sampling.
- `details/DetailsMapper.kt` is a pure mapping from repository facts to the sheet model, and `DetailsCopy` writes every sentence.
- **First details frame** uses the viewer's in-memory media item for the date, file size,
  dimensions, format and path. The sheet then takes catalog/EXIF, provenance, People and library
  updates without waiting for every optional stream's first result. No metadata read is started
  before the pane is engaged. The pane resets on item/revision change and closes on a catalog
  removal.
- **Things and text** come from the catalog, not fixtures: `CatalogMediaDetailsRepository` joins
  `media_objects` and `media_text` on the media row's current revision, so the sheet only shows
  labels and OCR the photo really has right now. `OcrEvidence` marks card/email/phone-like
  substrings for the cautious note; nothing is redacted or hidden automatically.
- **Subject cutout (14 November 2026):** a long-press maps the touch through the fit + zoom
  transform and asks `MlGateway.segmentSubject` for one positive point prompt (encoder prepare then
  one decoder call). The contour is drawn inside the photo box, so it inherits fit/zoom/orientation;
  the photo lifts 1.02 on a carry spring and stays opaque. Actions are Copy, Share, Save
  (`Pictures/Luma`), Add to collection and Edit. Tap/scrim/Back/page-scroll cancels; the ML job is
  cancelled with the overlay. `CutoutController` caches one mask per photo **and revision**. Details:
  [cutout.md](cutout.md).
- **Text selection (16 November 2026):** a long-press on a selectable word takes that word; dragging
  extends by word, a double-tap on the selected words widens word → line → paragraph, and a tap
  outside dismisses. Word geometry is derived from the recogniser's CTC steps (no new model), gated
  at a 0.40 mean token probability and stored with the line (`OcrLineCodec` v2; no schema change).
  Legacy rows select by line; a photo with no read has no affordance. Copy writes the exact
  committed characters to the clipboard with source/revision extras and an inline **Copied**
  confirmation (no snackbar). The overlay is draw-only: pinch, pan, double-tap-zoom and
  drag-to-dismiss still belong to this page. Details › Text and More › Select text remain as the
  deliberate entry points. Details: [text-selection.md](text-selection.md).
- **More › Select text** replaces the old disabled “Copy text” row; the row only exists for stills,
  and the overlay itself explains a missing or legacy read. The sheet’s Text section offers the same
  action next to “Copy text”.
- **Index this photo for search** (`DetailsActions.understandNow`, labelled "Index this photo for search" in the People panel; formerly "Understand this photo now") is whole-image understanding, not face analysis. `ViewerViewModel` owns `PhotoUnderstandingController`, which asks `MlGateway.understandImage` for one `IndexSpace.Visual` item at the supported viewport (C1) priority. It never reads the People/faces switch: understanding works with face grouping off. The sheet renders `Idle / Queued / Working / Done / Failed(reason) / NeedsConsent / NeedsModel`. Queueing is never "understood"; `Done` appears only when `MlGateway.observeImageIndexed` sees the committed `model:revision` identity in the catalog. That check is a journal and catalog read, so `CoreMlGateway` maps it and applies `flowOn(Dispatchers.IO)`; settling on a photo therefore never puts it on the same main-thread frame that starts the flight. The controller only writes the per-photo `StateFlow` afterwards.
- The settled-photo callback cancels the previous photo's observation. Swiping, leaving the viewer or revoking understanding consent stops observation; a durable plan already in the ledger is not deleted, and its eventual completion can only appear when that photo is observed again.
- `NeedsConsent` / `NeedsModel` show a snackbar with **Open AI settings** and an inline chip in the People panel. `:app` pushes `SettingsRoute(highlightKey = "ai.understand_enabled", from = "Viewer")` over the Viewer entry; Back restores the same entry and the settled photo (`pager.currentId`), not the route's opening id.
- Layout classes: `Portrait` (phone portrait and Medium), `Landscape` (end-edge action column plus a 320dp pane) and `Expanded` (floating pill plus a 360dp pushing pane), per [adaptive-layouts.md](../design/adaptive-layouts.md). Motion: [motion.md](../design/motion.md).
- **Photo develop:** the first frame is the grid's cached thumbnail. The pipeline stores the
  **whole frame** at the source's aspect ratio, sized by its short side with a bounded area
  (4x the square cell, `MAX_AREA_RATIO` in `core/imageloading/ThumbnailFrame.kt`), so the
  placeholder is drawn contain-fitted at the same rect as the screen preview
  (`image/ThumbPlacement.kt`) and the develop is a focus pull over one picture, never a crop that
  jumps to a different one. Extreme panoramas shrink both sides together, so the aspect stays true.
  Nothing waits for the decode, and a cold photo simply holds the softer frame longer.
- **The develop is a three-stage ladder** (`image/TileMath.kt` `previewLadder`, teardown §3.2):
  thumbnail → **screen nail** (half the display's long side) → **preview** (the display's long side,
  capped at 2560 and never above the source's long side). On a 1080×2424 Pixel 9 that is 1212 px
  then 2424 px, replacing the old single `min(fitLong × 2, 2560)` decode. It is sized from the
  *display* long side, not the fit long side: a landscape photo's fit long side is the screen's
  short side. Neighbours stay at exactly fit; zoom tiles are unchanged. The nail is skipped when it
  is no bigger than the thumbnail's short side, when the source is already that small, or once any
  viewer-decoded frame has landed (the nail exists to beat a cold thumbnail, not to refine).
- **The develop fades the old layer out** (`image/ViewerDevelop.kt`, teardown §3.3). Two layers at
  most: `back` is the sharpest frame so far, always drawn opaque; `front` is the layer it replaced,
  drawn over it at alpha 1 → 0 over 200 ms (`LumaDurations.DEVELOP_VIEWER`, accelerate-decelerate).
  The new image is never translucent and the canvas never shows through, so the develop is never
  milky. Only the **thumbnail** fades: a second decoded tier has the same geometry and replaces the
  first in place with no second fade. A fade interrupted by a newer frame is finished first, so the
  stack never grows past two. If the two bitmaps' aspects disagree by more than **3 %** the swap is
  a hard cut — video posters, EXIF-rotated stored frames and tiny bitmaps never morph across a shape
  change. Reduced motion cuts. The alpha is an `Animatable` read only in draw: no recomposition and
  no per-frame allocation.
- **Video poster develop:** the grid thumbnail / screen preview stays above the TextureView until
  ExoPlayer reports its first rendered frame, then fades out over `LumaDurations.CROSSFADE` (180 ms,
  120 ms under reduced motion). The clip's first frame rarely matches the poster's exposure or crop;
  the fade turns that into a develop instead of a one-frame cut. The alpha is a `graphicsLayer`
  value, so no page recomposes per frame and the canvas never shows through.
  `ViewerVideoScreenshotTest.thePosterFadesOutWhenTheFirstFrameRenders` pins it.
- **Pager anchoring is by media id, never by page number** (`pager/ViewerPagerAnchor.kt`). The
  window starts as the opened item and grows in front of it, which moves the anchor's index without
  moving the pager; a window change re-anchors before any page can be adopted, and only a page the
  user settled on (never the collector's first value, never our own `scrollToPage`) may replace the
  anchor. Share, Edit and More resolve the photo from that same anchor at click time, so a swipe
  followed by Share sends the photo on screen.
- **A downward drag is never handed to the pager (3 December 2026).** A page turn still landing is
  `isScrollInProgress` for its whole fling and snap (`PagerState`), and `currentPage` is the page
  closest to the snap position — the one more than half on screen. The dismiss used to require
  `!isScrollInProgress`, so a follow-up downward swipe in that window was refused, and the pager
  (which starts its own drag on touch-down while scrolling) could page again under a finger that had
  drifted sideways. Now the page closest to the snap position owns the dismiss, the photo a drag
  belongs to is frozen in `ViewerMotion` so the arriving photo follows the finger (not the settled
  index), the drag adopts that photo before it commits (`onDismissBegin` → anchor, last-read id and
  grid reveal target), and a downward drag the viewer cannot take is consumed (`Mode.Absorb`) rather
  than offered to the pager. `ViewerPageGesturesTest` pins the arbitration;
  `ViewerReturnTargetTest.downwardDragDuringThePageTurnDismissesTheArrivingPhoto` reproduces the old
  drop (it failed with `closed == 0` on the old gate).
- **Settled-photo continuity on close** (`onCurrentChanged` + `onCloseStarted`). Every settled page
  is reported once (`onCurrentChanged`), and `:app` keeps the last id for that viewer entry. When the
  close animation starts, `onCloseStarted` fires before the canvas fades, which is when `:app` hands
  the id to the grid under the viewer: All resolves it through its layout and scrolls once, so the
  grid is already on the last-read photo when it becomes visible. Nothing scrolls per swipe, and a
  photo deleted while reading falls back to the neighbour the pager already adopted (or leaves the
  grid alone if it is gone).
- **Show in All (Details > When).** The When block offers a quiet chip that emits
  `ViewerDestination.ShowInAll(mediaId)`; `:app` trims to the All root and sends a forced
  `ViewerReturnRequest` (`revealAlways`) so the photo is revealed even when the viewer was opened
  from a folder, person or search result and All was never the grid underneath. All verifies the
  resolved row is that exact photo, lands it at the same status-bar + one-gutter line as a close,
  and wears one short accent ring on the tile. The action is hidden for Locked photos and folders
  excluded from All; a target that vanished shows All's "That photo isn't in All." snackbar instead
  of a silent no-op. Full contract: [all.md § Show in All](all.md#25-november-2026--show-in-all);
  design: [viewer-details.md 5.3](../design/viewer-details.md#53-when).
- **Shared-element flight** (`transition/ViewerFlight.kt`, `:app`'s return-target bridges). The
  viewer is an overlay scene, so the grid under it stays composed and its tiles have real rects. On
  open the viewer uses the tapped photo's tile rect **by media id**, hides that one tile only after
  replacement pixels draw, and interpolates the same photo to the fit rect (`PhotoSnapshot.setTile` then
  `lerp` on the existing lens tokens). On close it asks for the settled photo's rect and lands back
  in the tile when that tile is at rest (or is the opened photo); otherwise it fades and the grid is
  scrolled underneath with the one-gutter reveal margin. `ViewerHole` owns the single hidden id: the
  settled id replaces the opened id, a null target clears it, `onClosed` clears it, and a
  `DisposableEffect` clears it when the entry is disposed by any route. Both ends are the same
  picture: the grid's whole-frame thumbnail centre-cropped to the tile, and the preview inside a
  fixed fit rect, so only scale and clip move - the thumbnail-to-preview develop stays inside the
  photo. A null rect (tile not laid out, photo gone, off-rest close, reduced motion) is an honest
  "no tile": that direction fades in place and **no tile is hidden**, so a fade never leaves a hole.
  Predictive back, drag-to-dismiss and the bar's Back all compute the target the same way, at the
  moment they commit.
- **The tile is hidden by the first drawn frame, not by the tap (26 November 2026).** On device,
  `open()` and the hole were applied in the same frame, but the grid's draw-only hide could land
  one frame before this page had pixels, so a cold open blinked: the photo vanished, then the zoom
  started. The hole is now written only after `ViewerPhoto` draws a real thumbnail or decoded layer
  (`onDrawn`). An empty draw does not count. A page that never gets pixels leaves its source tile
  intact; reaching `ViewerPhase.Open` is not evidence that replacement pixels exist.
  `ViewerMotion.hasTile` is snapshot state, so `open()` invalidates the photo layer
  in the same frame it fills the tile snapshot; as a plain field the first tile frame waited for
  the spring's first tick and the grid's hole landed ~57 ms earlier (measured on device).
  The opened page exclusively owns motion and readiness for the whole `Opening` phase. A prepend
  can temporarily leave the pager's settled index on a different item; that orphaned page is not
  rendered or decoded while the keyed pager reanchors. It cannot hide the tapped tile, claim the
  current photo's transform or report readiness. Neighbour preparation resumes after the flight.
- **Any photo grid can supply a target (25 November 2026).** `:core:designsystem` owns
  `PhotoGridTarget` (`boundsOf`, `isAtRest`, `ensureVisible`, `setHidden`) and the
  `LazyPhotoGridTarget` over a `LazyGridState` whose item keys are media ids. All keeps its
  `AllFirstGrid` bridge; folder/collection detail, a person's photo grid and search results register
  a `LazyPhotoGridTarget` through the `LocalPhotoGridTarget` holder that `:app` creates per
  navigation entry. `:app` captures the opening rect on the tap event and passes the target of the
  entry **directly under the viewer**, never a global "current grid": a viewer over a folder cannot
  borrow the hidden All grid's tile.
- **Immediate motion, progressive pixels.** Opening starts from the cached thumbnail as soon as
  the viewer has its geometry. It never waits for the screen nail or full preview. The image may
  remain soft on a cold decode; the sharper layer develops independently inside the same geometry.
- **No artificial opening wait.** A cached thumbnail moves immediately; neither a timer nor a
  preview-readiness gate holds progress at the tile. Decode and quality refinement remain
  independent of the flight, and the existing expressive `glide` spring is unchanged. Historical
  hold experiments remain evidence in the verification ledger, not the active motion contract.
- **Arriving without a tile** (an unregistered grid, a missing/off-rest tile) uses the
  lens entrance: opacity 0 → 1 with a 1.5% scale settle (`BREATH_IN` 0.985 → 1), never a slide or a
  pop. Reduced motion keeps the fade only.
- **The opening rect is captured on the event path.** `:app` reads the tapped tile's rect when the
  tap arrives and hands it to the viewer entry; the viewer no longer probes the grid's layout
  state during its composition, which would subscribe the entry to every later covered-grid scroll.
  A restored entry or a reader with no tap rect falls back to one live `boundsOf` read.
- **The first composition knows its size.** The photo area seeds its viewport from
  `LocalWindowInfo.containerSize`, so the flight starts in the first viewer composition rather than
  one frame later when `onSizeChanged` lands. The measured size still overwrites it.
- **One animation owner.** The viewer owns its photo, canvas, chrome and predictive Back motion.
  Navigation adds no parent fade or scale across overlay scenes. Navigation 3's default 700ms
  scene fade otherwise hides the first part of the flight and continues after the photo lands.
  A child pushed above the viewer, such as Settings, keeps ordinary page navigation in both
  directions; it is not treated as another photo flight.
- **Motion regression gates.** `ViewerMotionTest` covers immediate opening, moved/missing targets,
  mid-flight drag capture, predictive-Back interruption, canvas continuity and reduced motion.
  `ViewerPhotoPriorityTest` blocks the old decode to verify active-page promotion. The physical
  `ViewerReturnTargetTest` also suspends a cold decode to verify the source stays intact until
  real pixels draw; `ViewerOpeningWorkTest` covers both append and prepend during opening.
  The physical
  `ViewerBenchmarks.openAndClosePhotos` journey measures both flight directions with
  `FrameTimingMetric`; the baseline-profile generator includes the same round trips. Frame timing
  does not itself measure input-to-first-motion latency: inspect the generated trace for that.
- **Grid-follow while reading.** `ViewerFlight.onSettle` asks All to bring the settled photo's tile
  into its laid-out window once per settled page (`AllFirstGrid.ensureVisible` →
  `AllViewModel.followSettled`: one indexed row read plus one `requestScrollToItem`, the same
  machinery as pinch and the close return). The grid is behind an opaque viewer, so the reposition
  is never seen; it exists so the close flight has a rect that is really on screen. Never per drag
  frame, never twice for the same page, and nothing once the close has begun — the close cancels a
  follow still resolving, because the close owns the grid's final position.
- **Tap-time preview warm-up.** `:app` starts the preview decode on the tap, before the route is
  pushed (`ViewerImageLoader.prefetchPreview`), so the develop can land during the flight. One shot
  at the **screen-nail** size (half the display's long side), not the preview cap: it is ~4× cheaper
  than a display-sized decode, so the first sharp frame is there while the open is still flying. It
  is replaced (and cancelled) by the next tap, never full-resolution tiles, and only for a tap that
  opens the viewer - never for a long press or a selection toggle. The viewer's own nail request
  waits for that decode and reuses it, so the nail costs no second decode; the preview then refines
  it. The selection bar's **Open** has only the id, so it does not warm (the tile tap and the expand
  disc do).
- **Selection context** (`selecting` on `ViewerRoute`): opened from a selected tile's expand
  affordance or the selection bar's **Open** action, the viewer shows a persistent on-media
  **Select / Deselect** pill under the top bar
  (`chrome/ViewerSelectionPill.kt`). It reflects the current photo, follows the pager, and stays
  even when the selection empties, because the grid underneath keeps selection mode (`sticky`) until
  the cross or Back closes it. The host wires `ViewerSelection` to the grid's `SelectionState`
  (`:app` adapter), so features still never depend on each other; a photo deleted elsewhere is
  reported through `onItemGone` and pruned from the selection.
- **HDR display and the reveal (27 November 2026).** The viewer asks the decoded frame two things:
  does it carry an Ultra HDR gain map, and is its colour space wider than sRGB
  (`image/ViewerColor.kt`). A gain map on API 34+ with `Display.isHdrSdrRatioAvailable()` selects
  `ViewerColorMode.Hdr`; a wide-gamut frame alone selects `WideGamut`; everything else leaves the
  window alone. `chrome/ViewerColorWindow.kt` applies the mode to the Activity window (API 35+
  writes `colorMode` and `desiredHdrHeadroom` in one `LayoutParams` transaction; API 34 uses
  `Window.setColorMode`) and restores the previous mode and headroom on pause, dispose and when the
  pager reaches an SDR photo. A large SDR surface — the Details sheet or the landscape pane —
  lowers the headroom to 2x while it is up.
- **The reveal is a lighting ramp, not a filter.** On **every settled HDR page** — the opened
  photo and each swipe, including HDR→HDR — the gain map's `ratioMax` is armed at `ratioMin` and
  animated to the file's stored maximum over **1500 ms** with accelerate–decelerate
  (`image/ViewerGainmap.kt`, `HdrReveal`). The loop writes three floats into the existing native
  `Gainmap` and calls `invalidateDraw()`; no bitmap, texture or composition is replaced per frame.
  This is a deliberate step beyond Google Photos, whose reveal is tied to the window's HDR state
  and therefore skips HDR→HDR swipes. The token is the **media id**, passed in the same
  composition as the settled page, so no effect frame can show the incoming photo at full
  rendition before it is armed. A page already at full (a return) is not re-armed; a partial ramp
  resumes from where it stopped. Reduced motion skips the ramp and shows the full rendition
  immediately.
- **Normal zoom is one picture.** Below **1.5×**, and while the display-sized preview still has a
  pixel per screen pixel (5% headroom), the viewer scales the preview only and never fetches a
  region tile. That matches the visible Google Photos behaviour: its 1-up keeps the display-sized
  `BitmapDrawable` until the `SubsamplingScaleImageView` detail layer is engaged. Tiles are a
  deep-zoom layer, not the normal zoom path.
- **HDR zoom is one bitmap, never a tile set.** At 1.5× and beyond, the whole photo is re-decoded
  as a single HDR bitmap at the screen's density, capped at **3840 px** on the long side
  (`ViewerPhotoNode.startDetail`). The current preview stays underneath; the sharper decode fades
  in over 200 ms (`ViewerDevelop` quality upgrade). There are no per-tile gain-map crops, so there
  are no rectangular block boundaries. Beyond the cap the photo scales bilinearly — soft, never
  pixelated, and still HDR. The 3840 bitmap is ~44 MB at 4:3; that is the memory trade for having
  exactly one HDR rendering path at zoom.
- **SDR detail still tiles.** A photo without a gain map keeps the existing region-tile path. Its
  first tile set fades from 0 to 1 over 160 ms over the preview (`TileLayer.startReveal`), which
  softens the sharpness change and hides any one-pixel boundary. Reduced motion shows it
  immediately.
- **No new chrome.** There is no HDR badge, glow shader, auto-enhance or synthetic highlight
  reconstruction. The only visible difference is the photo's own headroom and the 1.5 s ramp.
  Research and the full Google Photos comparison: [google-photos-hdr.md](../research/google-photos-hdr.md).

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
| Shared-element flight from the tile rect by media id | The photo must be the same object on both sides of the tap; a fade re-creates it. The rect is read from the grid that is actually under the viewer, at the moment of the tap/close, so rotation, a density change or an appearing selection bar cannot stale it | A nav-transition scale, a fade through the canvas, or a rect cached when the route was built |
| Hide a tile only when the flight has a rect | A hole without a flight leaves a gap in the grid where the photo should be. The fade path must show the tile it is fading from/to | Hiding on every open/settle and clearing only on `onClosed` |
| Screen nail before the preview, both sized from the display long side | The first sharp frame has to arrive while the user is still in the open gesture. Sizing from the fit long side under-decodes exactly the landscape case that looked soft (its fit long side is the screen's *short* side) | One preview at `fitLong × 2`: a later, larger decode that still starts from a 3× upscaled thumbnail |
| The old layer fades out; the new one is never translucent, with a 3 % aspect guard | Fading the new image in leaves the upscaled thumbnail visible through it (milky) and animates across a shape change when the stored frame is a different aspect | Fading in either direction, or a longer fade |
| Do not raise the grid thumbnail | The grid's thumb is already the same size as Google Photos'; the visible win comes from what happens after the tap | A larger thumbnail: more energy, cache and memory for every tile, sharper only while opening |
| Start the cached-thumbnail flight immediately; refine independently | A real thumbnail already provides continuity. Waiting for sharper pixels adds interaction latency; only an actual replacement draw permits hiding the source tile | A decode-readiness gate, a fixed opening delay, or hiding the source merely because the motion finished |
| The flight never crosses a shape | Tile and fit are the same whole frame at the same aspect (the square tile is a centre crop of it), so the interpolated clip stays on the picture. The thumbnail/preview aspect guard belongs to the develop owner; current thumbnails already carry the source aspect (`_f2`) | Animating between different crops or aspects |
| Follow the settled page once, never a drag frame | The close flight needs the tile to be laid out; the settle is the only moment the photo is decided. Per-frame work would recompose the covered grid under the finger | Following `currentPage` during the drag, or scrolling on `onBack` |
| Warm the preview on the tap | The grid already knows the tile's id, revision and URI, so the decode can start before the viewer entry exists and land during the flight. The viewer reuses that decode instead of doing a second one | Warming inside the viewer entry only (one decode later, after `media.item`); decoding tiles early |
| The grid under the viewer supplies a return target | The flight needs the tile rect of the grid directly under the viewer. Since 25 November 2026 a folder, collection, person and search result expose a `PhotoGridTarget` through their own entry holder; All keeps its first-grid bridge. Reading a global "current grid" would let a folder viewer borrow the hidden All grid's tile, so the target is selected by the entry directly beneath the viewer | A global "current grid" handle, or a rect cached when the route was built |
| True HDR from the file's gain map, not a fake enhance | The decode already carries the photographer's HDR intent; applying it is honest and costs no new pixels. The 1.5 s `ratioMax` ramp hides the window-mode change as a lighting change, matching the decompiled Google Photos behaviour. A synthetic glow would be a new claim about the photo | An auto-enhance filter, an ML gain map for SDR photos, a bloom shader, or an HDR badge |
| HDR detail is one whole-photo decode, not tiles | A tile set gives every tile its own gain-map crop; any channel or frame mismatch then shows at a tile boundary (the block pattern the owner saw). One decode of the whole photo has exactly one gain-map rendering, so no boundary can disagree, and the 3840 px cap still gives real detail | Per-tile gain-map crops (the block boundary), or SDR tiles under an HDR preview (a visible flatten at zoom) |

## 5. Performance contracts
- Zoom, drag, `p`, open progress, pane shift and the playhead are read only in `graphicsLayer`, layout or draw lambdas. Composition reads only coarse flags: phase, chrome shown, details open, layout class.
- Pixels arrive through `ViewerPhotoNode`, which invalidates draw only. Tiles are planned only when zoom settles, and the tile cache has a byte budget (an LRU).
- Gesture callbacks write float state only. Details drags are coalesced by `DragPump`.
- Pager keys are media ids. Trimming or prepending never remounts the current page.
- A swipe reports the settled id (a state write on the viewer entry) and asks the grid to follow it
  once, at the settle, never per frame. The follow is one `requestScrollToItem` resolved from two
  indexed reads, and the close's own reveal resolves to the same position, so it moves nothing.
  No block load and no composition of the covered grid beyond the settled tile's row.
- The flight is pure transform: the tile rect and the fit rect are read once per direction, and
  `applyPhoto` interpolates `PhotoSnapshot`s inside `graphicsLayer`. Nothing re-measures per frame,
  and the tile hole is a draw-phase alpha, not a recomposition.
- Tap-time warm-up: one preview decode at the preview cap on the app scope, consumed by the
  viewer's first preview request. No catalogue read (the tile already has the id, revision and URI),
  no tiles, and the next tap cancels it.
- Thumbnails are sized by their short side with a bounded area (4x the square cell,
  `ThumbnailFrame.MAX_AREA_RATIO`), so a whole-frame placeholder costs at most that budget and
  extreme panoramas keep their true aspect instead of being squashed; the memory cache
  stays byte-bounded (`CacheBudgets`), and the disk format tag (`_f2`) invalidates the old squares
  instead of misreading them.
- Details are collected only while engaged (`DetailsHost`), merged and mapped on `Default`, with a distinct output.
- All decode, database and EXIF work happens in loaders and repositories on IO. Nothing runs on Main except drawing.
- There is one video decoder in total. Neighbouring pages show posters only.
- The HDR reveal is draw-only: a `withFrameNanos` loop mutates the existing gain-map metadata and
  invalidates the photo node, with no recomposition, no bitmap swap and no allocation in the loop.
  The window mode changes once per colour-state transition, not per frame, and is restored on
  pause/dispose. HDR detail is one decode on the loader's IO lane; it adds no per-tile work and no
  gain-map crop to the tile LRU.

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
- **Shared element:** the grid under the viewer is kept composed (the overlay scene strategy) and
  `:app` passes a `ViewerReturnTarget`: All through `AllViewerReturnTarget` over `AllFirstGrid`, any
  other photo surface through `GridViewerReturnTarget` over the target registered in its entry's
  `PhotoGridTargetHolder`. The viewer decides when to use it
  (`transition/ViewerFlight.kt`): a hole only when a rect exists, one follow per settled page,
  nothing after the close began. A viewer over an entry with no target (a single-item picker, a
  grid not laid out) gets `null` and fades. `:app` also passes `onPrefetch` to `AllScreen`, which
  starts the tapped photo's preview decode through `graph.viewerImages` before the route is
  pushed.
- **Contributed here:** `CatalogViewerMediaSource` (bound as `ViewerMediaSource`), `PlatformViewerImageLoader` (`ViewerImageLoader`), `RepositoryViewerDetailsSource` (`ViewerDetailsSource`), and `ViewerViewModel` through `@ContributesIntoMap`.
- **Consumed** (AppScope):
  - From `:core:data` api: `FavoritesRepository`, `MediaDetailsRepository`, `EditRepository`, `PeopleRepository`, `ProvenanceRepository`, `CollectionsRepository`, `FoldersRepository`, `IndexingStatusSource`.
  - From `:core:data`: `TimelineRepository`, `MediaRepository`, `LibrarySync`.
  - `SettingsStore` from `:core:preferences`, `ThumbnailPipeline` from `:core:imageloading`.
  - From the app graph: `Context` and the `@Dispatcher(IO)` / `@Dispatcher(Default)` dispatchers.
- **Build:** `feature/viewer/build.gradle.kts` adds `projects.core.preferences`. `:core:preferences` must stay a direct `:app` dependency. No version-catalog changes.

## 8. Gotchas & TODOs
- **Integration:** production catalog and details adapters are implemented; current full-flow qualification remains open in the [roadmap](../roadmap.md).
- **What still fades:** a viewer over a surface that supplies no photo-grid target (a wardrobe or
  memories surface, a single-item picker), and any close whose settled tile is not laid out (the
  photo was trashed while reading, or the follow has not landed yet). Reduced motion fades by
  design. Folder/collection detail, a person's photos and search results now fly (25 November 2026).
- **Selection ring:** the hole hides the whole tile, ring and badges included, and the tile's image
  is inset 4dp while selected. The flight targets the cell rect, so a selected tile's ring (and a
  ~4dp crop difference) returns at the landing frame. Accepted: reading a photo is the interaction;
  the ring is not part of the photo.
- **Very large windows:** the warm decode is capped at the viewer's preview cap (2560), so a window
  whose fit long side exceeds the cap re-decodes once at its own size instead of reusing the warm-up.
- **Left for the develop follow-up (not touched here):** the thumbnail→preview fade still has the
  new layer fade *in*; the older layer should fade out on top (200ms, accelerate-decelerate). Add
  the `|1 − previousAspect / newAspect| ≤ 0.03` hard-cut guard there too. Neither is needed for the
  flight (tile and fit share the photo's aspect), and the grid thumbnail size is unchanged.
- **Understanding truth:** `Accepted` means one Visual item was queued, never that a model is downloaded, loaded, ran, or that the photo is indexed. `Done` requires the catalog's committed identity for the current revision. `RuntimeUnavailable` is a setup/runtime fact; it is not an inference failure with a result.
- **Device qualification:** no physical-device image-inference or model-quality claim is made here. Missing consent and an unverified pack (including a complete `.part`) route to Settings; the action must not be used to imply the search pack is installed.
- **Device handles:** the viewer's root box carries `viewer_root` and its back control `viewer_close` (`chrome/ViewerChrome.kt`). `:app` sets `testTagsAsResourceId`, so a macrobenchmark can wait for the real viewer and its enabled close control instead of matching localized copy. The close tag is on the control itself, so a disabled (mid-open) control is distinguishable from a viewer that never opened.

- **Theme:** when Viewer background is "dark" (the default) and the app theme is light, the whole viewer, chrome included, switches to Umber night.
- **Paging:** bounded origin paging supports All sort, physical folders, manual collections, a person's photos and the Documents scope (14 November 2026). `ViewerOrigin.Documents` is the current-revision document filter in timeline order; `ViewerOrigin.Person` is the face-membership set, deduplicated by media. Relevance-ranked text search, Things, Find similar and a wardrobe item have no durable ordered context and remain single-photo contexts; broader result-order continuity remains open.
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

## 8a. Photo actions in More (16 November 2026)

The More sheet is the same action provider as the grid batch bar, rendered as a menu. `core:model`'s
`PhotoActions.offers(PhotoSurface.Viewer, space, kind, hasSelectableText)` decides what exists and
what confirming it means; `core:designsystem` owns the labels, confirmation copy and result
sentences; `core:data`'s `PhotoActionRunner` performs the write. The sheet offers Share, Edit, Add
to collection, Select text (only for a still with a committed read), Move to Locked (still only)
and Delete in the library, plus Move out of Locked in the Locked space. A clip is never offered
Move to Locked; the grid still reports the skip for a mixed selection.

- **Delete is one consequence per space.** Outside Locked it is the grid's reversible **Trash**:
  the shared confirmation ("Move 1 item to Trash?"), the shared "1 item moved to Trash" snackbar
  and its **Undo** token. Inside Locked it is **Delete from Locked**, confirmed with the same
  permanent-delete copy, and it returns no Undo. A declined system dialog says "Nothing was
  changed." and leaves the photo on screen.
- **A refused move says one calm line.** A thrown or refused `moveIn`/`moveOut` returns
  `PhotoActionOutcome.MoveFailed` from the runner and surfaces as `NoticeKind.VaultMoveFailed`
  ("Couldn't move this photo.", or "Not enough space to move this photo." for `LumaError.NoSpace`);
  the photo stays on screen and nothing changes. That is the one expression of a move failure; the
  generic `Failed` notice remains for other commands.
- **Move in/out reuses the vault path.** Move to Locked goes through the host's first-use gate and
  the shared runner's `VaultRepository.moveIn`/`onMoveConsent` handshake, including the system
  delete dialog the viewer can now launch itself. Move out of Locked asks first and then calls
  `VaultRepository.moveOut`. Both use the same snackbar copy (with Undo for a move in) as the grid.
- **The current page is the target.** Every row dispatches an action only; the photo is resolved
  from the pager's settled id at click time. A page that changes behind an open sheet is the photo
  the action uses, never the sheet's snapshot.
- **The pager follows the consequence.** After a successful delete, move in or move out the photo
  leaves the viewer's origin list and the pager lands on its older neighbour (else the newer one).
  When it was the only photo, the viewer closes instead of showing an empty pager. A photo removed
  by another app still shows the honest "no longer available" state.
- **Locked share** goes through `VaultRepository.prepareShare` and the app FileProvider
  (`${applicationId}.reference`, `locked-share/`), the same private-copy path the grid uses.

## 9. Tests
Viewer tests are in `feature/viewer/src/test` (Robolectric + Roborazzi), with goldens in `src/test/snapshots`; the app route test is in `app/src/test`.

| Test | Covers |
|---|---|
| `pager/ViewerPagerControllerTest`, `ViewerWindowTest` | Window loading and trimming; favourites, including optimistic flips and failures; deletion and refresh; a viewer action removes the photo and lands on a neighbour; the last photo sets `departed`; an externally removed photo still reports `missing` |
| `ViewerActionsTest` | The More sheet renders the provider per scope (Trash vs Delete from Locked, Move in vs Move out, no Move to Locked for a clip) and acts on the current photo after the page changes |
| `ViewerActionDispatchTest` | Viewer → More → the shared confirmation copy → the right handler for trash, permanent Locked delete, move out and move in |
| `ViewerNoticeMappingTest` | A trash or move-in snackbar carries the exact Undo token; a Locked delete has no Undo; a skipped video or declined consent changes nothing |
| `details/DetailsMapperTest`, `CatalogDetailsTest`, `DetailsCopyTest` | Repository-to-story mapping and the sentence rules |
| `details/DetailsRevealTest` | "Show in All" is offered only for a loaded library photo that has an All row; absent while loading, in Locked, or in a folder excluded from All |
| `details/PhotoUnderstandingControllerTest`, `UnderstandingCopyTest` | Accepted waits for committed identity before Done; consent/model/runtime failures; consent revocation; switching photo cancels the old observation; copy never claims understanding while queued |
| `cutout/CutoutControllerTest`, `cutout/CutoutOverlayTest` | Point cutout state/caching, failure mapping, video, bar actions |
| `cutout/CutoutHintControllerTest`, `cutout/CutoutHintOverlayTest` | The automatic-subject hint: gate, timing, once-per-photo, residency, pointer hold, session cap, flag off; the overlay has no click target |
| `text/TextGeometryTest`, `text/TextSelectionControllerTest` | Screen↔normalized mapping under fit/zoom; all-lines default, word/line/paragraph widening, copy payload, NoBoxes vs NotRead, video, close |
| `app/navigation/ViewerAiSetupNavigationTest` | Settings is pushed over the exact Viewer entry; Back restores that same entry |
| `zoom/*`, `image/TileMathTest`, `TileLruTest`, `transition/PhotoSnapshotTest`, `video/VideoTimeTest` | Gesture, tile and transition maths |
| `image/ThumbPlacementTest` | The placeholder is the whole frame, contain-fitted and centred; a disagreeing aspect is letterboxed, never stretched |
| `image/ViewerColorPolicyTest`, `HdrRevealTest` | The four-state window decision (HDR only with a gain map, API 34+ and an HDR display; wide gamut otherwise) and the 1.5 s accelerate–decelerate ramp, its endpoints and its resumable curve |
| `pager/ViewerPagerAnchorTest` | Prepend-while-open re-anchors by id, the first observation never adopts, a user settle does, a drag follows nothing, and the share target follows the settled page |
| `pager/ViewerPageGesturesTest` | A downward drag still starts a dismiss while the pager is landing a page turn; a downward drag the viewer cannot take is consumed instead of feeding a pager |
| `app/navigation/ViewerReturnMemoryTest` | Swipes only record the settled photo; the close asks for it exactly once; two stacked viewers keep their own target; the saved settle survives restore |
| `transition/ViewerFlightTest` | The grid work a viewer asks for: a hole only with a rect (never for a fade or reduced motion), one follow per settled page, nothing after the close, the same tile in selection context |
| `ViewerReturnTargetTest` | Compose level: opening asks for the tapped tile once and hides it; a drag asks the grid for nothing; the settle follows exactly once; a drag during the page turn adopts and flies the arriving photo; closing re-asks, hides the settled tile and clears the hole when it lands |
| `app/navigation/AllViewerReturnTargetTest` | The bridge: rects pass through, a null rect is an honest null, a missing grid answers null for every request, and the grid is resolved at call time |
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

### Opening work isolation (25 November 2026)

The host captures the All tile's opening bounds when the viewer entry is first composed, before
catalog lookup completes. The viewer uses that snapshot for opening and live source bounds for
closing. Neighbor pages remain uncomposed until the opening motion finishes; catalog neighbors
arriving mid-flight cannot start extra page composition/decode setup. The photo ladder still
refines independently. Cold startup still requires the authoritative media row (the grid's lean
TimelineItem has no dimensions); these changes do not claim to remove that metadata latency.
