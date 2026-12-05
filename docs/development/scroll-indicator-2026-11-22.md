# Vertical scroll skim - 22 November 2026

## Brief

**WHO:** the owner scrolling a 23k-photo library one-handed at night, in a hurry.
**FEELING:** "it's moving exactly as far as I flicked, and I can grab where I want to be."
**ACTION:** grab the thumb to skim, or stop when the thumbnail they want is under the thumb.

Dials: **VARIANCE 2 · MOTION 2 · DENSITY 7.** The photos are the loudest element; this is chrome
that works. Killed directions: a persistent Material track-and-thumb lane, a second full-height
transparent control that steals photo taps, and a thumb that only paints. The first two compete
with the grid; the third is decoration.

## What it is

One 3dp pill, drawn after the scroller's content, that becomes a **direct-manipulation instrument**
while visible. The trailing 40dp strip is the grab target: put a finger on it and the list follows
index-for-index, with a pill naming the place being passed. That is the All timeline's date-rail
grammar, reduced to what any list can honestly say.

- Content shorter than **two viewports** draws nothing: a thumb on a short page is noise.
- The strip is inert while the thumb is hidden, so it never steals a photo tap.
- It appears while a drag or fling moves, lingers **1800ms** after motion stops, then fades.
- `labelAt` is optional and page-owned. People names the person; Person detail names the date;
  Search and Folders fall back to an honest `412 / 2,000`. With no label the scrubbing pill states
  the same position instead of inventing a section.
- The component is still a `drawWithContent` modifier on the scroller: no wrapper Box, no layout
  shift. Gesture handling lives in one `pointerInput` that consumes only a down inside the strip.

### Exact dimensions

| Property | Value | Why |
|---|---|---|
| Thumb width | `3.dp` (active `5.dp`) | A hairline at rest; a little firmer under the finger, with no layout change. |
| Minimum length | `44.dp` (`50.6.dp` active) | One-handed reach; in a 23k library the true share is under a pixel, so the floor is the whole signal. |
| Grab strip | `40.dp` from the trailing edge | Comfortable thumb target without a permanent visible control. |
| Horizontal inset | `2.dp` from the trailing edge | Clear of the screen edge / gesture area; RTL mirrors to the leading edge. |
| Vertical inset | `12.dp` each end | Keeps clear of top bars and bottom chrome by default. Edge-to-edge roots add the status-bar height at the top; root grids pass their own bottom clearance through `insetEnd`. |
| Contact edge | `1.dp` | A local edge, not a glow or a scrim band. |
| Track | none | A track would be a permanent lane across the photos. |
| Minimum content | 2 viewports | Short pages get no thumb at all. |

### Colour and the photo problem

The fill is `LumaTheme.colors.content` at **70% in the light theme / 66% in the dark theme**. The
1dp contact edge is `LumaTheme.colors.canvas` at **50%**.

This is deliberately two-tone. A single colour cannot hold contrast against both a bright sky and a
night sky, and the grid is mostly arbitrary photo luminance. The canvas-coloured edge is invisible
against the app ground (it is the ground), and becomes the opposite polarity over a photo: the dark
taupe pill keeps its edge on a pale sky, the parchment pill keeps its edge on a dark frame. There is
no halo, no shadow and no full-width scrim. The edge is local to the thumb and 1dp wide.

### Timing

| Event | Value | Easing |
|---|---|---|
| Appear | `120ms` | `LumaEasing.Decelerate` |
| Linger after motion stops | `1800ms` | - |
| Fade out | `240ms` | `LumaEasing.Accelerate` |

The values live in `LumaDurations.SCROLLBAR_FADE_IN`, `SCROLLBAR_LINGER` and `SCROLLBAR_FADE_OUT`
(`core/designsystem/src/main/kotlin/app/luma/designsystem/theme/LumaMotion.kt:52`). Only opacity is
animated; the thumb's position and length update in draw from the live scroll state, so nothing
recomposes and no layout moves.

### Lazy pages: the thumb does not jump on a page append

A paged grid's `totalItemsCount` is the denominator of the thumb position, and it grows in one step
when the next page lands. Drawn raw, the thumb jumped toward the start the moment more rows arrived.
The thumb now **follows** its target with a short exponential settle (42% of the gap per frame)
while the finger is moving and during the linger. A new gesture snaps to the real position first, so
a scroll never begins with a glide from the previous session; releasing a scrub settles from the
finger to the real index. The values are read in draw and updated by a frame loop only while the
indicator is visible, so nothing recomposes and no layout moves.

The same threshold that hides a short page now has a ramp: content crossing two viewports fades the
thumb in over another half viewport, instead of popping it into existence mid-scroll.

`labelAt` is cached per index (and per lambda identity). Person detail formats a localized date
there; without the cache that formatting ran on every frame of a scroll.

### Reduced motion

`LumaTheme.motion.reduced` swaps both fades for `snap()` but keeps the 1800ms linger. The thumb is
shown and hidden instantly; it still does not flash on a stationary list, and it still leaves after
the same pause. No travel, scale or fade is added by this component, so the reduced path is the same
information with the ramp removed.

### Interaction and layout

The component is a `drawWithContent` modifier plus one strip-scoped `pointerInput` on the scroller
itself. It adds no node and no `Box` wrapper, and it cannot shift content when it appears. The
pointer handler inspects the down position: only a touch inside the visible 40dp trailing strip is
consumed and becomes a scrub; every other touch goes to the tile or the scroll exactly as before.
While hidden the strip is inert.

A grab maps the finger monotonically to the item index and calls the state's
`requestScrollToItem` once per frame (coalesced). The pill appears beside the thumb with the
page-owned label, or the honest `412 / 2,000`. Haptics fire on grab and when the label changes, not
on every index, so a fast skim does not buzz continuously. The optional width growth is limited to
the finger-down state: one signal for "you are holding it", not a second decoration.

### Font scale

Nothing in the indicator uses text or sp-based geometry. It reads identically at font scale 2.0
because its width, length and insets are all dp.

### Position model (superseded 4 December 2026)

The original reader took the visible span, derived a local item pitch and mapped
`firstIndex × pitch + offset` onto an estimated content length. That estimate wobbled when a header
entered the viewport and jumped when a page appended. The 4 December section below replaces it
with an item fraction over an expected total and a frame-time spring. `ScrollState` still reports an
exact range and `canScrollBackward || canScrollForward` is still the authority for "there is a
range"; `ScrollState.maxValue` is still the plain-scroller authority.

## The label pill (25 November 2026)

The scroll label used to be bare caption text. On an arbitrary photo it had no ground, so it was
either invisible or competing with the image. It is now a small `surfaceRaised` pill (6dp × 3dp
padding, 12sp caption) that appears beside the thumb while the list moves; the sand bubble while
scrubbing is unchanged. That is the same split Google's `DateScrubberView` uses: a quiet section
label while moving, a louder scale label under the finger.

Only the All date rail shows a mark at idle. List thumbs stay transient: time is the one axis a
library must never hide, but a permanent thumb on Settings, a sheet or a picker is chrome with no
job. The label remains page-owned (`labelAt`); pages with no honest section name stay quiet and use
the position only while scrubbing.

## Position and motion rework (4 December 2026)

The 22 November model estimated a lazy page's content length as `totalItems × local pitch` and
eased the drawn thumb toward the resulting pixel fraction with `42% of the gap per frame`. Two
things aged badly on paged surfaces:

1. **The pitch was a viewport fact, not a content fact.** A day header entering a grid changed the
   average pitch, so the estimator moved even without the user touching the list.
2. **A page append changed the denominator in one step.** On Folders a page is 256 items; against
   1,024 loaded items the thumb travelled a quarter of its track in a single frame. The 42%
   per-frame ease was frame-rate dependent (twice as fast at 120 Hz) and visually read as a snap.

Google's `DateScrubberView` was re-read as the reference. Its `algy`/`algp` pair derives the thumb
position from a section index — `(indexOfKey + 1) / (sections + 1)` — not from a pixel offset, and
only enables the scrubber at 100+ items and 12+ sections. Its travel is a clean `(height - thumb) ×
fraction`, and its states are separate 100 ms / 150 ms width reveals. That is the same split this
pass adopts: an index-derived fraction, a separate drawn length, and spring-backed transitions.

The current model is:

- **Position is an item fraction, not a pixel offset.** `firstVisibleItemIndex` plus the fraction of
  that item scrolled past (`firstVisibleItemScrollOffset / itemHeight`), divided by the expected
  item count. Item indices do not wobble when a header or a shorter row enters the viewport.
- **A known total is the denominator.** `lumaScrollIndicator(..., expectedItemCount = …)` maps the
  thumb against the whole folder/person from the first page. Folder detail passes
  `FolderSummary.folder.itemCount` (or a collection's `itemCount`) plus the footer row while more
  pages exist; a person page passes `PersonCard.photoCount` plus loaded nearby suggestions. When
  the total is unknown, the loaded count remains the estimate and the spring below absorbs the
  append.
- **The end of the loaded region is not the end of the track.** A reader forces fraction `1` only
  when `canScrollForward` is false **and** the expected count has been reached; otherwise it keeps
  the ratio to the expected total. That removes the "thumb parks at the bottom, then jumps up on
  the next page" loop.
- **A frame-time spring replaces the per-frame lerp.** `LumaScrollSpring` integrates in seconds
  (sub-stepped at 120 Hz), so 60 Hz and 120 Hz settle identically. Position is very slightly
  under-damped (ζ ≈ 0.86) for one soft settle; thumb length uses a softer, near-critically damped
  spring so a growing denominator reads as breathing rather than a one-frame shrink.
- **The follow loop lives through the linger.** A page that lands just after the finger stops still
  settles while the thumb is visible. A new gesture snaps to the measured position first, so a
  scroll never begins with a glide from a previous session.
- **The grab is relative.** The point of the thumb under the finger is preserved
  (`grabOffset`), so grabbing an edge no longer teleports the thumb centre to the finger. The list
  is only asked to move when the mapped index changes, instead of once per pointer event.
- **A scrub cannot promise unloaded items.** A paged grid can draw the thumb against the whole
  library but cannot move past its last loaded item. The drag therefore stops at the loaded edge
  with a 24dp elastic give (`ScrollIndicatorDefaults.ScrubGive`), and each event at that stop asks
  for the last loaded item so the page effect fetches the next page. On release the thumb travels
  at most that give back, never the hundreds of pixels a full-track drag used to glide. This is the
  honest physical stop; the alternative — drawing the thumb at the finger and snapping back — was
  the visible failure the owner reported.
- **The thumb answers the hand.** It firms and stretches with scrub speed (`scrubSpeed`, bounded to
  22%) and springs back on release. This is the only new decoration; it is bounded so it never
  reads as a rubber toy.

Verification is host-side and pure: `ScrollIndicatorGeometryTest` covers the item fraction, the
page-append stability with a known total, the loaded-edge guard, the intra-item clamp, the
spring's no-teleport rule, 60/120 Hz equivalence and settle. The Robolectric pixel test now also
pins the append end to end: a 100-row list inside a known 200-row surface, scrolled to row 40, then
the second page lands — the drawn thumb top does not move (within 2 px). Its control, the same
append without a known total, asserts the thumb visibly moves up, so the measurement has teeth.
A third pixel test drags the thumb beyond a loaded 100-item page inside a known 200-item surface:
the thumb is not drawn at the unreachable bottom, and release moves it at most the elastic give.
The existing pixel tests prove the thumb draws only while visible, hides after the linger, and
moves a real list when grabbed. Build: `:core:designsystem:testDebugUnitTest` green (6/6 in
`LumaScrollIndicatorTest`); `:feature:folders` and `:feature:people` tests green against the new
parameter.

The All date rail is unchanged except for its year labels: annotations are now faded by their
distance from the thumb (full inside ~5% of the rail, gone beyond ~23%), so the rail reads as a
local index of the years around the current place instead of a permanent list of every year. The
thumb, geometry, detents and scrub gesture on the main page are untouched.

### Device qualification (4 December 2026)

A 600-item folder was seeded on the emulator and opened through `luma://folder/3`. Three screen
recordings of repeated flings produced 285 frames with the thumb detected in the trailing margin:

| Run | Thumb top first→last | Net | Largest upward step |
|---|---|---|---|
| 1 | 306 → 433 px | +127 px | 1 px |
| 2 | 458 → 511 px (20.4% of the track ≈ 122 items) | +53 px | 1 px |
| 3 | 598 → 673 px (28.2% ≈ 169 items) | +75 px | 1 px |

Run 2 crosses the 120-item first-page boundary; run 3 is only reachable after the 256-item append
landed. The thumb never moved up beyond 1 px of sampling jitter.

A deliberate scrub was then recorded on the same build. The active thumb showed the **400 / 601**
pill, its top was 1389 px before release, and 1339 px after the spring settled: **50 px = 19 dp**,
inside the 24 dp give. The old behavior would have been a full-track glide from the bottom. The
thumb then faded after the 1800 ms linger. The emulator's system process later ANR'd (it is a
resource-starved shared emulator, not the app); the host tests and these recordings are the
qualification evidence.

### Person page follow-up (5 December 2026)

A person page still felt janky after the shared indicator landed. Four page-specific causes were
removed:

- **The label lambda was a `pointerInput` key.** A person page recomposes when a page lands or a
  suggestion arrives, replacing the date lambda and restarting the gesture recognizer mid-scrub.
  The indicator now reads the latest lambda through `rememberUpdatedState` and keys the handler only
  on the reader and threshold.
- **Dates were formatted per index in draw.** A person's photos are date-sorted, so the page now
  caches the formatted label per epoch day; repeated rows on the same day do not format again.
- **`nearbyCount` was published after the first photo page.** The thumb denominator briefly saw the
  face count without the nearby total when the page opened. `PersonPhotos` now publishes the nearby
  total before the first items, so the first frame already has the final denominator.
- **The prefetch instance was keyed on the whole photo list.** Every 120-photo append cancelled and
  rebuilt `ViewportPrefetch`. It now stays alive across appends and reads the latest photos/header
  count through updated state, so a page landing no longer cancels the prefetch batch.
- **The next page started too late.** The near-end trigger allowed only 30 items (about ten rows)
  of lead time against a 120-item database page; a fast scroll reached the loaded edge before the
  next page landed. It now keeps one full page (120 items) of lead time, so page N+1 is usually
  already present when the finger gets there. The condition is out of range once the new page
  grows `totalItemsCount`, so it still loads one page at a time.
- **Visible tiles recomposed on append.** The tile lambda captured freshly-created open/toggle
  callbacks, so every page append changed the lambda identity and recomposed the visible cells.
  The callbacks now come through updated state, and the nearby/open labels are resolved once per
  page instead of per tile.

`:feature:people` 73/0 and `:core:designsystem` 163/0 after the change; `:app:assembleDebug` green.

## Files

| File | Role |
|---|---|
| `core/designsystem/.../component/LumaScrollIndicator.kt:50` | `LumaListState` overload. |
| `core/designsystem/.../component/LumaScrollIndicator.kt:69` | `LazyGridState` overload. |
| `core/designsystem/.../component/LumaScrollIndicator.kt:88` | `ScrollState` overload. |
| `core/designsystem/.../component/LumaScrollIndicator.kt:125` | Reusable geometry holder (one per surface, no per-frame allocation). |
| `core/designsystem/.../component/LumaScrollIndicator.kt:167` | Pure geometry: fraction, clamped thumb length, inset-respecting offset. |
| `core/designsystem/.../component/LumaScrollIndicator.kt:204` | Pure RTL edge rule (right in LTR, left in RTL). |
| `core/designsystem/.../component/LumaScrollIndicator.kt:215` | Visibility rule: real range **and** non-zero reveal. |
| `core/designsystem/.../component/LumaScrollIndicator.kt:249` | Lazy-list metrics reader (draw-phase only). |
| `core/designsystem/.../component/LumaScrollIndicator.kt:282` | Lazy-grid metrics reader. |
| `core/designsystem/.../component/LumaScrollIndicator.kt:316` | Plain-scroller metrics reader. |
| `core/designsystem/.../component/LumaScrollIndicator.kt:331` | Reveal/linger/fade driver. |
| `core/designsystem/.../component/LumaScrollIndicator.kt:409` | Draw: local contact edge, then the pill. |
| `core/designsystem/.../component/LumaOverlays.kt:311` | `LumaBottomSheet`'s own body gets the thumb automatically. |
| `feature/all/.../DateRail.kt:381` | `MIN_ITEMS_FOR_RAIL` shared so the generic thumb steps in only when the date rail cannot appear. |

## Surface inventory

### Applied

| Surface | Site |
|---|---|
| Photo-picker grid and libraries too small for the date rail | `feature/all/.../TimelineGrid.kt:148` (one shared grid, opted in when the rail is absent) |
| All date-picker sheet (own inner list) | `feature/all/.../AllSheets.kt:276` |
| Folders / Collections root (both tabs) | `feature/folders/.../FoldersScreen.kt:385` |
| Folder and collection detail | `feature/folders/.../MediaGrid.kt:117` |
| Recently deleted | `feature/folders/.../RecentlyDeleted.kt:265` |
| Folders list/detail pane (expanded) | `feature/folders/.../FoldersListDetail.kt:220` |
| Sources | `feature/folders/.../Sources.kt:255` |
| Excluded folders sheet | `feature/folders/.../FolderSheets.kt:175` |
| Search results | `feature/search/.../ResultsGrid.kt:164` |
| Explore | `feature/search/.../ExploreContent.kt:143` |
| Things | `feature/search/.../ThingsContent.kt:77` |
| Search filters sheet | `feature/search/.../SearchSheets.kt:101` |
| Search region sheet | `feature/search/.../RegionSheet.kt:179` |
| People root | `feature/people/.../PeopleRoot.kt:582` |
| Person detail | `feature/people/.../PersonDetail.kt:463` |
| Choose-me | `feature/people/.../ChooseMe.kt:108` |
| People review | `feature/people/.../Review.kt:266` |
| Tag face | `feature/people/.../TagFace.kt:164` |
| People whole-group merge sheet (capped inner list) | `feature/people/.../PeopleSheets.kt` (`MergeSheet`) |
| People AI folder-scope sheet (capped inner list) | `feature/people/.../IndexedFoldersSheet.kt` |
| Organize collection/destination sheets (capped inner lists) | `feature/folders/.../OrganizeSheets.kt` |
| Search idle and no-result panels | `feature/search/.../SearchStates.kt` |
| Wardrobe setup | `feature/wardrobe/.../SetupContent.kt` |
| Editor and video-editor control panels | `feature/editor/.../EditorRoot.kt`, `.../VideoEditorRoot.kt` |
| Collage tool controls | `feature/all/.../create/CollageScreen.kt` |
| Diagnostics | `feature/diagnostics/.../DiagnosticsNavigation.kt` |
| Settings root | `feature/settings/.../RootPage.kt:110` |
| Settings child pages | `feature/settings/.../SettingsPage.kt:134` |
| Viewer details sheet | `feature/viewer/.../DetailsSheet.kt:307` |
| Memories list | `feature/memories/.../MemoriesContent.kt:225` |
| Memories person | `feature/memories/.../MemoriesPersonContent.kt:91` |
| Wardrobe items and outfits | `feature/wardrobe/.../ItemsContent.kt:234`, `:297` |
| Wardrobe item detail | `feature/wardrobe/.../ItemDetailContent.kt:150` |
| Saved outfit | `feature/wardrobe/.../SavedOutfitContent.kt:173` |
| Outfit builder | `feature/wardrobe/.../OutfitBuilderContent.kt:149` |
| Wardrobe review | `feature/wardrobe/.../ReviewContent.kt:116` |
| Trip capsule | `feature/wardrobe/.../TripCapsuleContent.kt:79` |
| Reference picker | `feature/wardrobe/.../ReferencePickerContent.kt:105` |
| Privacy document | `feature/onboarding/.../PrivacyScreen.kt:93` |
| Every default sheet body | `core/designsystem/.../component/LumaOverlays.kt:311` |

One thumb per viewport. Where a screen already has an outer vertical scroller, the nested grid is
deliberately left alone (outfit builder, wardrobe review).

### Skipped, with reasons

| Surface | Reason |
|---|---|
| All / Locked / selection grid when the date rail is eligible (`TimelineGrid.kt:132`) | The interactive date rail is already the position indicator on the trailing edge, and it appears on the same scroll/fling trigger. A second 3dp thumb at the same edge would overlap the rail, compete with an instrument the owner can actually use, and break one-owner-per-system. The photo picker, and a library below `MIN_ITEMS_FOR_RAIL` (where the rail is absent), opt into the quiet thumb (`AllNavigation.kt`, `DateRail.kt:381`). |
| Invitation callout (`InvitationCallout.kt:153`) | A short callout, not a scroll surface. |
| Add provider (`AddProviderSheet.kt:227`) | A short credential form inside a sheet/dialog. |
| Nested grids in `OutfitBuilderContent.kt:381` and `ReviewContent.kt:232` | Nested inside an outer scroller that already carries the thumb. One thumb per viewport. |
| Horizontal rails (`LazyRow`, `horizontalScroll`, mark-up/adjust panels) | Horizontal, out of scope for a vertical indicator. |
| Anything in `app/src/main` | No vertical scroll surface lives there; screens are assembled in feature modules. |

## Tests

- `core/designsystem/src/test/kotlin/app/luma/designsystem/ScrollIndicatorGeometryTest.kt` — pure
  geometry: zero range hides, insets clamp, 44dp floor at a 23k-item size, linear offset, RTL
  mirroring, visibility requires both range and reveal.
- `core/designsystem/src/test/kotlin/app/luma/designsystem/ScrollSurfaceCoverageTest.kt` - scans
  every production `src/main/kotlin` file for `LazyColumn`, `LazyVerticalGrid` or `verticalScroll`
  and fails if the file does not apply `lumaScrollIndicator`. The only allowlist entries are the
  developer component catalog and a KDoc mention. This is the guard against the class of miss the
  owner reported: top-level pages wired, child pages and sheets forgotten.
- `core/designsystem/src/test/kotlin/app/luma/designsystem/component/LumaScrollIndicatorTest.kt` -
  Robolectric native-graphics capture: a 100-row list draws a non-canvas pixel in the trailing strip
  while it animates and none after linger+fade; a 3-row list draws none. A second test puts a real
  finger down on the visible thumb and asserts the list jumps to that position. The thumb is drawn,
  not composed, so pixels and the real state index are the honest assertions.

## Build result and the sheet-scroll bug (22 November, later)

The full gate is green on the integrated tree: `:core:designsystem` **117**, `:core:data` **443**,
`:feature:people` **64**, `:feature:search` **97** - **721 tests, 0 failures** - plus
`:app:assembleDebug`. The Robolectric pixel test and the geometry test both pass.

Writing the picker test exposed a separate, larger defect. `LumaBottomSheet`'s
`NoOverscrollEffect.applyToScroll` returned `Offset.Zero` **without calling `performScroll`**, so
every touch scroll inside a sheet body was dead in both axes. Programmatic/semantic scrolling still
worked, which is why the existing sheet tests passed. The person picker could never be swiped; the
same bug silently disabled finger-scrolling in every bottom sheet.

Fixed by forwarding the delta: `applyToScroll(...) = performScroll(delta)`. Two regressions pin it:

- `LumaBottomSheetScrollTest.aBodyScrollsUnderAFinger` - a real `swipeUp` moves the body; the
  semantics-only path would have passed before the fix.
- `PersonPickerRowTest.aSidewaysDragInsideTheSheetMovesAHorizontalScroller` - a real `swipeLeft`
  moves a plain horizontal scroller inside the sheet. A control case outside the sheet proves the
  gesture itself is valid.

The picker is now a `LazyRow` that opens on the suggested/current face and fades its edges only
where more content exists (RTL mirrored); the first face is not assumed to be the useful one.

