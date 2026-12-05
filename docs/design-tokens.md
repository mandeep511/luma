# Gallery — design-token and motion digest (pearl theme)

Stack-agnostic, implementation-ready. Compiled 2026-10-09.

**Provenance tags**
- **SPEC**: stated in the finalized spec text (`docs/spec.md`, formerly `gallery-docs/gallery-finalized-specs.md`; §"Visual and component rules", §"Proposed colour tokens", §"Proposed dimensions and motion", screen contracts). The spec itself calls the numbers "proposed / starting specification".
- **BOARD**: read by eye from a raster (`design/system/0N-*.png` boards or `design/mocks/NN-*.png` mocks). Approximate only. Hex values tagged BOARD are eyeballed estimates, not pixel samples.
- **INFERRED**: my recommendation, filling a gap. Where it comes from a research report (`docs/research/*.md`, non-normative), the source is cited.

Source precedence: SPEC > system boards > mocks > `pearl-screen-contracts.json`. The old charcoal blueprint and review values are ignored.

---

## 1. Color

### 1.1 Core palette (light / "pearl"). Only theme defined.

| Token | Hex | Tag | Notes |
|---|---|---|---|
| `canvas` | `#F6F2EB` | SPEC (board 01 confirms) | App background ("matte ivory") |
| `surface` | `#FFFCF6` | SPEC | Cards, sheets, dock, dialogs |
| `ink` | `#30261B` | SPEC | Primary text and icons ("dark taupe") |
| `muted` | `#786B5C` | SPEC | Secondary text, inactive dock labels, metadata |
| `bronze` | `#7A542E` | SPEC | Restrained accent: links, focus, checks/radios, switch ON, progress, AI sparkle |
| `sand` | `#EEDFCB` | SPEC ("Sand active fill") | Primary button fill, active segment/dock item, selected fill |
| `line` | `#DDD3C5` | SPEC | Hairlines, dividers, outlines, date-header rule |
| `success` | `#586A48` | SPEC | Status cues only (board 06 ready check, board 03 indexed ring) |
| `error` | `#9A423C` | SPEC | Error/destructive status and destructive confirm |

Spec rule: status colours are for status cues only, not decoration. Photos carry most of the colour ("Photos lead", board 01).

### 1.2 Derived/state colors (not in spec text)

| Token | Value | Tag | Seen in |
|---|---|---|---|
| `sand-pressed` | ~`#E4D0B6` (sand darkened about 5%) | BOARD 06 | Primary button pressed |
| `sand-hover` | ~sand with +2–3% ink overlay | BOARD 06 (barely distinct) / INFERRED | Pointer hover only |
| `disabled-fill` | ~`#EFEBE5` | BOARD 06/07 | Disabled button / field |
| `disabled-content` | ~`#B8AEA2` (≈ ink @ 35–38%) | BOARD 06/07 | Disabled label/icon |
| `focus-ring` | `bronze` @ 1.5–2dp | BOARD 06/07 | Button and field focus |
| `selected-outline` | ~`#D9BE96` (sand-gold) 2dp | BOARD mock 03/08/12/16 | Selected tile, selected person ring, selected tray item |
| `selected-row-fill` | ~`#F3E9DB` + ~`#D9C3A5` border | BOARD mock 19 | Selected radio card |
| `info-tint` | ~`#F1E8DA` | BOARD mock 07 | "Review 4 matches" banner, icon wells |
| `icon-well` | `sand` or `canvas` circle | BOARD mocks 18/07/12 | Leading icons in list rows |
| `error-tint` | ~`#F4DDD8` | BOARD 07 | Icon well behind trash glyph in confirm dialog |
| `on-error` | `#FFFFFF` / `surface` | BOARD 07 | Label on filled destructive button |
| `snackbar-bg` (dark variant) | ~`#4A3B2D` | BOARD 07 | Dark snackbar (conflicts with mock 18, see §6) |
| `on-snackbar` | `surface` | BOARD 07 | |
| `skeleton` | ~`#E6E1DA` tiles, ~`#DFD9D0` bars | BOARD 07 F | Loading grid |
| `progress-track` | ~`#EEE6DA` (≈ sand/line) | BOARD 07 H, mock 18 | |
| `progress-fill` | ~`#8F6C4B` (bronze-taupe; read as `bronze`) | BOARD 07 H, mock 18 | Recommend `bronze` |
| `crop-scrim` | black @ ~40-50% | BOARD 05, mock 10 | Dimmed outside crop |
| `media-stage` | `#12100D` (Night950) in both themes | VISUAL (Google Photos 7.8 video editor, 5 Dec 2026) + INFERRED | Full-bleed ground behind video editing: video is emissive, so a near-black stage removes letterbox seams. Not pure black |
| `on-media` (handles, thirds, face box, object contour) | `#FFFFFF` / `surface`, thin | BOARD 05, mocks 08/09/10/11 | Thirds lines about 1dp at ~60% |
| `media-overlay-button` | `surface` @ ~85–90% circle | BOARD 04, mock 04 | Pin/overflow on folder covers |
| `offline-badge` | ink @ ~60% circle + white glyph | BOARD mock 04 | SD unavailable cover badge |
| `elevation-shadow` color | warm ink (`#30261B`) at low alpha | BOARD 01 / INFERRED | See §3.4 |

### 1.3 Semantic role map

| Role | Token | Tag |
|---|---|---|
| background | canvas | SPEC |
| surface / surface-elevated (dock, sheet, card, dialog) | surface (+ shadow when floating) | SPEC + BOARD 01 "Elevated surface – gently floating" |
| on-surface / on-background | ink | SPEC |
| on-surface-variant | muted | SPEC |
| outline / divider | line | SPEC |
| accent (interactive emphasis, links like "Coverage", "View photo", "Skip", "Undo") | bronze | SPEC + BOARD 03/mocks 06/08/13/18 |
| primary-container (primary CTA, active segment, active dock item) | sand; content = ink | SPEC ("pale sand and dark text") |
| secondary action | transparent + `line` outline (or quiet text); content = ink | SPEC (no color for outline given; BOARD varies, §6) |
| selection | sand fill and/or selected-outline + bronze/ivory check glyph (never color alone) | SPEC rule + BOARD |
| AI accent | **none defined**. AI is signalled by a sparkle glyph in bronze/ink plus explicit text labels ("Generated preview", "Optional") | BOARD 05/06, mocks 10/16/17/20. See §6 |
| destructive | error (filled confirm button, white text) + explicit label + separate confirm | SPEC + BOARD 07 |
| success / ready | success | SPEC |
| scrim (modal) | **undefined**. INFERRED: ink @ 32% | INFERRED |
| scrim (crop outside) | black @ ~45% | BOARD |

### 1.4 Contrast check (WCAG, computed from the SPEC hexes)

| Pair | Ratio | Verdict |
|---|---|---|
| ink / canvas · surface · sand | 13.3 · 14.5 · 11.3 | Pass AAA |
| muted / canvas · surface | 4.64 · 5.06 | Pass AA body (just) |
| **muted / sand** | **3.96** | **Fails AA body.** Avoid muted text on sand (e.g. "Optional" on segment, disabled labels) |
| bronze / canvas · sand | 6.0 · 5.1 | Pass AA |
| success / canvas | 5.27 | Pass AA |
| error / canvas · white on error | 5.85 · 6.52 | Pass AA |
| **line / canvas** | **1.33** | **Fails 3:1 non-text** (WCAG 1.4.11) when the outline is the only boundary of a control (secondary buttons, fields, radio cards) |
| **sand / canvas** | **1.17** | Selected/primary fill is not perceivable as a boundary. Pair it with a label, icon, check, or underline |

### 1.5 Dark theme
**Not specified anywhere** (spec, boards, mocks). See §6.

### 1.6 Background/material treatments

| Treatment | Value | Tag |
|---|---|---|
| Plain | `canvas`, default everywhere | SPEC + BOARD 01 |
| Header light | Static faint diagonal light streaks, header region only. Never continuous behind media | SPEC (optional) + BOARD 01 + all mocks |
| Fine grain | Subtle noise texture | BOARD 01 only (not in spec, §6) |
| Real-time blur / glass | **Avoid dependence** | SPEC ("Avoid ... expensive real-time blur dependence") |
| Face redaction blur | Content-level Gaussian blur inside an oval, plus dashed white outline (~1.5dp, dash ~4/3) | BOARD mock 11. Export flattens it (SPEC) |

---

## 2. Typography

### 2.1 Families

| Role family | Spec wording | Board label | Concrete font | Tag |
|---|---|---|---|---|
| Serif (editorial) | "editorial serif titles/date groups"; reserved for editorial titles and dates | "Editorial serif" | **Unnamed.** Board looks like a high-contrast transitional text serif | SPEC / BOARD |
| Sans (UI) | "readable modern sans controls"; item labels, controls, source names, status text | "Humanist sans" | **Unnamed.** Board looks like a Google-Sans-like humanist grotesque | SPEC / BOARD |

Spec line 15: the boards are rasters "not ... bundled font files". INFERRED candidates for evaluation: serif such as Source Serif 4 / Newsreader / Fraunces (low-opsz); sans such as Google Sans Flex / Inter / Figtree. These are placeholders only and need a decision.

### 2.2 Scale

| Role | Family | Size/line (sp) | Weight | Tracking | Tag | Examples |
|---|---|---|---|---|---|---|
| `display` | serif | 32/36 | Regular 400 (BOARD look) | 0 (INFERRED; board looks slightly tight, about −0.5%) | SPEC size, BOARD family | "All", "Folders", "Explore", "Whose clothes?" |
| `headline` *(missing in spec)* | serif | ~24–28 / 30–34 | 400 | 0 | **INFERRED** from mocks | Child app-bar titles "People", "Review matches", "Share safely", "Beach evening"; sheet titles "Organize 3 photos", "Move to a different person"; dialog title "Move 1 copy to trash?"; empty state "No matches yet" |
| `section` *(missing)* | serif | ~20–22 / 28 | 400 | 0 | **INFERRED** from mocks 05/12/15/20 | Explore card headers "People", "Wardrobe"; "Photos to use"; "Seen in 3 photos"; "Source items" |
| `date` | serif | 18/24 | 400 | 0 | SPEC + BOARD 02 | "24 Aug 2026 · Goa" (place segment in `muted`), viewer top-bar date |
| `title` | sans | 18/24 | Regular/Medium (BOARD looks 400–500) | 0 | SPEC size, BOARD 02 family | "Linen shirt" item title, "3 selected", list-row titles |
| `control` | sans | 16/20 | Medium 500 (INFERRED) | +0.1sp (INFERRED) | SPEC + BOARD 02 | Buttons, chips, segments, dock labels, toolbar labels |
| `body` | sans | 14/20 | 400 | 0 | SPEC + BOARD 02 | "86 photos · Internal", row subtitles, helper text |
| `caption` | sans | 12/16 | 400 | +0.2sp (INFERRED) | SPEC + BOARD 02 | "Generated preview" label, "Optional" badge, rail month "Aug", field labels |
| `overline` | sans caps | ~11/16 | 500 | wide (~+1.5sp) | BOARD 02 only (board chrome, not product) | Do not ship unless needed |

Rules (SPEC): type scales with system font size ("readable large-font reflow"; dock must not be forced undersized). Use non-color selection cues. Numerals in metadata (dates, counts) stay in sans except editorial date headers. Weights and tracking are **not specified** (§6).

---

## 3. Spacing, shape, elevation, layout

### 3.1 Spacing

| Token | dp | Tag |
|---|---|---|
| base unit | 4 | SPEC |
| `space-1..6` | 4, 8, 12, 16, 24, 32 | SPEC + BOARD 02 |
| screen horizontal margin (non-grid content) | 16 (INFERRED from mocks; 24 for display titles looks plausible) | BOARD mocks / INFERRED |
| list row height (icon + title + subtitle) | ~72 | BOARD mocks 03/18 / INFERRED |
| touch target min | 48 | SPEC (board 04 icon button 48×48; board 07 "48dp interaction area") |

### 3.2 Radii

| Token | dp | Tag | Applies to |
|---|---|---|---|
| `radius-image` | 8 | SPEC | Photo tiles, thumbnails, covers, cutout tiles |
| `radius-card` | 16 | SPEC | Cards, list-row cards, Explore space cards, banners, ratio tiles (BOARD looks ~12), fields (BOARD ~10–12) |
| `radius-sheet` | 24 | SPEC | Bottom sheets (top corners), dialogs (BOARD ~24) |
| `radius-pill` | full | SPEC | Buttons, chips, dock, segments, Search circle, date bubble, progress, snackbar (BOARD ~16) |
| `radius-check` | ~4 | BOARD 07 | Checkbox |
| `radius-face-box` | ~12 | BOARD mock 08 | Face selection rectangle |
| circle | 50% | BOARD | Person avatars (Explore, sheet), icon wells, AI Search, selection badge |

### 3.3 Grids and densities

| Grid | Columns | Gutter | Outer inset | Cell | Tag |
|---|---|---|---|---|---|
| Photo grid (All, Date scrub, Selection) | 3 (default) | 4dp | 8dp | Square, equal | SPEC |
| Photo grid alt densities | 2 / 3 / 4 / 6 by width + pinch | 4dp (INFERRED keep) | 8dp | Square | INFERRED (research all-timeline.md: "prototype candidates") |
| Search results | 3 | 4dp | 8dp | SPEC "stable 3-column"; mock 06 shows portrait ~0.9:1 (§6) | SPEC / BOARD |
| Wardrobe items | 2 | 12dp | 16dp | Square, equal; label below | SPEC |
| Folders | 2 | ~12–16dp | 16dp | Cover + 2 label lines | SPEC cols / BOARD spacing |
| People | 2 | ~12–16dp | 16dp | Rounded-square cover (mock 07) | SPEC cols / BOARD |
| Explore people preview | 3 circles | n/a | 16dp in 16dp card | | BOARD mock 05 |
| Source/evidence strips (item detail, generated preview, generation choice) | 3 | 4–8dp | 16dp | ~square / 1:1.3 | BOARD |
| Wardrobe setup examples | 4 | 4dp | 8dp | Portrait | BOARD mock 12 |
| Outfit tray | 4 (3 items + Add) | 8dp | 16dp | Portrait | BOARD mock 16 |
| Bottom content inset (root screens) | ≥ dock height + dock gap + gesture inset | n/a | n/a | n/a | SPEC (final row scrolls above dock); value INFERRED = 52 + 12 + 8 = 72dp + system inset |

### 3.4 Elevation / shadow (values not in spec; BOARD 01 shows "Base surface: flat" vs "Elevated surface: gently floating")

| Level | Use | Shadow (INFERRED) |
|---|---|---|
| 0 flat | Canvas, inline cards (Explore, list cards often just `surface` + `line`) | none |
| 1 raised | Folder/person cards, chips (Filter), View-options circle | y 1dp, blur 3dp, ink 6% + y 2dp, blur 8dp, ink 4% |
| 2 floating | Dock, AI Search circle, selection toolbar, viewer context pill, date bubble (board 03) | y 4dp, blur 16dp, ink 8% |
| 3 modal | Bottom sheet, dialog, snackbar | y 8dp, blur 24dp, ink 10% + modal scrim |

Android/Compose mapping (INFERRED): use tonal `surface` plus custom warm shadow. Default Material elevation shadows read too grey/cold for this palette.

### 3.5 Root dock geometry

| Property | Value | Tag |
|---|---|---|
| Height | 52dp | SPEC + BOARD 03 |
| Dock width @360dp | 204dp | SPEC |
| Gap dock→Search | 8dp | SPEC |
| AI Search circle | 52dp | SPEC |
| Total ≈ 74% of 360dp | 264dp | SPEC |
| Offset above system safe area | 12dp | **BOARD 03 only** |
| Active item | Sand pill inset (~40dp tall) with icon + label; inactive = label only in `muted` | SPEC ("only active destination needs its icon") + BOARD |
| Targets | 48dp each even if visuals are smaller | SPEC |
| Adaptation | Grows for font scale/wider layouts; never forced undersized | SPEC |
| Visibility | Root screens only (All, Folders, Explore); child/task screens replace it | SPEC |

---

## 4. Motion, gesture, haptics

### 4.1 Durations and easing

| Token | Duration | Easing / spring | Tag |
|---|---|---|---|
| `motion-press` | 90ms | INFERRED: linear-out / `cubic-bezier(0,0,0.2,1)` in; release same or 120ms | SPEC duration |
| `motion-sheet` | 240ms (enter & exit) | INFERRED: enter emphasized-decelerate `cubic-bezier(0.05,0.7,0.1,1)`; exit `cubic-bezier(0.3,0,0.8,0.15)` ~200ms; or spring dampingRatio 1.0, stiffness ~400 (Compose `StiffnessMediumLow`) | SPEC duration ("Bottom sheet enters and exits", board 06) |
| `motion-tab` (local segment/tab indicator) | 180ms | INFERRED: standard `cubic-bezier(0.2,0,0,1)`; indicator slides, content cross-fades | SPEC. Board 06 illustrates it on the root dock (§6) |
| `motion-dock-switch` | **undefined**. INFERRED 180ms (reuse tab) | | INFERRED |
| `motion-fade-reduced` | **undefined**. INFERRED 100–150ms opacity only | linear/standard | SPEC behaviour ("reduced motion uses minimal fades", board 06 "Fade only") |
| `motion-shared-element` (grid↔viewer) | **undefined**. INFERRED ~280–320ms, spring dampingRatio 1.0 (no overshoot), interruptible | | INFERRED |
| `motion-date-pill` fade in/out | **undefined**. Appears on scroll, fades after inactivity. INFERRED fade 150ms, hide after ~1.5s idle | | INFERRED (behaviour from research all-timeline.md) |
| `motion-ratio-change` (crop) | **undefined**. Interruptible, undoable, focal center preserved. INFERRED 200–240ms spring dampingRatio 1.0 | | SPEC behaviour / INFERRED value |
| All motion | Interruptible; never delays direct input | n/a | SPEC |

### 4.2 Gesture behaviours

| Behaviour | Contract | Tag | Starting params |
|---|---|---|---|
| Ordinary scroll/fling | Continuous, native. **No snapping**, no gravity during drag | SPEC (contract avoid "Hard snap during normal fling") | Platform fling |
| Date rail visibility | Transient, narrow, right edge; a quiet mark at rest, the full rail while scrolling or lingering; must not steal a grid column; hit area much wider than visual, present only while the rail is up | SPEC + BOARD 03/mock 02 + 25 Nov implementation | Visual 3dp rail / 6–8 × 28dp thumb / 2 × 22dp rest mark; sparse year labels, collision-culled; month ticks only at ≥24dp; hit 48dp wide (INFERRED) |
| Date bubble | Finger-clear (offset from thumb, toward content), full date "24 Aug 2026"; tap opens date picker | SPEC | Offset INFERRED ≥ 48dp left of finger |
| Rail scrub mapping | Monotonic to actual library; matches active sort/filter; empty years compressed | SPEC | Photo-count scale preferred (research) |
| Precision mode | Pull inward from rail reduces gain (month→week→day) | SPEC "experimental" | Gain curve undefined |
| Soft snap ("date attraction") | Only during deliberate rail drag at low speed near a date boundary; weak, bounded; yields instantly; no post-release far jumps; hysteresis vs tremor | SPEC + BOARD 06 ("Soft attraction only at low speed") | INFERRED from research android-performance.md §4: capture window max 6–10dp, settle 90–150ms critically damped (dampingRatio = 1.0); velocity threshold undefined; disable if target farther than window |
| Release | Keeps visible anchor; abandon restores previous viewport; temporary "Back to where you were" | SPEC + research | n/a |
| Reduced motion (rail) | Removes settlement travel; never slows direct input | SPEC | n/a |
| Pinch density | Anchors item under fingers; no reset to top | SPEC | n/a |
| Grid→viewer | Starts at selected tile bounds; returns to the same identity (media ID + local offset); falls back to surviving neighbor | SPEC | See 4.1 |
| Viewer dismiss | Downward drag only at fit scale; image follows finger; origin tile revealed behind; cancel restores scale/position; reduced motion = brief fade, no scale sweep | INFERRED (research viewer-editor.md) | Threshold undefined |
| Viewer zoom/pan | Pinch keeps source coordinate under centroid; while zoomed drag pans, paging needs deliberate over-edge; tap toggles chrome | SPEC | n/a |
| Long press | Enters selection; chrome swaps to batch toolbar (no dock) | SPEC | Platform long-press timeout |
| Crop | Handles resize frame, inside drag pans image, pinch scales; hit regions never overlap straighten/perspective; thirds lines during manipulation or pinned | SPEC | n/a |
| Straighten | Ruler dial, degree readout, tap number for entry, restrained 0° detent (can be disabled), reset | SPEC | Detent width undefined |
| Pressed state | Primary: sand→sand-pressed within 90ms, no scale (BOARD 06 shows color only). INFERRED: optional 0.98 scale off by default | SPEC timing / BOARD |
| Hover (pointer only) | Supplemental, never gates info; distinct from default | SPEC | BOARD 06 delta nearly invisible (§6) |
| Focus | Visible ring (bronze ~2dp) for keyboard/switch access | SPEC + BOARD | n/a |

### 4.3 Haptics

The spec only says "Reduced motion and disabled haptics retain full function" and the 0° detent "can be disabled". All values below are INFERRED from research:

| Event | Haptic | Source |
|---|---|---|
| Enter rail scrub mode | Light tick (Android `CLOCK_TICK` / `SEGMENT_TICK`) | research all-timeline.md §2 |
| Month/year boundary crossing during scrub | Low-amplitude tick, rate-limited (INFERRED ≤1 per 80–100ms); **never per row** | research android-performance.md §4 |
| Straighten crosses 0° detent | Optional subtle tick | research viewer-editor.md |
| Long-press → selection | Platform `LONG_PRESS` | INFERRED |
| Destructive confirm / undo | none or `CONFIRM` / `REJECT` (API 30+) | INFERRED |
| Honor system haptic setting, and an in-app off switch | Required | SPEC (behaviour) |

---

## 5. Component inventory

States key: R resting · P pressed · S selected · F focused · H hover (pointer) · L loading · D disabled · E error. "n/s" = not shown anywhere.

| Component | Variants | Tokens | States (as shown) | Tag / source |
|---|---|---|---|---|
| **Root dock** | 3 destinations + separate AI Search circle | surface, sand (active), ink/muted labels, pill, 52dp, elev 2 | R, S (active sand pill + icon); P/F/H n/s | SPEC + BOARD 03, mocks 01/02/04/05 |
| **AI Search button** | 52dp circle, magnifier + sparkle glyph | surface, ink glyph, elev 2 | R only | SPEC + BOARD 03 |
| **Child app bar** | back + serif title (+subtitle) + actions; search variant with query field; editor variant Cancel / title / Done(sand pill) | canvas/header-light, ink, headline serif, 48dp icons | R | BOARD 03, mocks 07/10/16 |
| **Search query field** | Open treatment: no box, fine `line` baseline, clear ×, image-query button | ink control text, line 1dp, muted placeholder (INFERRED) | R; F/E/D n/s | SPEC + BOARD 03, mock 06 |
| **Button: primary** | Full-width or inline pill, optional leading icon | sand fill, ink label `control`, pill, ≥48dp (BOARD ~52–56dp tall) | R, P (sand-pressed), F (bronze ring), D (disabled-fill/content), H (pointer) | SPEC + BOARD 06 |
| **Button: secondary** | Outline pill | transparent/surface, outline (line, or ink in board 05/mock 19, §6), ink label | R; others n/s | SPEC + BOARD 04/05 |
| **Button: text/link** | "View photos ›", "Coverage ›", "Skip", "Undo" | bronze (or ink) `control`/`body`, trailing chevron | R | BOARD 03/04, mocks |
| **Button: destructive** | Filled error pill (dialog confirm only) | error fill, white label | R | SPEC (explicit label + separate confirm) + BOARD 07 |
| **Icon button** | 48×48 target, ~40dp visual circle; overlay-on-media variant | surface/transparent, ink glyph | R | BOARD 04 |
| **Segmented control (local switch)** | (a) filled track, 2–3 segments (Items/Outfits, Source/Cutout/Studio, Collage/AI preview); (b) underline tabs (Folders/Collections); (c) separate pill pair (Exact copies/Similar shots) | track surface + line border; active sand + ink; inactive muted; underline bronze-ish 2–3dp; pill | R, S; F/P n/s | SPEC ("local segmented controls") + BOARD 04/05, mocks 04/14/15/17/20/21 |
| **Chip: removable scope** | Person (avatar 32dp + name + ×), date (icon + label + ×) | surface/canvas fill, line border, ink `control`, pill, ~44–48dp tall | R | SPEC + BOARD 03/04 |
| **Chip: filter** | Icon + "Filter" | surface, slight elev 1 | R | BOARD 04 |
| **Badge: "Optional" / "Generated preview" label** | Sand pill caption; generated label over media with sparkle | sand (on media: sand @ ~85%), ink caption | R | SPEC (label must be visible) + BOARD 05, mock 20 |
| **Photo tile** | Square, image radius 8 | radius-image | R, S (check badge + outline), L (skeleton); P/F n/s | SPEC + BOARD 06/07, mock 03 |
| **Selection check badge** | Top-left circle ~24dp | Board: bronze fill + white check. Mock: surface@90% + ink check | S | BOARD 06 vs mock 03 (§6) |
| **Date section header** | Serif date + muted "· place" + hairline rule to edge | date, muted, line 1dp | R | SPEC + BOARD 02, mock 01 |
| **Date rail + bubble** | Thin rail, thumb, month tick label; bubble with full date | Mock: sand bubble, sans caption/body. Board: surface bubble, serif, elev 2 | R (scrolling), active scrub; reduced-motion | SPEC + BOARD 03/mock 02 (§6) |
| **View-options button** | Circle with grid glyph, top-right | surface, elev 1 | R | BOARD mock 01 |
| **Selection toolbar** | ×, "N selected"; Share / Organize / Trash / More (icon + label) | surface, line, card radius, elev 2; active action icon in sand circle | R, S (Organize) | SPEC + BOARD 06, mock 03 |
| **Bottom sheet** | Handle (~32×4dp, line), serif headline, rows | surface, radius-sheet top, elev 3, scrim | R; enter/exit 240ms | SPEC + BOARD 04/07, mocks 03/08 |
| **Action row (sheet/list)** | Leading icon, sans title + muted subtitle, chevron; divider or carded | ink/muted, line divider, row ~72dp | R | BOARD 04, mocks 03/18 |
| **Dialog (confirm)** | Icon well (error-tint) + serif headline + body + source rows (Keep/Trash) + Cancel (outline) / confirm (destructive) | surface, radius ~24, elev 3 | R | SPEC + BOARD 07 B |
| **Folder card** | Cover (image radius) + name (`title`) + "count · source" (`body` muted) + overflow; pin badge; unavailable variant (offline badge + "SD card unavailable" muted) | surface card (board) or bare (mock) | R, pinned, unavailable (D-like but still listed) | SPEC + BOARD 04, mock 04 (§6) |
| **Person tile** | Circle avatar in card (board) / rounded-square cover (mock 07) / circle row (Explore); name + count | surface, radius-card | R; S = sand-gold ring (sheet, mock 08) | BOARD 04, mocks 05/07/08 |
| **Item card (wardrobe)** | Cutout on light tile + name below; source-photo badge (~56dp, 2dp white border, bottom-right) | canvas-tinted tile, radius-image/card, `title`/`control` label | R; S (tray: selected-outline); pinned (pin in sand circle) | SPEC + BOARD 04, mocks 14/16 |
| **Space card (Explore)** | Serif section header + "See all ›" + preview content + caption | surface, radius-card, 16dp padding | R | BOARD mock 05 |
| **Banner / review entry** | Icon well + label + chevron | info-tint, radius-card | R | BOARD mock 07 |
| **Status row (system readiness)** | Leading status icon: success ✓ / error ! / paused ⏸; title + state + help; trailing chevron or action | success, error, sand well | R (ready), E (unavailable), paused | SPEC (states distinct) + BOARD 06 |
| **Switch** | Label + supporting text + switch | Board: ON bronze track + white thumb; OFF line track + white thumb. Mock 11: ON sand track + ink thumb | R on/off; F/D n/s | SPEC + BOARD 04/07 vs mock 11 (§6) |
| **Checkbox** | ~24dp, radius 4 | ON bronze + white check; OFF line border | S/R | BOARD 07 D |
| **Radio** | ~24dp | ON bronze ring + dot; OFF line/muted ring; D muted @ ~40% | S, R, D | BOARD 07, mocks 19/21 |
| **Radio card** | Radio + title (+subtitle) in outlined card | S: selected-row-fill + border; D: muted text, line border | S, D | BOARD mock 19 |
| **Numeric field** | Outlined, floating label, stepper chevrons | R line border; F bronze ~2dp; E error border + error helper text ("Enter a value above 0"); D disabled-fill | R, F, E, D | SPEC + BOARD 07 C |
| **Crop canvas** | Frame with 4 corner handles (~16dp white circles), thirds lines, dimmed outside | on-media, crop-scrim | R, active manipulation | SPEC + BOARD 05, mock 10 |
| **Ratio tile** | Icon + label (Free/Freeform, Original, 1:1, 4:3, More) + separate orientation-swap tile | surface, line, radius ~12; S: sand fill + bronze underline ~3dp | R, S | SPEC + BOARD 05/07, mock 10 |
| **Tool mode switch** | Frame / Adjust / Markup segmented (icon + label) | Segmented (a) | R, S | SPEC + BOARD 05 |
| **Straighten ruler** | Ticks (minor muted, major ink), center bronze indicator ~2dp, reset icon, degree readout (tappable) | muted, ink, bronze | R | SPEC + BOARD 05 |
| **AI suggestion row ("Suggest frame", "Preview with AI")** | Sparkle glyph + label (+subtitle "Review before applying") + chevron; **dashed** outline variant on board 06 | line (dashed), bronze sparkle | R | SPEC + BOARD 05/06, mocks 10/16 |
| **Context action pill (viewer)** | Floating over photo: "Find similar ⎮ Add to wardrobe" | surface, elev 2, pill, divider | R; dismiss restores pure viewing | SPEC + BOARD mock 09 |
| **Object/face selection overlay** | Thin contour (object) / rounded rect (face) / dashed oval (redaction mask) | on-media | S | BOARD mocks 08/09/11 |
| **Viewer action bar** | Share / Edit / Favorite / More (icon + label) | surface, ink, muted labels | R; hidden on tap | SPEC + BOARD mock 09 |
| **Progress (linear)** | Rounded bar ~6dp + count text + action | progress-track/fill (bronze) | L/partial, paused | SPEC + BOARD 07 H, mock 18 |
| **Progress (ring)** | Partial arc ~16dp beside "Indexed photos" | success arc on line track (BOARD) | L/partial | BOARD 03, mock 06 |
| **Skeleton grid** | 3-col tiles with image glyph + 2 text bars | skeleton | L | BOARD 07 F |
| **Empty state** | Icon in sand circle (~64dp), serif headline, muted action hint ("Change filters") | sand, ink, muted | Empty (distinct from partial index, SPEC) | SPEC + BOARD 07 G |
| **Snackbar / Undo** | Board: dark pill with check + message + divider + "Undo". Mock 18: light surface card with thumbnail stack + bronze Undo | §1.2 | R | SPEC + BOARD 07 E vs mock 18 (§6) |
| **Accordion card** | "Item details" with key/value rows | surface, radius-card, muted keys, ink values | expanded/collapsed | BOARD mock 15 |
| **Outfit collage canvas** | Free-placed cutouts on canvas-tinted card | radius-card | R | BOARD mocks 16/17 |
| **Tray "Add item" tile** | Dashed outline + plus | line dashed | R | BOARD mock 16 |

Required but **not drawn anywhere** (SPEC §State contract): partial, unavailable, failed, canceled, restored states per surface; pressed/focus for chips, segments, tiles, list rows, dock; error snackbar; retry-at-smallest-scope pattern.

---

## 6. Gaps and conflicts

### 6.1 Undefined in spec (needs a decision)
1. **Dark theme**: no values in spec, boards or mocks.
2. **AI accent color**: none. AI is marked by a sparkle glyph (bronze/ink) and text labels. Decide whether that is intentional (I recommend it is: no "AI purple").
3. **Font families, weights, tracking**: spec and board name only "editorial serif" / "humanist sans" (spec l.15: no bundled fonts).
4. **Type scale gap 18→32**: mocks use a ~24–28sp serif for child titles, sheet titles and dialogs, and ~20–22sp for section headers. No token exists for either.
5. **Elevation/shadow values**: board 01 says only "gently floating". Modal scrim color/opacity is also undefined.
6. **Easing curves and springs**: none specified. Shared-element duration, reduced-motion fade duration, dock switch and date-pill timings are also undefined.
7. **Haptics**: spec only requires that disabling haptics keeps function. All events and amplitudes come from research.
8. **Date-rail numbers**: the spec gives no capture window, velocity threshold, gain curve or hysteresis. The only starting numbers are research android-performance.md §4: 6–10dp, 90–150ms, critically damped.
9. **Secondary outline color, disabled colors, hover delta**: not in spec. Board 06 hover is nearly indistinguishable from default, but spec l.23 requires distinct semantics.
10. **Contrast failures from the spec palette**: muted on sand 3.96:1 (body text), line on canvas 1.33:1 (control boundaries), sand on canvas 1.17:1. Spec l.39 asks to verify these.
11. **Density column counts** beyond the 3-col default: spec says only "adjustable density". The 2/3/4/6 set comes from research.

### 6.2 Board ↔ spec ↔ mock conflicts
| # | Topic | Source A | Source B | Suggested resolution |
|---|---|---|---|---|
| 1 | Serif usage | SPEC l.23: serif only for editorial titles/dates; controls and status in sans | BOARD 07: dialog/sheet button labels serif ("Cancel", "Use ratio", "Move copy"); BOARD 07 H "4,200 of 8,240 photos" serif; mock 11 toggle titles and "Share copy" button serif; mock 20 "Generated preview" chip serif (BOARD 02 says that label is Caption sans) | Follow SPEC |
| 2 | Switch ON | BOARD 04 & 07: bronze track + white thumb | Mock 11: sand track + dark taupe thumb | Bronze (better contrast) |
| 3 | Selected-tile check | BOARD 06: bronze-filled check, no outline | Mock 03: ivory badge with ink check + sand-gold 2dp outline | Pick one; keep a non-color cue |
| 4 | Snackbar | BOARD 07 E: dark taupe | Mock 18: light surface card + bronze Undo | Pick one |
| 5 | Status colors | BOARD 06: red "!" for SD unavailable, green ✓ for limited permission | Mock 18: neutral icon wells for both | SPEC: status colours for status cues. Note that "unavailable" is not an error/deletion |
| 6 | Date bubble | BOARD 03: surface + shadow, serif ~20sp | Mock 02: sand fill, sans ~14sp, no shadow | Pick one |
| 7 | Grid squareness | SPEC: square photo cells; square wardrobe cells | BOARD 02 sample cells ~1.27:1 landscape; mock 06 search tiles portrait; mock 14 wardrobe tiles slightly portrait; mock 12 examples portrait | Follow SPEC |
| 8 | Image radius | SPEC 8dp | Mock 01/06 grid tiles look ~2–4dp | Follow SPEC (or define `radius-grid-tile`) |
| 9 | Dock width | Contract #2 avoid: "Dock changes width from All" | Mock 02 dock visibly wider than mock 01 | Fixed 204dp |
| 10 | Dock offset | BOARD 03: 12dp above safe area | Not in spec | Adopt as BOARD |
| 11 | Local-switch styles | SPEC: "local segmented controls" (one family) | Three different renderings: underline tabs (mock 04), filled segmented (mocks 14/15/17/20; board 04), separate pills (mock 21) | Standardize |
| 12 | Tab 180ms scope | SPEC: "local tab 180ms" | BOARD 06 illustrates 180ms on the root dock | Clarify |
| 13 | Primary style | SPEC: primary = sand | Mock 12 primary "Find Asha's items" is outlined; mock 21 destructive entry "Move 1 copy to trash" is sand, with board 07's red confirm presumably following | Mock 12 → sand. Destructive entry must lead to the separate confirm (SPEC) |
| 14 | Secondary outline | BOARD 04: light sand/line outline | BOARD 05 "Save recipe": dark ink outline; mock 19 "Cancel": taupe outline | Needs a ≥3:1 token |
| 15 | Crop save naming | SPEC: Done saves recipe; Export copy separate | BOARD 05 adds a "Save recipe" button beside Export copy | Follow SPEC |
| 16 | Freeform label | SPEC: "Freeform (baseline label Free)" | BOARD 05 "Freeform"; BOARD 07 & mock 10 "Free" | Both are allowed. Pick per width |
| 17 | Folder card | BOARD 04: card container, overflow on cover | Mock 04: no card, overflow beside label | Pick one |
| 18 | Person cover | BOARD 04: circle avatar in card; mock 05: circles | Mock 07: rounded-square 2-col covers | SPEC asks for a "consistent 2-column person-cover grid" |
| 19 | Explore chevrons | Contract #5 avoid: "Decorative duplicate See all plus chevron" | Mock 05: Wardrobe/Documents/Collections show both "See all ›" and a bottom chevron | Drop one |
| 20 | All header subtitle | Mock 01: "12,584 photos" | Mock 02: "All accessible photos" (parity audit approves the count) | Use count |
| 21 | Background "Fine grain" | SPEC: plain default + optional header light only | BOARD 01 adds a "Fine grain" treatment | Treat as non-approved |
| 22 | "Not mine" icon | Not a deletion (SPEC: dismissal reason) | Mock 13 uses a trash glyph | Use a non-destructive glyph |

Files read: `C:\Projects\gallery-app\docs\spec.md`; `C:\Projects\gallery-app\docs\screen-specs\pearl-screen-contracts.json`, `pearl-parity-audit.md`; `C:\Projects\gallery-app\design\system\01–07*.png`; `C:\Projects\gallery-app\design\mocks\01–21*.png`; research cited: `docs\research\android-performance.md`, `all-timeline.md`, `viewer-editor.md`, `search-people.md`. These paths were moved during the session.
