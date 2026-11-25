# Google Photos 8.0.0: the date instrument, reverse-engineered and adapted

**Date:** 25 November 2026
**Branch:** `main` working tree, after `07732ad`
**Status:** research plus implementation record. The rail, date pill and density readout in this
document are built; no device pass has been run.
**Artifact:** `validation/apks-2026-11-13/google-photos/base.apk` —
`com.google.android.apps.photos` 8.0.0.1011730683 (versionCode 52642450), base APK 74,846,184 bytes,
SHA-256 `4f9d0cda3651a81b34c3e2d770947a1c515c276c232d0e3180d3b19d00ca6889`. A genuine Google-signed
build (the earlier 7.56.0 teardown in
[google-photos-teardown-2026-11-13.md](../../development/google-photos-teardown-2026-11-13.md) is a
different version and is not merged with these numbers).

---

## Verdict first

Google Photos' best interaction idea is not a screen. It is that **time is a physical instrument**:
the date is on the edge of the library at rest, the label leads the content while scrubbing, the
header becomes a small floating pill instead of disappearing, and the density is named while the
fingers change it. That is the pattern family worth taking.

We built the five that fit this product:

1. **The rail rests as a mark**, so the instrument is visible before anyone scrolls.
2. **The label speaks at the speed of the finger**: year, then month, then day.
3. **A real de-clicked detent** replaces the old capture-window attraction.
4. **A floating day pill** takes over when the real header scrolls away; **a live density readout**
   names the stop during a pinch.
5. **A day header long-press takes the whole day** from a cold grid, not only after a photo has been
   selected.

We refused Google's curated year view, grid autoplay, auto-enlarged tiles and the bottom selection
panel. Each would either change what the library contains or duplicate a surface we already own.

---

## Method and evidence

### What was read

| Step | Tool | Artifact |
|---|---|---|
| Identity | `aapt2 dump badging` | version, SDK, splits |
| Resource values | `aapt2 dump resources`, `apktool d -s` | `res/values/dimens.xml`, `integers.xml`, `strings.xml`; `res/layout/*`; `res/anim/*` |
| Structure | decoded layouts | `photo_pager_fragment.xml`, `photos_photogrid_stickyheaders_*`, `photos_list_date_header_tall.xml`, `photos_gridactionpanel_impl_selection_count.xml` |
| Vocabulary | `strings.xml` | date pivot, year navigation, grid settings, fast-scroll |

Everything below is **DOCUMENTED** (read in the shipped artifact) unless labelled **INFERRED**.
No device was attached and no frame capture was taken, so placement inference and timing are
explicitly limited.

### The numbers that matter

| Surface | Google Photos 8.0.0 | Luma before this pass | Decision |
|---|---|---|---|
| Grid columns | 3 default, 4 compact (`photos_photogrid_calculator_default_column_count`, `…compact…`) | 3/4/5/7 pinch stops | Keep ours; the set is larger and already persisted |
| Grid gutter | 4dp (`photos_list_grid_spacing`) | 4dp (`GUTTER`) | Already matched |
| Date header | 48dp compact, 72dp tall / 64dp v2 (`date_header_height`, `photos_list_date_header_tall_height`) | 48dp min plus padding | Keep; ours is editorial, not a Material subtitle |
| Header edge padding | 16dp start / 16dp end | 8dp outer + screen margin | Keep ours |
| Sticky header | floating **centred** pill, min 40dp high, 18dp horizontal / 8dp vertical padding, max 136dp, header container ≥72dp, `hide_header_threshold = 150dp` | month chip top-start, fades 600ms after scroll | **Adapt**: full day, persistent while the header is gone, top-centre |
| Grid controls | 32dp floating pill/menu, but `photos_allphotos_gridcontrols_touch_target_min_size = 48dp` | pinch + View sheet only | **Adapt**: live readout, 48dp semantics |
| Fast-scroll thumb | 40dp wide, 69dp tall, 15dp distance threshold, 4dp hard-stop minimum (`photos_list_fastscroll_*`) | 3dp rail, 6/8dp thumb, 48dp hit strip | **Adapt** the label, not the chunky thumb |
| Scrubber label | 12sp scale label, 24dp radius, 16/8dp padding, right-left 12dp (`photos_list_fastscroll_new_scrubber_*`) | caption date bubble, sand pill | Keep our pill; make the text adaptive |
| Selection count | 56dp pill, 48dp min height, 8dp start margin, 8dp elevation | top-bar count | Refuse the bottom panel; keep our bar |
| Selection panel | peek 100dp / half 189dp, action carousel 72×80dp | top bar + Organize sheet | Refuse: a second selection home |
| Viewer top bar | 64dp (`photos_pager_top_bar_height`) | already themed | Already matched |
| Viewer top scrim | 96dp (`top_gradient_height`) | themed `ViewerTopScrim` | Already owned |
| Return chip | 120dp bottom margin (`…returnchip_compose_view_bottom_margin`) | dock clearance + 8dp | Already clears the dock |
| Memories | 28dp squircle radius, 24dp pager peek | feature/memories owns this | Out of scope |

### How Google actually draws the fast scroll

The first device look showed our month ticks reading as a comb. The artifact explains the
difference. `com.google.android.apps.photos.list.fastscroll.DateScrubberView` does **not** draw a
tick per month. Its `draw()` has three parts:

1. A **thumb drawable** (`0x7f080793`) with its own bounds and a 5dp shadow. Dimensions:
   `photos_list_fastscroll_thumb_width = 40dp`, `thumb_height = 69dp`,
   `thumb_bottom_height = 14dp`, `thumb_shadow_height = 5dp`.
2. A **section-label manager** (`Lamcv`) that positions date labels and culls the ones that would
   overlap. The culling is a `TreeMap` of occupied intervals: it removes the entries that collide
   (`TreeMap.subMap(...).clear()`) and draws a rounded rect plus text for each survivor
   (`Lamcw`: text, text paint, background paint, RectF, padding, major/minor flags).
3. A **scale label** near the thumb (`Lamco`) that follows the finger.

Label dimensions: `fastscroll_label_offset = 18dp`,
`photos_list_fastscroll_new_scrubber_scale_label_text_size = 12sp`,
`…label_text_size = 14sp`, `…scale_label_radius = 24dp`,
`…label_right_left_padding = 16dp`, hard-stop minimum **4dp**, distance threshold **15dp**.

The lesson is not "copy the 40×69dp handle". It is: **the rail is a labeled index, not a ruler.**
A sparse set of labels that do not collide is more intuitive than a mark for every month. Our
adaptation keeps the quiet 3dp rail and thumb but replaces the comb with year labels that are
culled exactly the same way; month ticks survive only when they have at least 24dp between them.

### Motion values (read from the artifact, not measured)

| Asset | Value | Use |
|---|---|---|
| `photos_animations_fade_in` | 200ms alpha | content arrival |
| `photos_animations_fade_out_short` | 75ms alpha | chrome out |
| `photos_animations_toolmode_slide_in_bottom` | 270ms, fast-out-slow-in | tool panels |
| `photos_theme_slide_up_in_animation_duration` | 275ms | sheet/theme |
| `photos_theme_slide_down_out_animation_duration` | 210ms | sheet/theme |
| `bottom_sheet_slide_duration` | 150ms | Material sheet |
| `photos_pager_page_margin` | 24dp | pager page spacing |

These are their timings. They do not override our lens: the same jobs have our `focus`, `carry` and
`glide` springs, and the viewer's 200ms old-layer-out develop is already documented from 7.56. We
copy the **asymmetry** (fast chrome out, slower content in), not the constant.

### What the artifact actually says about the date

- `photos_list_date_header_longpress_a11y_label_v2` = **"select all items for this date"**.
  The earlier research inferred a tap; the accessible label says **long press**. The two can
  coexist (tap = collapse pivot, long press = select the day), but placement is INFERRED.
- `photos_list_collapsing_pivot_description` / `…expansion_pivot_description` = "Pivot that collapses
  / expands this date section when tapped."
- `photos_allphotos_gridcontrols_date_header_toggle` = "Show dates in grid".
- `photos_allphotos_gridcontrols_showcase_subtitle` = "Automatically enlarge photos in your grid to
  highlight notable moments" — refused, because equal cells are what make a contact sheet scannable.
- `photos_photoadapteritem_videoplayerbehavior_settings_impl_title` = "Photo grid playback" —
  refused; it spends decode and battery on motion the user did not cause.

---

## The taste brief

```text
WHO:        the owner with 20 000+ photos on one phone, one-handed at 11pm, looking for one afternoon.
FEELING:    "I can grab any year without leaving the photos."
ACTION:     drag the edge, stop on a day, open it.
ONE THING:  time is a place you can grab, not a label you chase.
KILLED:     a permanent scrollbar lane across the photos; a full-screen year/month browser as the
            primary way to navigate; Google's curated year view that hides receipts and screenshots.
MOMENT:     a hairline is already there at rest; one small scroll brings the rail up, the year says
            "2024" before the grid catches up, and the pill names the day you stop on.
```

**Lane:** contact sheet with a date instrument.
**Dial:** VARIANCE 5 · MOTION 4 · DENSITY 7 (the project defaults). The photos stay the highest
contrast element; every new piece is either a hairline or transient.

---

## What we took, ranked

### 1. The instrument is visible at rest (S)

Google's fast-scroll thumb is a real, visible object with a 40dp hit width; ours faded in only after
a scroll. That is a discovery bug, not minimalism.

**Built:** a 2dp × 22dp mark at the current fraction, content-coloured at 70% with a 1dp canvas edge
(the same two-tone rule as the list scroll thumb), fading out as the full rail fades in. The mark is
ink, not a control: the 48dp finger strip exists only while the rail is really up, because an
invisible edge strip would eat the tap that belonged to a tile. A scroll brings the full rail, ticks
and thumb; the mark is what tells a first-time user it is there.

*Why it is ours:* it is the same two-tone grammar as the list thumb, so it is not a new control
family. It tells the truth before it is touched (it sits where the grid is), and it costs two
rounded rectangles in draw.

*Trade accepted:* the instrument is discoverable at rest but not grabbable until it is up. That is
deliberate. A hidden 48dp strip on the photo edge is a worse bug than one small scroll; the date
pill and date picker remain the always-available controls.

### 2. The label leads the content (S)

Google's scrubber exposes a scale label while scrolling. Apple's changes the grid's scale. We keep
one unfiltered grid and let the **label** run at the speed of the finger.

**Built:** the bubble says the **year** above 700dp/s, the **month** above 150dp/s, the **day**
below. The level is one `Int` state that changes only when a one-pole smoothed speed crosses a
threshold, so a frame never recomposes the rail. This is exactly the granularity table in
[motion.md](../../design/motion.md) section 3.4, now implemented.

*Why it is ours:* the coarse fact leads without changing membership. A fast scrub is not asked to
read "24 Aug 2026" in 8px of travel; a slow one still earns the exact day.

### 3. A de-clicked detent, not a magnet (M)

The old rail used a capture window, a maximum pull and hysteresis: a magnet that has to be tuned
against tremor. Google's scrubber is a hard-stop rail; ours can do better and stay 1:1.

**Built:** `LumaDetentWarp` now drives the rail. The content lingers at a boundary while the finger
keeps moving, then catches up. The finest legible level wins: months in a small library, years when
months are under 16dp apart. Strength fades between 80 and 240dp/s. The thumb is drawn at the
finger; only the content is warped. Release settles only inside half a detent window and only when
the content is within 1.5 rows.

*Why it is ours:* it is the lens language's "de-clicked detents" applied to the date, and it removes
the old model's state (no hysteresis, no capture window). Fast scrubs never slow down.

### 4. The date survives the header (S)

Google's current grid does not let the date vanish: the real header scrolls, and a centred pill with
the date (and place) stays. Ours had a month chip that faded out 600ms after the scroll stopped —
absent exactly when a person stops to look.

**Built:** `FloatingDatePill` says the **full day** (not just the month), appears only when the real
header is gone (first visible item is media, or a header dragged past 28dp), stays while the header
is gone, opens the date picker, and yields to the "New items" pill and an active pinch. Text is a
derived state at day granularity; only opacity and a 4dp lift animate.

*Why it is ours:* a local archive should never make the date a guess. We took the behaviour, not the
Material cards-inside-a-pill styling or the place line we do not have.

### 5. Name the density while the fingers change it (S)

Google surfaces density as a 32dp visual control with a 48dp target and a settings section. Ours is
already a direct pinch, so the missing half was **feedback**, not a control.

**Built:** `DensityReadout`, a small leaf pill ("4 per row") over the grid, only while pinching, with
one `Detent` tick per committed stop. The count changes only on commit; the pill is absent otherwise
and is not part of the chrome.

### 6. The day is a handle before anything is selected (S)

Google's date header carries the accessibility label **"select all items for this date"**, and its
pivot labels distinguish a tap that collapses the section. Our day pivot existed only while
selection mode was already active: the user had to long-press a photo, then press the header.

**Built:** a **long press** on a header is now the cold-grid entry. It opens the mode immediately
(`SelectionState.begin()`), so Back and the close control are live while the day's ids resolve, then
adds the day in one `hold()` and starts the same single sweep. While selecting, a tap still works;
under inverted select-all the header stays a label.

*Why it is ours:* the date is the batch unit, and the gesture that takes it should start at the date,
not at a photo inside it. This uses the existing selection model and sweep; no second id set.

*Open:* whether a tap (rather than a long press) should also take a day from a cold grid. That would
compete with the header as a reading label; the long press is the conservative evidence-backed
choice.

---

## Amendment after the first device look (25 November)

The first installed build drew a month tick whenever it had 16dp. On the 21,890-photo library the
right edge read as a comb: technically a ruler, practically noise. The artifact then showed how
Google avoids exactly that (sparse labels, collision culling; see above). The follow-up build:

- raises the minor tick spacing to **24dp**, so the dense library shows year majors only;
- adds **year labels** as small surface pills, collision-culled like `DateScrubberView`'s labels;
- gives the generic list thumbs the same **label pill** during scroll, instead of bare caption text.
  Only People and Person detail currently pass a `labelAt`; pages without a section name stay quiet
  and use the honest position only while scrubbing.

This also makes the two (All rail, generic thumb) one visual grammar without making the generic
thumb permanent chrome.

## What we refused

| Pattern | Evidence | Why it would hurt us | What we do instead |
|---|---|---|---|
| **Curated Years/Months** | Apple's documented years/months hide receipts, whiteboards and screenshots | A gallery that hides a receipt is not an archive | Coarse labels and a date picker; membership never changes |
| **Auto-enlarged grid tiles** | `…showcase_subtitle` | Breaks the equal-cell geometry that makes a contact sheet scannable; promotes content the user did not ask for | Equal cells; notable moments belong to Explore/Memories |
| **Photo grid playback** | `…videoplayerbehavior_settings_impl_title` | Decode and battery for motion the user did not cause; fights reduced motion | Play on open only |
| **Bottom selection panel** | `photos_gridactionpanel_peek_height = 100dp`, action carousel 72×80dp | We already own a selection bar and an Organize sheet; a third home for the same actions is the drift this product forbids | Keep the top bar + Organize sheet; revisit only if the bar cannot hold a new action |
| **A permanent scrollbar lane** | Material's track-and-thumb | A lane across the photos competes with them | A mark at rest, full rail only while moving or grabbed |
| **Chunky fast-scroll thumb** | 40×69dp | It is a platform scrollbar, not a photographic instrument | Our 3dp rail with a 6/8dp thumb and a 48dp hit strip |
| **Content search / cloud cleanup** | Photos' free-up-space requires backup | A local gallery cannot borrow that bargain | Clear derived caches only; never originals |

---

## Implementation record

| File | Role |
|---|---|
| `feature/all/.../DateRailMath.kt` | Pure decisions: detent level, boundary, speed-to-label, one-pole smoothing, release settle, rows. |
| `feature/all/.../DateRail.kt` | Rest mark wiring, visibility-gated finger strip, warp gesture, adaptive label, settle, haptics, 48dp a11y node. |
| `feature/all/.../AllStates.kt` | `FloatingDatePill`, `DensityReadout`. |
| `feature/all/.../AllNavigation.kt` | Date-pill visibility, pinch preview columns, density tick, cold day-header entry, call-site wiring. |
| `feature/all/.../TimelineGrid.kt`, `SelectionState.kt` | Long-press day header, the `begin()` cold selection mode, the shared hold path. |
| `feature/all/.../DateLabels.kt` | Cached localized year label. |
| `core/designsystem/.../LumaDateScrubber.kt` | `restMark` drawing, layer-alpha fade, year annotation labels with collision culling, adaptive tick density, header long-click. |
| `core/designsystem/.../LumaScrollIndicator.kt` | Scroll label is a surface pill; width-capped and ellipsized so a long name cannot run off screen. |
| `feature/folders/.../FoldersScreen.kt`, `RecentlyDeleted.kt` | Page-owned scroll labels: folder label and trashed item name. |
| `core/designsystem/.../LumaMotion.kt` | Label thresholds and smoothing token. |
| `feature/all/src/main/res/values/strings.xml` | `all_density_readout`. |
| `feature/all/src/test/.../DateRailMathTest.kt` | 8 pure tests. |

### Performance contract

- **No per-frame recomposition.** The bubble text changes at day/month/year granularity; the label
  level is one `Int`; the density count changes on commit; the date pill text is a derived state at
  day granularity. Gesture and draw read state in lambdas.
- **No layout per frame.** The thumb, rest mark, ticks, held spans and label are draw only; the rail
  is a recorded graphics layer whose `alpha` is a layer property.
- **No allocations in the hot path.** The label's alpha is a `Color` value-class copy; offsets and
  sizes are value classes; tick skipping is a single pass with one float.
- **Layer reuse.** The rail and ticks are recorded once per size. A fade sets `railLayer.alpha`;
  nothing re-records per frame.
- **Recomposition test still passes** (`core:designsystem` scoped suite).

### Accessibility

- The rail's semantics are one 48dp-wide node, not the grid. The previously ignored
  `dateRailAccessibilityTargetDoesNotCoverThePhotoGrid` now runs and passes.
- The date pill is a button labelled by its date with "Choose a date"; it is cleared from semantics
  while hidden.
- The density readout is a polite live region only while visible; it says "4 per row", the same
  vocabulary as Settings.
- No state is carried by colour alone: the held day has a count and a bronze rule; the rail mark has
  a canvas edge; the density readout is text.

### Reduced motion

The detent strength is 0, so the rail is a direct 1:1 mapping and nothing settles after release. The
rest mark stays. Fades use the existing 120ms reduced tween. The date pill does not lift; the
density readout does not scale. Direct manipulation is never slowed.

---

## Rubric

| # | Dimension | Score | Why |
|---|---|---|---|
| 1 | Specificity | 5 | The rail's mark uses the product's own two-tone scroll grammar; the label thresholds are the lens's, not Material's. |
| 2 | Intent | 5 | One sentence: grab time without leaving the photos. Every piece serves it. |
| 3 | Honesty | 5 | The mark is where the grid is; the label never claims more precision than the speed can carry; density names the real stop. |
| 4 | Restraint | 3 | Three new pieces exist (mark, pill, readout), each conditional. A fourth would be chrome. |
| 5 | Boldness | 3 | The year leading the content is the one risk; the rest is quiet. |
| 6 | Coherence | 5 | Same lens physics, same two-tone edge, same date vocabulary as the header and rail. |
| 7 | Rhythm | 3 | The date pill is persistent by design; that is one sustained note over a moving grid. |
| 8 | Medium-fit | 5 | One hand, 20k items, offline, after a kill; nothing decodes, nothing waits. |
| 9 | Consequence | 5 | It changes what a person can do: see time before touching, grab a year in one scroll, then act on the day. |
| 10 | Memorability | 5 | "It tells you the year before you get there." |

**44/50**, no 1s, with 5s in Specificity, Honesty and Memorability. The pass bar is 38.

---

## Verification

| Gate | Result |
|---|---|
| `:core:designsystem:compileDebugKotlin` | pass |
| `:feature:all:compileDebugKotlin` | pass |
| `:core:designsystem:testDebugUnitTest` | pass |
| `:feature:all:testDebugUnitTest` | 35 tests, 0 failures, 1 pre-existing skip |
| `:feature:folders:testDebugUnitTest` | pass |
| `:app:assembleDebug` | pass |
| `DateRailMathTest` | 8 tests, 0 failures |
| `SelectionStateTest.beginOpensTheModeBeforeItsFirstPhotoIsKnown` | pass |
| `AllScreenTest.longPressingADayHeaderTakesTheWholeDayFromAColdGrid` | pass |
| `AllScreenTest.aDayHeaderDoesNotBlockTheGridScroll` | pass |
| `AllScreenTest.dateRailAccessibilityTargetDoesNotCoverThePhotoGrid` | runs (was `@Ignore`), passes |
| Device | **not run.** No Pixel attached in this pass. |

## What is still unverified

| Claim | Status | Cheapest experiment |
|---|---|---|
| The rest mark reads as a mark, not dust, over real photos | UNMEASURED | Screenshot a white sky, a night frame and a document at 1x; step the rail at 240fps |
| 16dp is the right minimum detent spacing in the hand | UNMEASURED | A/B 12/16/20dp with a 23k library on the Pixel 9 |
| 700/150dp/s are the right label thresholds | UNMEASURED | Screen-record 20 scrubs; count label changes per gesture |
| The date pill should be centred rather than top-start | INFERRED from the artifact | One-handed reach test; compare with the existing title position |
| Google's date header uses long press vs tap for day selection | INFERRED from the a11y label; we ship long press | A runtime hierarchy dump or a recorded walk |
| The cold `begin()` does not read as "0 selected" for too long | UNMEASURED | A 240fps recording of a cold header long press; measure the gap to the day's count |
| A month tick at 16dp is legible at font scale 2.0 | UNMEASURED | Screenshot the rail at 1.0/1.3/2.0 |

---

## Source ledger

| ID | Source | Establishes |
|---|---|---|
| **P8** | `validation/apks-2026-11-13/google-photos/base.apk`, 8.0.0.1011730683 | All resource values and strings above |
| **P8-L** | decoded `res/layout/photos_photogrid_stickyheaders_sticky_date_header.xml`, `…redesign_combined_header.xml`, `photos_list_date_header_tall.xml`, `photo_pager_fragment.xml`, `photos_gridactionpanel_impl_selection_count.xml` | Sticky pill structure, 72dp header, top bar and selection count structure |
| **P8-A** | decoded `res/anim/*`, `res/values/integers.xml` | 200/75/270/275/210/150ms values |
| **P7** | [google-photos-teardown-2026-11-13.md](../../development/google-photos-teardown-2026-11-13.md) | 7.56 viewer ladder, 200ms quality fade, 3% aspect guard |
| **L1** | [motion.md](../../design/motion.md) | Springs, detent warp, label granularity, reduced motion |
| **L2** | [all-timeline.md](../all-timeline.md), [gallery-patterns-2026-11-16.md](gallery-patterns-2026-11-16.md) | Prior competitor study; date-as-batch, refusals |
| **L3** | `feature/all`, `core/designsystem` | What we already own and what changed in this pass |

## Follow-through: one selection grammar across the grid (25 November 2026)

The rail work exposed a product-level inconsistency: All had drag-select, gesture-owned long
press, a still grid, and a per-tile viewer affordance; folder detail, person detail and Recently
deleted had none of the four. Google Photos keeps those behaviours in every photo surface, and so
should we.

- The gesture moved to `core/designsystem/.../gesture/LumaGridGestures.kt` (`lumaGridGestures`,
  `LumaGridDragSelection`). One slop gate, one edge auto-scroll, delta-only range writes, and a
  reversible range. All, folder detail, person detail and Trash now share it.
- The contextual bar is the **same top bar with a different voice**, not a shorter replacement, so
  the grid never reflows when it opens. All's bar floats over the grid for the same reason.
- Selection no longer insets the photo. The ring/check do the work on the photo's real bounds.
- The selected-tile expand disc is on every selected photo; dense grids shrink the target instead
  of dropping the affordance.
- The generic scroll thumb follows its target with a short settle, so a lazy page append no longer
  makes it jump. That is the same "instrument, not a ruler" principle applied to unknown totals.