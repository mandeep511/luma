# Luma design system (`:core:designsystem`)

Package `app.luma.designsystem`. Jetpack Compose on `foundation` only (no Material 3). Entry points:
`app.luma.designsystem.theme.LumaTheme` and `app.luma.designsystem.catalog.DesignSystemCatalog()`.

Source precedence used here: **spec text > mocks > boards** (and the historical blueprint's visuals are ignored).

## 1. Architecture

Three token layers. Components read only layers 2 and 3.

| Layer | File | Holds |
|---|---|---|
| 1 Raw palette | `theme/LumaPalette.kt` | Named hex values (`Ivory100`, `Taupe900`, `Night950`…). No meaning. |
| 2 Semantic roles | `theme/LumaColors.kt` | Jobs, not hues: `canvas`, `surfaceRaised`, `content`, `contentSecondaryOnTint`, `outline`, `divider`, `accentContainer`, `stateOverlay`, `edgeHighlight`… Two schemes: `PearlLight`, `PearlDark`. |
| 3 Component tokens | `theme/LumaComponentTokens.kt` | Per-component colour sets (`primaryButton`, `segmented`, `switch`, `mediaTile`…), derived from layer 2 by `LumaComponentTokens.from(colors)`. |

Other typed token objects, all `@Immutable`/`@Stable` and provided with `staticCompositionLocalOf`:
`LumaTypography` (+ `LumaFontFamilies`), `LumaShapes`, `LumaSpacing`, `LumaLayout` (grid, dock and target geometry),
`LumaElevation`, `LumaMotion` (+ `LumaScrubTokens`, `LumaDetentTokens`), `LumaHaptics`, `LumaStateAlphas`.
Only content colour and text style are dynamic locals, because they change per subtree.

```
theme/       palette, roles, component tokens, type, shapes, spacing/layout, elevation, motion, haptics, contrast, LumaTheme
foundation/  LumaIndication (Modifier.Node), LumaText/LumaIcon/LumaSurface, lumaClickable, shimmer clock, shared-element helpers
icons/       LumaIcons: ~45 glyphs on a 24dp grid with 1.6 strokes (no material-icons dependency)
component/   dock, app bars, buttons, chips, segmented, selection controls, sliders/ruler, fields, rows, cards,
             media tile, date header/scrubber, sheet/dialog/snackbar, progress, states, AI
catalog/     DesignSystemCatalog + @LumaPreviews (light/dark × font scale 1.0/1.3)
```

### Using it

```kotlin
LumaTheme { /* app */ }                                   // follows system dark mode, reduced motion
LumaTheme(colors = LumaColorSchemes.PearlLight.withAccent(seed)) { … }   // dynamic accent, contrast-guarded
LumaTheme(fonts = LumaFonts.System) { … }                // platform fonts (tests only); default is LumaFonts.Bundled
LumaTheme(hapticsEnabled = settings.haptics, reducedMotion = settings.reduceMotion) { … }
```

Read tokens with `LumaTheme.colors.accent`, `LumaTheme.typography.display` and so on.

### Adding a theme

- **High contrast:** `PearlLight.copy(contentSecondary = …, outline = …, divider = …)`. Pass it as `colors`, add it to `ContrastTest` with stricter minimums (7:1), and you're done. No component changes.
- **Dynamic accent:** `withAccent(seed)` re-derives the accent family, nudging the accent toward `content` until it reaches 4.5:1 on every ground and on its container. A unit test checks this.
- **Per-component override:** pass `components = LumaComponentTokens.from(colors).let { … }`. Layer-3 classes are plain constructors.

Rule for new components: take `modifier: Modifier = Modifier` as the first optional parameter, hoist state (`value` and `onValueChange`), and expose slots for content. Never reference `LumaPalette`. Use `lumaClickable(shape)` or `LumaIndication(shape)` instead of ripple.

## 2. Colour

### Pearl light (spec colours, with accessibility roles added)

| Role | Hex | Note |
|---|---|---|
| canvas | `#F6F2EB` | spec |
| surface / raised / overlay | `#FFFCF6` | spec; elevation comes from a warm shadow |
| content | `#30261B` | spec ink |
| contentSecondary | `#786B5C` | spec muted, unchanged on canvas and surface |
| **contentSecondaryOnTint** | **`#6F6254`** | new: secondary text on sand, tint and selected fills |
| accent / focusRing | `#7A542E` | spec bronze |
| accentContainer | `#EEDFCB` | spec sand |
| accentContainerPressed | `#E4D0B6` | board 06 |
| selectionStroke | `#D9BE96` | mocks 03/08/12/16 |
| selectionFill / stroke | `#F3E9DB` / `#D9C3A5` | mock 19 |
| surfaceTint | `#F1E8DA` | mock 07 banner |
| divider | `#DDD3C5` | spec line, decorative only |
| **outline** | **`#8F8578`** | new: control boundaries (3.25:1) |
| success / error | `#586A48` / `#9A423C` | spec |
| errorContainer | `#F4DDD8` | board 07 |
| destructive / onDestructive | `#9A423C` / `#FFFFFF` | |
| disabledContainer / contentDisabled | `#EFEBE5` / `#9E9283` | |
| stateOverlay | `#6B4423` at 9% (press) or 4.5% (hover) | sand plus the 9% wash gives board 06's pressed sand |
| scrim | ink at 32% | |

### Umber night (dark)

| Role | Hex |
|---|---|
| canvas | `#12100D` |
| surface / raised / overlay | `#1B1815` / `#231F1B` / `#2B2621` |
| content / secondary / secondaryOnTint | `#F1E9DD` / `#A99B8A` / `#B8AA98` |
| accent / focusRing | `#CFA373` |
| accentContainer / pressed | `#3B3127` / `#473B2F` |
| selectionStroke / selectionFill / fillStroke | `#C9A574` / `#2F2821` / `#6E5A44` |
| surfaceTint | `#2F2821` |
| divider / outline | `#332D27` / `#807364` |
| success / error / errorContainer | `#A3BA8E` / `#E8907F` / `#3A221D` |
| destructive / onDestructive | `#A84B41` / `#FFF6F0` |
| disabledContainer / contentDisabled | `#26221E` / `#7A7064` |
| edgeHighlight | ivory at 7% (1dp edge on floating surfaces) |
| scrim | black at 56% |

### Dark theme rationale

- **Designed, not inverted.** Inverting pearl gives a taupe-brown ground (`#30261B`). That muddies skin tones and sunsets and competes with photos. Luma's dark ground is a warm near-black, so photos carry the colour, as the boards intend ("Photos lead").
- **Ink-black vs warm charcoal.** The canvas is `#12100D`: warm enough to belong to the pearl family, dark enough that photos pop. It's deliberately not `#000`, which on OLED switches pixels fully off and smears ("black smear") when 120Hz scrolling turns them back on. Chrome surfaces step up to warm charcoal tones, so the gallery reads as ink-black and the furniture as charcoal.
- **Elevation is tonal.** Shadows don't read on near-black, so each level is a lighter surface (`surface` < `raised` < `overlay`, about +3% L each), plus a 1dp `edgeHighlight` on floating chrome (dock, AI Search, sheets). That keeps the dock separated from bright photos without glow or blur.
- **Accents re-tuned.** Pale sand would glare beside dark photos, so the active fill becomes a deep "dune" (`#3B3127`) that still reads as the same material. Bronze is lifted to `#CFA373` for legibility (8.3:1) and kept below gold saturation, staying restrained. Content is warm parchment, not white, to avoid halation around bright images.

### Contrast fixes (minimal visual change)

| Failure (design-tokens §1.4) | Fix | Result |
|---|---|---|
| muted on sand 3.96:1 | New role `contentSecondaryOnTint` `#6F6254` (13% toward ink), used automatically on sand, tint and selected fills. The spec's muted is kept everywhere it already passed. | 4.52:1 on sand, 4.87:1 on tint, 4.93:1 on selected fill |
| line on canvas 1.33:1 | `line` is now `divider`, decorative only. New `outline` `#8F8578` for every control boundary (fields, unchecked boxes/radios, switch track, secondary buttons, search baseline). | 3.25:1 canvas, 3.54:1 surface |
| sand on canvas 1.17:1 | Sand is never the only cue. Active dock: icon + label. Segment: weight change + Tab semantics. Ratio tile: 3dp accent underline. Tiles: check badge + outline. Radio cards: the radio. Chips: check glyph. Primary buttons are identified by their label (1.4.11 doesn't require a boundary for labelled buttons). | Fill stays 1.17:1, documented as supplementary |

`ContrastTest` asserts **104 pairs** (52 per theme) and prints every ratio. Minimums by theme:

| Pair group | Light min | Dark min |
|---|---|---|
| content on every ground/tint/pressed | 9.87 | 9.01 |
| contentSecondary on canvas/surfaces | 4.64 | 5.52 |
| contentSecondaryOnTint on sand/tint/selected fill | 4.52 | 5.59 |
| accent (links, Undo) on grounds and tints | 5.12 | 5.52 |
| error on grounds / errorContainer | 5.03 | 6.12 |
| success on grounds | 5.27 | 7.11 |
| onDestructive on destructive | 6.52 | 5.25 |
| outline boundary on grounds (3:1) | 3.25 | 3.25 |
| focus ring on grounds and sand (3:1) | 5.12 | 5.52 |
| checkbox tick on accent (3:1) | 6.54 | 8.27 |
| switch ON track on every ground (3:1) | 6.00 | 3.76 |
| switch ON track vs OFF track (3:1) | 6.54 | 4.44 |
| switch ON thumb on ON track / OFF thumb on OFF track (3:1) | 6.54 / 3.54 | 3.31 / 3.83 |

Not asserted (exempt or decorative): disabled content (2.57 light, 3.26 dark), divider, sand fill, selection stroke. Also not asserted: on-tint secondary over *pressed* sand (3.94 light). That state is transient, and the label is ink at 9.87.

## 3. Type

Typefaces are swapped in one place: `LumaFontFamilies` (`serifDisplay`, `serifText`, `sans`).

**Decision (final, made against design/mocks): Newsreader for editorial serif plus Figtree for UI sans.**
Both are bundled in the APK; `LumaFonts.Bundled` is the default `LumaTheme` uses.
- The mocks pair a high-contrast transitional serif with calm proportions ("All", "Review copies") with a round, open humanist sans for every control. Newsreader and Figtree are the closest open-licence match to both.
- Each covers its sizes properly: Newsreader has real display and text optical sizes; Figtree stays crisp at 12–16sp.
- Inter and system Roboto read colder than the mocks, which on the Pixel 9 test phone is exactly the "default Android" look the brief wants to beat.

- **Serif: Newsreader** (Production Type, OFL, opsz 6–72). The mocks' titles ("All", "Review matches") are a high-contrast transitional text serif with calm, slightly condensed proportions. Newsreader matches that and is a working text face with a true display optical size.
  - Fraunces: rejected. Its soft, wonky display character pulls toward whimsy.
  - Instrument Serif: rejected. It's too condensed, ships a single weight, and wouldn't hold 18sp dates.
- **Sans: Figtree** (OFL). The mock UI text has a round, friendly humanist-geometric build (double-storey a, open counters), close to Google Sans. Figtree sits closest among open fonts and stays crisp at 12–16sp. Inter was rejected: it's ubiquitous, colder and more grotesque than the mocks.
- **Roles:** display 32/36, headline 26/32 and section 21/28 (both new; they fill the gap the mocks use), date 18/24 (serif, lining figures), title 18/24, control 16/20 Medium, controlSmall 14/20 Medium, body 14/20, caption 12/16, badge 11/14 Medium with tabular figures. All roles use `sp`, so they scale with system font size.
- **Source: bundled variable fonts, no Play Services.** Files come from the official Google Fonts repo (github.com/google/fonts, `ofl/newsreader`, `ofl/figtree`), checked with `file` as TrueType:

  | Upstream file | Resource | Size | Axes |
  |---|---|---|---|
  | `Newsreader[opsz,wght].ttf` | `res/font/newsreader_variable.ttf` | 451,664 B | wght 200–800, opsz 6–72 |
  | `Newsreader-Italic[opsz,wght].ttf` | `res/font/newsreader_variable_italic.ttf` | 495,684 B | wght 200–800, opsz 6–72 |
  | `Figtree[wght].ttf` | `res/font/figtree_variable.ttf` | 62,712 B | wght 300–900 (default instance is 300) |
  | `Figtree-Italic[wght].ttf` | `res/font/figtree_variable_italic.ttf` | 62,632 B | wght 300–900 |

  The OFL texts ship with the app as Java resources: `src/main/resources/licenses/Newsreader-OFL.txt` and `Figtree-OFL.txt` (they land at the APK root under `licenses/`, where an About/licences screen can read them with `ClassLoader.getResource`). OFL allows bundling and redistribution; the fonts may not be sold on their own and the reserved names stay with the upstream files.
- `LumaFonts.bundledVariable()` sets `wght` on every face explicitly (Figtree would otherwise render Light) and fixes Newsreader's `opsz` per family: **32 for display/headline** (`SERIF_DISPLAY_OPSZ`), **18 for section/date** (`SERIF_TEXT_OPSZ`, the font's default). Faces: serif Regular/Medium/SemiBold + Regular/Medium italic, sans Regular/Medium/SemiBold + Regular/Medium italic.
- The downloadable-fonts path (`ui-text-google-fonts`, `font_certs.xml`, `LumaFonts.preload`) is gone, so text never renders in a fallback face first and nothing depends on GMS. `LumaFonts.System` remains for tests.

**Generated content:** there is no visible "Generated" mark on images or exports anywhere. The generated-image indicator is the in-app `LumaGeneratedLabel` chip (UI chrome over the preview) plus the Details sheet.

## 4. Spatial tokens

Spacing: 4, 8, 12, 16, 24, 32 (plus a 2dp hairline). Radii: image 8, grid tile 4 (separate token, conflict #8), card 16, control 12, sheet 24, pill, check 4. Photo grid: 3 × 4dp × 8dp, with pinch densities 3/4/5/7 (matching the All grid and docs/design/motion.md). Wardrobe and cover grids: 2 × 12 × 16. Dock: 52 high, ≥204 wide, gap 8, search circle 52, 12 above the safe area, 40dp active pill, 48dp targets. Root content clearance is 72dp plus the navigation inset.

## 5. Motion and haptics

- **Durations:** press 90 (release 150), local tab 180, dock 180, sheet 240 in and out, crossfade 180, reduced fade 120, date pill 120 in / 220 out, rail hides after 1500 idle, snackbar 200 / 160, undo window 6s (scaled by the accessibility timeout), shimmer 1400.
- **Easings:** Standard (0.2,0,0,1), Decelerate (0.05,0.7,0.1,1), Accelerate (0.3,0,0.8,0.15), PressIn (0,0,0.2,1).
- **Springs:** shared bounds (damping 1, stiffness 380, about 300ms), sheet settle (damping 1, medium-low), selection pop (damping 0.75), ratio change (damping 1, stiffness 500).
- **Reduced motion** (system "Remove animations" or the app override) gives fades only: no travel, no scale, no settle, shared elements off, shimmer static. Direct input is never slowed.
- **Scrub attraction:** capture 8dp (allowed 6–10), settle 120ms (allowed 90–150, critically damped via `criticallyDampedStiffness`), assist only below 120dp/s, 12dp hysteresis, max pull 35% of the gap, haptic ticks at least 80ms apart, bubble 56dp from the finger. `LumaDateAttraction` implements it as pure, unit-tested logic.
- **Haptics:** `LumaHaptics` maps events to `HapticFeedbackConstants`:
  - ScrubEnter → GESTURE_THRESHOLD_ACTIVATE (API 34) / GESTURE_START (30) / CLOCK_TICK
  - MonthCross → SEGMENT_FREQUENT_TICK (34) / CLOCK_TICK
  - YearCross and the 0° Detent → SEGMENT_TICK (34) / CLOCK_TICK
  - SelectionStart → LONG_PRESS
  - selection and toggles → TOGGLE_ON / TOGGLE_OFF (34) / CLOCK_TICK
  - Confirm / Reject → CONFIRM / REJECT (30)

  There's a global switch, and the system setting is always honoured.
- **Predictive back (Android 14+):** `LumaBottomSheet` and `LumaDialog` follow the system back gesture through `PredictiveBackHandler`. Tokens are `LumaMotion.predictiveBack`: the sheet scales to 0.94 about its bottom centre and the scrim drops to 60% of its alpha at full progress; the dialog scales to 0.92 about its centre. Releasing past the system threshold commits (`onDismissRequest`, then the normal 240ms exit runs from the shrunken pose); a cancel springs back (`predictiveBackCancel`, critically damped, medium stiffness). Reduced motion: no scale, the surface fades to 50% instead and cancel is a 120ms fade. Progress lives in one float state read only inside graphics-layer blocks, so a gesture never recomposes or relayouts. `:app` already sets `android:enableOnBackInvokedCallback="true"`, which the animated preview needs; without it back still dismisses.
- **Shared elements:** wrap navigation in `LumaSharedTransitionLayout` and destinations in `ProvideLumaAnimatedVisibilityScope`. Then use `Modifier.lumaSharedMedia(LumaSharedKey.Media(id))` on both the tile and the viewer image.

## 6. Conflict resolutions (design-tokens.md §6.2)

| # | Topic | Resolution |
|---|---|---|
| 1 | Serif usage | Spec: serif only for editorial titles and dates. Buttons, toggles, counts and the "Generated preview" chip are sans. |
| 2 | Switch ON | **Board 07 style (revised 2026-10-09):** ON is a bronze-filled track (`accent` `#7A542E` in light; in dark the lifted accent at 70% over surface, about `#9A7A58`) with an ivory thumb (`surface` `#FFFCF6` in light, parchment `content` in dark), 24dp. OFF is an ivory track with the 3:1 `outline` and a 16dp taupe thumb. Mock 11's sand ON track was too close to OFF (sand vs ivory is about 1.2:1), so state leaned on knob position alone; now ON vs OFF track differ by 6.5:1 light / 4.4:1 dark (WCAG 1.4.11 wants 3:1), on top of thumb size and position. Side by side: `docs/assets/switch-comparison.png`. |
| 3 | Selected-tile check | Mock 03: ivory badge with ink check, sand-gold 2dp outline, 4dp photo inset. The empty ring in selection mode has a dark halo for bright skies. |
| 4 | Snackbar | Mock 18: light raised card, thumbnail-stack slot, hairline divider, bronze Undo; the message is body size (14sp) so the action leads. An error tone was added. |
| 5 | Status colours | Mock 18: neutral icon wells. Status colour tints only the glyph, and only for a real error or success. "SD card unavailable" is neutral. |
| 6 | Date bubble | Mock 02: sand pill, sans text, no shadow, hairline connector to the rail. Compact like the mock: about 24dp tall, 12sp medium with tabular figures (`dateBubble`); the 48dp target comes from Compose's touch-target expansion. |
| 7 | Grid squareness | Spec: square cells (photo, wardrobe, folder and person covers). `square = false` exists only for the fit/full-aspect view option. |
| 8 | Image radius | `imageRadius` stays at the spec's 8dp (covers, row thumbnails, snackbar stack, viewer). **`gridTileRadius` is 4dp** (decided 2026-10-09 against renders): measured on `design/mocks/01-all.png`, tile corners are 6–7px where the 4dp gutter is about 7px (the 412dp screen spans about 650px, so 1.58px/dp), i.e. about 4dp. In `docs/assets/tile-radius-comparison.png` the 8dp grid reads as a set of separate cards with bright diamonds at every gutter crossing, while 4dp reads as one continuous photo surface like the mock. This deviates from the spec's single "Image 8dp" value for the timeline grid only, at the user's request to follow the mock; flip it back with one token if the spec owner disagrees. |
| 9 | Dock width | Fixed minimum of 204dp, identical across screens. It grows only for font scale or labels. |
| 10 | Dock offset | 12dp above the safe area (board), via `LumaDockSpec.bottomOffset`. |
| 11 | Local switch styles | One style: filled track with a sand thumb (mocks 14/15/17/20, board 04). Folders/Collections (mock 04 underline) and Exact copies/Similar shots (mock 21 pills) use it too. |
| 12 | Tab 180ms scope | 180ms applies to local segmented controls (spec), and the dock reuses 180ms (`DOCK_SWITCH`). |
| 13 | Primary style | Spec: primary is always sand. Mock 12's outlined "Find Asha's items" becomes sand. Mock 21's "Move 1 copy to trash" entry stays sand and must open the separate destructive `LumaDialog`. |
| 14 | Secondary outline | `outline` token at 3.25:1 (matches mock 19's taupe Cancel outline). |
| 15 | Crop save naming | Spec: Done saves the recipe; Export copy is separate. There's no "Save recipe" button. |
| 16 | Freeform label | "Free" in the compact ratio row, "Freeform" where width allows (content description is always "Freeform"). |
| 17 | Folder card | Mock 04: no card container, overflow beside the label, pin and offline badges on the cover. |
| 18 | Person cover | People grid uses rounded-square 2-column covers (`LumaPersonCover`, spec "consistent 2-column person-cover grid"). Circles (`LumaPersonAvatar`) are only for compact pickers and previews. |
| 19 | Explore chevrons | `LumaSpaceCard` has a single header "See all ›"; the caption carries no chevron. The whole card is the target. |
| 20 | All header subtitle | Count ("12,584 photos"). |
| 21 | Fine grain | Not shipped. Plain canvas, plus an optional static `lumaHeaderLight()` in the header only. |
| 22 | "Not mine" icon | Non-destructive glyph (Close / dismiss), never Trash. Trash is reserved for deletion. |

## 7. States and interaction

`LumaIndication` is a `Modifier.Node` `IndicationNodeFactory` that replaces ripple.
- **Press:** warm wash, 90ms in. Even a 30ms tap shows the full press before a 150ms fade.
- **Hover:** a lighter wash. Press supersedes hover rather than stacking.
- **Focus:** a 2dp accent ring.
- **Disabled:** colours only, no interactions.

All of it is read in draw, so pressing never recomposes. Loading (buttons keep their width, show a spinner and say "Loading"), error (fields, status rows, snackbar and state panels) and empty/partial/unavailable (`LumaStatePanel` kinds) are distinct, per spec.

## 8. Performance contract

- **Stability:** token and data classes are `@Immutable` / `@Stable`; badges are an inline `Long` value class; `compose-stability.conf` marks List/Map/Set and a few platform types as stable.
- **Phase discipline:** animated values are read in layout/draw only. That covers the segmented thumb, dock pill and icon reveal (layout modifier), the switch, checkbox and radio (`drawWithCache`), the date scrubber (lambdas for thumb, visibility and active), slider values (`() -> Float`), sheet offset (layout), and snackbar (graphicsLayer).
- **Streaming inputs are lambdas** (CLAUDE.md performance rules). `LumaDateScrubber(bubbleText = { … }, monthLabel = { … })`, `LumaProgressRing(progress = { … })`, `LumaIndexingStatus(state, fraction = { … }, label = { … })`, `LumaIndexingCard(countLabel = { … })` and `LumaPartialNotice(progress = { … })` read the value in draw or in a leaf text, so a tick recomposes at most that leaf. The `String`/`Float` overloads remain for static values only. Editor readouts use `derivedStateOf` on the shown step (whole units, 0.1° for straighten). Live numbers use the tabular tokens (`titleNumeric`, `bodyNumeric`, `selectionTitle`, `dateBubble`); derived styles are built once in `LumaTypography`, never `copy()`'d in composition. `RecompositionTest` drives each streaming value 120 times and asserts the component body composed once (internal `lumaProbe` hook, a no-op without a test listener).
- **`Modifier.Node` over `composed {}`:** indication, skeleton and media tile all use nodes; there's no `composed` in the module.
- **Media tile:** one layout node with a click node and a draw node. The image layer is re-recorded only when what it shows changes (size, inset, painter, badges, colours), not on press/hover/focus frames; selection values are float states driven by cancellable `animate()` jobs and snapped on lazy reuse. The image sits in a node-owned GraphicsLayer with an AA rounded-rect outline (no `clipPath`). The check, outline, duration, favourite and burst are drawn directly. Glyph paths are shared static objects, strokes are cached per density, duration text is measured once per value via the theme's shared `TextMeasurer`, and the node snaps (doesn't animate) on lazy-item reuse. Contract for the grid team is in the `LumaMediaTile` KDoc.
- **Shimmer:** a single `LumaShimmerClock` per theme. It runs one frame loop only while at least one skeleton is attached and stops under reduced motion. The sweep is aligned to window position so a grid reads as one light pass.
- **No real-time blur** anywhere. Shadows are RenderNode shadows (light theme only).
- **Baseline-profile targets** (for `:baselineprofile`):
  1. cold start to All with the dock
  2. a 30-second timeline fling plus a rail scrub (`LumaMediaTile`, `LumaDateScrubber`, `LumaDateHeader`)
  3. long-press selection of about 20 tiles and the Organize sheet
  4. grid → viewer → back (shared element)
  5. Folders and Explore tabs (dock switch, `LumaFolderCard`, `LumaSpaceCard`)
  6. crop: ratio tiles, straighten ruler, Done
  7. the catalog screen, to warm every component class

## 9. Open decisions

1. **Fonts:** decided and bundled (Newsreader + Figtree variable TTFs, OFL texts shipped). Closed.
2. **Switch styling:** closed. Bronze-filled ON track with an ivory thumb (board 07), see conflict #2.
3. **Grid tile radius:** decided, 4dp to match mock 01 (conflict #8). Spec text still says "Image 8dp"; update the spec or revert the token.
4. **Back handling:** closed. `LumaBottomSheet` and `LumaDialog` own back via `PredictiveBackHandler` (activity-compose); see section 5.
5. **Numeric stepper targets:** closed. The chevrons stay 28dp visual halves of the 56dp field, but each is a 48 x 48dp target (up overhangs 20dp above the field, down 20dp below; no overlap, no layout change). The field also carries Increase/Decrease custom accessibility actions.
