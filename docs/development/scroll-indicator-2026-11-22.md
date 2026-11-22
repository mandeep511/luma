# Quiet vertical scroll indicator — 22 November 2026

## Brief

**WHO:** the owner scrolling a 23k-photo library one-handed at night, in a hurry.
**FEELING:** "it's moving exactly as far as I flicked." Orientation and position, nothing else.
**ACTION:** keep scrolling, or stop when the thumbnail they want is under the thumb.

Dials: **VARIANCE 2 · MOTION 2 · DENSITY 7.** The photos are the loudest element; this is chrome.
Killed directions: a Material track-and-thumb (a permanent lane competing with images), a fade-in
rail with date labels (a second navigation system), and a scroll-position bubble (wrong question for
a grid this dense).

## What it is

One 3dp pill with a fully rounded end, drawn after the scroller's content. No track, no arrows, no
touch target and no permanent presence. Content that fits draws nothing. The thumb appears while a
drag or fling is moving, lingers 600ms after motion stops, then fades.

### Exact dimensions

| Property | Value | Why |
|---|---|---|
| Thumb width | `3.dp` | A hairline that still reads at a glance on a photo grid. |
| Minimum length | `44.dp` | One-handed reach; in a 23k library the true share is under a pixel, so the floor is the whole signal. |
| Horizontal inset | `2.dp` from the trailing edge | Clear of the screen edge / gesture area; RTL mirrors to the leading edge. |
| Vertical inset | `12.dp` each end | Keeps clear of top bars and bottom chrome by default. Edge-to-edge roots add the status-bar height at the top (the All photo picker, Explore, Settings root); root grids pass their own bottom clearance (dock, action bar) through `insetEnd`. |
| Contact edge | `1.dp` | A local edge, not a glow or a scrim band. Defined below. |
| Track | none | A track would be a permanent lane across the photos. |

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
| Linger after motion stops | `600ms` | — |
| Fade out | `240ms` | `LumaEasing.Accelerate` |

The values live in `LumaDurations.SCROLLBAR_FADE_IN`, `SCROLLBAR_LINGER` and `SCROLLBAR_FADE_OUT`
(`core/designsystem/src/main/kotlin/app/luma/designsystem/theme/LumaMotion.kt:52`). Only opacity is
animated; the thumb's position and length update in draw from the live scroll state, so nothing
recomposes and no layout moves.

### Reduced motion

`LumaTheme.motion.reduced` swaps both fades for `snap()` but keeps the 600ms linger. The thumb is
shown and hidden instantly; it still does not flash on a stationary list, and it still leaves after
the same pause. No travel, scale or fade is added by this component, so the reduced path is the same
information with the ramp removed.

### Interaction and layout

The component is a `drawWithContent` modifier on the scroller itself. It adds no node, no `Box`
wrapper, no `pointerInput` and no semantics. It cannot steal a touch from a tile or a drag, and it
cannot shift content when it appears. The optional width growth while dragging was **not** added:
at MOTION 2 it is a second signal for the same fact, and the restraint is the design.

### Font scale

Nothing in the indicator uses text or sp-based geometry. It reads identically at font scale 2.0
because its width, length and insets are all dp.

### Position model

`ScrollState` gives an exact range. Lazy lists and grids expose item-sized layout facts rather than a
pixel content length, so the reader takes the visible span, derives the local item pitch, and maps
`firstIndex × pitch + offset` onto the range. This is monotonic and smooth on the uniform rows and
photo grids this app scrolls; it is an orientation cue, not a draggable scrubber. The minimum length
means the thumb never degenerates to a dot in a large library.

`canScrollBackward || canScrollForward` is the authority for "there is a range"; a layout estimate
never invents a thumb when the content fits. `ScrollState.maxValue` is the authority for plain
scrollers.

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
| Editor and video-editor rails (`EditorRoot.kt:315`, `VideoEditorRoot.kt:219`, `:254`) | These are tool rails beside a photo canvas, not reading scrolls. The canvas is the focus; a second position cue adds chrome. |
| Wardrobe setup (`SetupContent.kt:69`) | A short two-section setup form; it fits on the target phone and is not a browsing surface. |
| Search empty/error panels (`SearchStates.kt:70`, `:381`) | Short explanations, not lists. |
| Invitation callout (`InvitationCallout.kt:153`) | A short callout, not a scroll surface. |
| Add provider (`AddProviderSheet.kt:227`) | A short credential form inside a sheet/dialog. |
| Organize sheets (`OrganizeSheets.kt:134`, `:216`) | Capped 360dp picker lists inside sheets: deliberately short, nested secondary scrollers. |
| `PeopleSheets.kt:370` | File is owned by the concurrent People/person-picker work. The default sheet body still gets the automatic thumb; the capped inner list is not opted in to avoid a conflicting edit. |
| Nested grids in `OutfitBuilderContent.kt:381` and `ReviewContent.kt:232` | Nested inside an outer scroller that already carries the thumb. One thumb per viewport. |
| Diagnostics (`DiagnosticsNavigation.kt:131`) | Developer diagnostics, not part of the owner-facing scroll grammar. |
| Horizontal rails (`LazyRow`, `horizontalScroll`, mark-up/adjust panels) | Horizontal, out of scope for a vertical indicator. |
| Anything in `app/src/main` | No vertical scroll surface lives there; screens are assembled in feature modules. |

## Tests

- `core/designsystem/src/test/kotlin/app/luma/designsystem/ScrollIndicatorGeometryTest.kt` — pure
  geometry: zero range hides, insets clamp, 44dp floor at a 23k-item size, linear offset, RTL
  mirroring, visibility requires both range and reveal.
- `core/designsystem/src/test/kotlin/app/luma/designsystem/component/LumaScrollIndicatorTest.kt` —
  Robolectric native-graphics capture: a 100-row list draws a non-canvas pixel in the trailing strip
  while it animates and none after linger+fade; a 3-row list draws none. The thumb is draw-only, so
  pixels are the honest assertion.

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

