# Adaptive layouts: landscape, tablets, foldables, pointer and keyboard

Prototype: `design/explorations/adaptive/index.html`. Use the device presets or drag the corner handle to resize. The readout shows the size classes, navigation, column count and tile size live. The prototype also has screens (All, Folders, People, Viewer, Editor), Touch versus Mouse and keyboard input, and Pearl versus Umber night. Press `?` inside it for shortcuts, and right-click a tile for the context menu. The query string `?p=fold&s=Folders&dark` opens a specific view.

All values are dp. Layouts read `WindowSizeClass` (`androidx.window` / `material3-adaptive` computation only; the UI stays foundation-only) plus `WindowLayoutInfo.displayFeatures` for hinges.

## 1. Strategy in one paragraph

The phone layout is the reference. Larger windows give the **photos** more room; they do not add chrome. The floating dock keeps its material and simply **stands up** into a start-edge rail when the window is wide or short. Content that is a list of places (Folders, People) becomes **list-detail** at Expanded width, and the split snaps to the hinge on foldables. The viewer stays full-bleed: secondary information (Info) becomes a pushing side pane instead of a sheet. The editor moves its tools to the end side in landscape and below the hinge in tabletop. Pointer users get hover-to-select, a right-click menu, and a keyboard model that mirrors every touch gesture. Nothing important exists only on hover.

## 2. Breakpoints

| Width class | Range | Typical device | Height class | Range |
|---|---|---|---|---|
| Compact | < 600 | Phone portrait | Compact | < 480 (phone landscape) |
| Medium | 600–839 | Tablet portrait, small fold, split screen | Medium | 480–899 |
| Expanded | 840–1199 | Fold open (851 × 882), phone landscape (915 × 412) | Expanded | ≥ 900 |
| Large | 1200–1599 | Tablet landscape (1280 × 800) | | |
| Extra-large | ≥ 1600 | Desktop windowing, external display | | |

**Compact height overrides width.** A 915 × 412 phone in landscape has Expanded width but is laid out as "phone landscape": compact insets, rail navigation, no list-detail.

## 3. Navigation placement

| Condition | Root navigation | Geometry |
|---|---|---|
| Width Compact, or Medium, and height not Compact | **Bottom dock** (as today) | 52 high, ≥ 204 wide, centred, 12 above the safe area, AI Search circle 8 to its end |
| Height Compact (phone landscape) | **Start-edge rail** | Same pill turned vertical: 64 wide; items 52 × 52 (icon 20 + label 11/14); 6 padding; vertically centred; 12 from the start edge (after the display cutout inset); AI Search 52 circle 12 below the pill |
| Width Expanded and wider | **Start-edge rail** | As above. Content starts at x = 88 (12 + 64 + 12). |
| Tabletop posture | Rail on the **lower half only**, starting 16 below the hinge | Keeps controls on the flat half |
| Task screens (viewer, editor, search, child screens) | None (spec: "no permanent root dock") | |

The rail is the same component as the dock: one active destination, a sand pill and the 180ms switch. It is **not** a Material navigation rail with a FAB. It floats with the same shadow, or with `edgeHighlight` in dark. There is no navigation drawer at any size. Medium keeps the bottom dock because a 600–839 window is usually a portrait tablet held by its lower half, and the photos benefit from the full width.

**Insets are centralized, never per screen.** Root screens with the bottom dock compose `LumaRootScaffold`; it measures the safe horizontal (cutout/side navigation) and bottom navigation insets plus the dock clearance (`LumaTheme.layout.dock.contentClearance`) and hands them to content as `LumaRootInsets`. Scrolling content pads with `LumaRootInsets.contentPadding(ownGridInset)`; floating controls use `LumaRootInsets.contentBottom`. In rail mode the scaffold draws no bottom dock and adds no clearance (the rail is app-owned and already pads content by `railContentStart`). Child tasks use `LumaScaffold`/`LumaChildScaffold`, where `topBar` is a Column sibling above content. Only viewer and editor stay edge-to-edge. A screen must not call `statusBarsPadding()` to stand in for a bar, nor hardcode a dock clearance.

## 4. Grid columns, insets and maximum widths

### 4.1 Photo grid (All, folder detail, person detail, search results)

```
available   = paneWidth − 2 × inset
columns     = clamp(floor((available + gutter) / (target × density + gutter)), min, 12)
```

| Class | inset | gutter | target tile | min columns |
|---|---|---|---|---|
| Compact width (portrait phone) | 8 | 4 | — (user density 3 / 4 / 5 / 7, default 3; 2 only in the View sheet) | 2 |
| Compact height (phone landscape) | 8 | 4 | 128 | 3 |
| Medium | 16 | 4 | 140 | 3 |
| Expanded and wider | 24 | 6 | 152 | 3 |

Density multipliers apply above Compact: Comfortable ×1.33, Default ×1, Compact ×0.75, Dense ×0.5. Pinch on touch, or Ctrl + wheel / Ctrl ± with a pointer, steps through them. The step anchors on the photo under the centroid or pointer (existing time-lens rule).

Results:

| Window | Pane width | Columns | Tile |
|---|---|---|---|
| Phone 412 × 915 | 412 | 3 | 129 |
| Phone landscape 915 × 412 | 827 (after rail) | 6 | 132 |
| Fold open 851 × 882 | 763 | 4 | 173 |
| Fold open, folder detail | 425 | 3 | 124 |
| Tablet portrait 800 × 1280 | 800 | 5 | 150 |
| Tablet landscape 1280 × 800 | 1192 | 7 | 158 |
| Desktop 1600 × 1000 | 1512 | 9 | 158 |

The grid has **no maximum width**: photos are the content, and letterboxing the timeline wastes the screen. Date headers align to `inset + 8`.

### 4.2 Other grids

| Grid | Target | Gutter | Columns |
|---|---|---|---|
| Folder covers | 176 | 16 × 20 | 2–6 |
| Person covers | 168 | 12 × 20 | 2–5; always 2 in a list pane |
| Wardrobe items | 168 | 12 | 2–5 |

### 4.3 Maximum content widths

| Content | Max width | Alignment |
|---|---|---|
| Body text and state copy | 560 (`maxTextWidth`) | Start of its pane |
| Lists and settings (Sources, Settings, Generation choice) | 720 | Centred in the pane, with list rows full-bleed to the pane up to 720 |
| Bottom sheets | 640 | Centred. At Expanded width and wider, sheets that hold a decision become a centred 560-wide dialog-style sheet. Organize, Info and Details become side panes (§6). |
| Editor tool sheet (Medium) | 640 | Centred |
| Snackbar | 560 | Centred over the content pane, not the window |

## 5. List-detail (Folders, People)

| Width | Behaviour |
|---|---|
| Compact / Medium | Single pane. Tapping a folder or person navigates (as today). Predictive back. |
| Expanded | List pane 320, then a 1dp `divider`, then the detail pane. The first item is selected by default. The selected list row is sand with secondary text in `contentSecondaryOnTint`. |
| Large and wider | List pane 400 |
| Foldable with a vertical hinge (book or flat) | **The split snaps to the hinge.** List width = hinge x − rail. For the Pixel 9 Pro Fold class, 851 wide: 425 − 88 = 337. Nothing straddles the fold. |

- **Folders list row:** 72 high, a 52 cover with 8 radius, name in `control`, and a caption of source · path · count. An unavailable source gets a ghost cover (see `empty-edge-states.md` §3.3). An empty folder gets a frame cover.
- **People list pane:** a 2-column cover grid, 16 radius covers. The selected person gets a 2dp `selectionStroke` ring with a 2dp canvas gap.
- **Detail pane header:** the name in `headline`, plus the source and count line. The pane's own overflow sits top-end.
- **Drag and drop (pointer and touch):** dragging tiles from the detail onto a folder row opens the **Move review** (never an instant move). Dragging onto a collection adds the photos without moving files. The drop target highlights with a 4.5% wash and a 2dp `accent` ring.
- **State restoration:** the selected list item and the detail scroll position survive rotation, folding and process death.

## 6. Per-screen layouts

### All

| Window | Layout |
|---|---|
| Phone portrait | Mock 01 |
| Phone landscape | Rail at start. The header collapses to one 56 row (title `headline` 26 + count inline). The date scrubber is on the **end edge** (opposite the rail, so they never collide), its rail inset 12 from the edge, with the bubble 56 from the finger toward the content. |
| Medium | Bottom dock, 5 columns, root header as phone |
| Expanded and wider | Rail. Grid per §4.1. The scrubber is on the end edge. With a pointer, the scrubber is always visible at 40% and becomes 100% on hover. Dragging it with a mouse gives the same attraction rules, and the wheel scrolls normally. |
| Selection | The task app bar replaces the header with "{n} selected" and Share / Organize / Trash / More at its end. At Expanded width and wider it stays in the header row; there is no floating bottom bar. |

### Viewer

| Window | Layout |
|---|---|
| Phone portrait | Mock 09 |
| Phone landscape | The photo fits the **full height**. Back is top-start. Date and place sit bottom-start in `title` / `caption`. The actions (Share, Edit, Favorite, Info, More) become a **vertical column on the end edge**, 64 wide with 62 per item, vertically centred, in thumb reach while the phone is held sideways. Tapping hides all chrome. |
| Medium | As portrait, with the photo inset 0 and the action row in a 560 maximum pill |
| Expanded and wider | The photo fits within 72 side margins. The top bar shows date · place. The actions are a **floating pill** 28 above the bottom (Share, Edit, Favorite, Info, More, with labels). Hover reveals 48 previous/next arrows at the edges. **Info opens as a 360 side pane that pushes the photo** (it is not an overlay), so the photo stays fully visible. The pane is closed with I or Esc. |
| Tabletop (horizontal hinge) | The photo fits the **upper half** (with an 80 top inset for the bar). Below the hinge: a filmstrip of 64 thumbnails starting 28 below the hinge, then the action row, then a two-line details summary. Swiping the filmstrip pages the photo above. |
| Book (vertical hinge, flat) | Treated as Expanded. If the hinge is *occluding* (`FoldingFeature.occlusionType == FULL`), the photo is fitted into the larger half and Info takes the other. |

### Editor (Frame mode shown; Adjust and Markup use the same regions)

| Window | Canvas | Tools |
|---|---|---|
| Phone portrait | Mock 10 | Bottom sheet |
| Phone landscape | Start side, full height, window width − 320 | **End-side panel, 320 wide, full height.** Top: Cancel / Frame / Done (padding-top 28 for the status bar). Then modes (segmented, 40 high), ratios as a **3 × 2 grid** of 56 tiles, and Straighten with the ruler. Suggest frame moves into the ratio overflow to save height. |
| Medium | Top, full width | Bottom tool sheet 330 high, content capped at 640 and centred |
| Expanded and wider | Start side | End panel 380 wide with the same order. Suggest frame is the last control, and a shortcut legend sits at the panel bottom (pointer only). |
| Tabletop | Upper half | Every tool on the lower half, laid out as phone portrait but 32 side padding, with ratios in one row of 6 |

The canvas always keeps the photo's focal point when the panel position changes. Rotating the device mid-edit preserves the crop rectangle in image coordinates.

### Search, Explore, Sources, Settings

- **Search:** the field is capped at 720 and centred over the results at Expanded width and wider. The results grid follows §4.1. At Large width and wider, Filters open as a 360 end pane instead of a sheet.
- **Explore:** space cards in 2 columns at Medium, 3 at Expanded and wider (never three equal marketing cards; the cards are user-pinned and vary in height by content).
- **Sources and Settings:** a single column capped at 720. At Large width and wider they become list-detail (sections 320 | detail).

## 7. Postures

| Posture | Detection | Effect |
|---|---|---|
| Flat | No folding feature, or `state == FLAT` | Width classes as above. A vertical hinge snaps list-detail splits. |
| Tabletop | `FoldingFeature.orientation == HORIZONTAL && state == HALF_OPENED` | Viewer and editor split at the hinge (above). Grids continue across it but the rail moves to the lower half. Sheets open only in the lower half. |
| Book | `orientation == VERTICAL && HALF_OPENED` | Folders and People use the two halves as list | detail. The viewer shows the photo on the larger half with Info on the other. |

Posture changes animate with the shared-bounds spring (about 300ms); reduced motion crossfades. The image never re-decodes on a posture change.

## 8. Pointer, keyboard, trackpad and stylus

### 8.1 Hover (pointer only, supplementing visible actions)

| Element | Hover |
|---|---|
| Media tile | 6% warm wash (`stateOverlay` hover) plus a **24 selection ring** fading in top-start (6 inset, 1.6 ivory stroke with a 1px ink halo). Clicking the ring selects without long-press. The tile still opens on click. |
| Dock and rail item | 7% wash and the label colour goes to `content` |
| List row, ratio tile, chip | 6–8% wash |
| Viewer | Previous/next arrows at the edges (48, `rgba(35,31,27,.7)`), a cursor-hide timeout of 1.5s idle (chrome stays as the user left it) |
| Scrubber | Thumb widens 4 → 6 and the date bubble appears at the pointer's y |
| Tooltip | 500ms delay on icon-only buttons: name and shortcut ("Info · I") |

### 8.2 Context menu (right-click, two-finger click, long-press with a mouse)

On a tile or a selection, with 232 minimum width, 14 radius and 40 rows:

Open (Enter) · Select / Deselect (Space) · — · Share {n} (Ctrl S) · Add to collection (C) · Move to folder… (M) · Favorite (F) · Edit (E) · Info (I) · — · **Move {n} to trash** (Del, in `error` colour, with Undo; never a hard delete).

If the right-clicked tile is part of a selection, the menu acts on the whole selection and the labels carry the count. Otherwise it acts on that tile alone and leaves the selection intact. Folder rows get Open · Pin · Rename label · Exclude · Show source. Unavailable actions are shown disabled with their reason as the trailing text ("SD card removed").

### 8.3 Keyboard

| Keys | Action | Scope |
|---|---|---|
| ← → ↑ ↓ | Move focus (2dp `accent` ring, 2dp canvas gap) | Grids, lists |
| Enter | Open | Tile, row |
| Space | Select / deselect | Tile |
| Shift + click, Shift + arrows | Extend a range | Grid |
| Ctrl A | Select all in the current view (count includes unloaded items) | Grid |
| Esc | Close menu or sheet → clear selection → close Info → back | Everywhere |
| Del | Move to trash, with Undo snackbar | Selection, viewer |
| F / E / I | Favorite / Edit / Info | Grid focus, viewer |
| / or Ctrl F | AI Search | Root screens |
| Ctrl + / Ctrl − | Grid density | Grids |
| Page Up / Page Down | Previous / next month | All |
| Home / End | Newest / oldest | All |
| ← → | Previous / next photo | Viewer |
| [ / ] | Previous / next ratio | Editor |
| R / H / \ | Rotate 90° / flip / hold to compare | Editor |
| Ctrl Z / Ctrl Shift Z | Undo / redo | Everywhere with history |
| ? | Shortcut sheet | Everywhere |
| Tab / Shift Tab | Moves between regions: rail → header → grid (roving tabindex inside) → scrubber | |

The focus order matches TalkBack order. The roving tabindex keeps one tab stop per grid.

### 8.4 Trackpad, mouse wheel and stylus

- Two-finger scroll is native. Pinch on a trackpad zooms in the viewer and changes density in grids (same as Ctrl + wheel).
- A horizontal wheel or swipe in the viewer pages photos (one per gesture, with a 300ms debounce).
- Stylus: handwriting into the search field (Android 14 `handwriting` delegation). Markup uses the pen pressure and the eraser end. Hovering the stylus shows the same hover states as a pointer.
- Drag out: dragging a tile into another app in split screen or desktop windowing shares a content URI (`DRAG_FLAG_GLOBAL_URI_READ`). Exports, not originals, are dragged when there are pending edits.

## 9. Accessibility and resilience

- Every adaptive change preserves the same TalkBack order: navigation, header, content, then secondary panes.
- Font scale 2.0 on phone landscape: the rail labels hide (icons and content descriptions stay), and the editor panel scrolls.
- Window resizing (desktop windowing, split screen) is continuous: no breakpoint ever changes the scroll anchor. The photo under the top-start of the viewport stays put when columns change.
- Minimum supported window is 320 × 320. Below 360 wide the dock drops its labels for the inactive items (they're already hidden; the active label stays).

## 10. Build notes (Compose)

- One `LumaWindowInfo` `@Immutable` holds only **discrete** values: width class, height class, posture, hinge bounds (rounded to dp) and whether a pointer is present. It is provided via `staticCompositionLocalOf` at the activity root. It is produced by `derivedStateOf` over the raw window metrics, so a desktop-windowing drag that stays inside one class emits **nothing**. The tree recomposes only when a class, the posture or the hinge actually changes.
- **The continuous width is never composition state.** Pane widths and the split are resolved in a custom `Layout` / `MeasurePolicy` from constraints. Column count is computed in measure (`columns = f(constraints.maxWidth)`) and handed to the grid through `GridCells` implemented as a `GridCells` object whose `calculateCrossAxisCellSizes` applies §4.1. A resize therefore re-measures, but no composable recomposes unless the column *count* changes. The `LazyVerticalGrid` keys stay media IDs (`contentType = Media | DateHeader`), so the anchor item holds.
- `LumaDock(orientation = Horizontal | Vertical)` reuses the dock's layout modifier. The active-pill offset is read in placement (`Modifier.layout { … placeRelative(offset()) }`), and the switch between bottom and rail happens once per class change, as a crossfade (alpha) rather than an animated layout.
- `ListDetailPane` is a custom two-slot layout (no Material 3 dependency). `splitAt` comes from the hinge or the default width. Selecting a list item swaps only the detail slot's content (keyed on the item ID); the list does not recompose, and the selected-row highlight is a draw-phase read of `selectedId`.
- **Viewer Info pane:** it enters with `graphicsLayer { translationX }` (240ms). The photo re-fits once, when the pane's final width is known, by changing the photo's constraints in one measure pass (no animated size). Paging photos changes only the image painter and the filmstrip highlight; both are draw-phase reads.
- **Editor ratio change:** the crop rectangle is an animated `Rect` read inside the canvas `onDraw`. Handles are drawn too, with hit-testing done in the gesture handler against the same `Rect`, so the ratio spring never triggers layout.
- **Pointer hover:** hover state comes from `MutableInteractionSource` and is drawn by `LumaIndication` (`Modifier.Node`, draw-only). The selection ring's alpha is read in draw. Hovering across a grid recomposes nothing.
- **Selection, focus and density in grids:** selection is a `SnapshotStateSet<Long>`. Each tile reads `id in selection` through the tile node's draw lambda, so toggling one tile invalidates one draw node. Keyboard focus is real focus (`FocusRequester` per visible item, `focusProperties` for arrow traversal); it recomposes nothing. A density change alters `GridCells` once (one re-measure), with the scroll anchor held.
- **Context menu, shortcut sheet and toasts** are popups or slots hosted above the content. Opening them doesn't recompose the grid.
- **Verification:** use Layout Inspector recomposition counts during a desktop-windowing resize drag. Expect 0 between breakpoints and one root recomposition per class crossing. A Macrobenchmark `ResizeBenchmark` (freeform window resize via `UiDevice`) asserts frame overrun p95 ≤ 0 ms.

### Prototype parity

The HTML prototype follows the same contract:

- The resize handle coalesces pointer moves into one `requestAnimationFrame`. It re-renders only when the layout signature changes (screen, size classes, posture, rail, list-detail, list width, column count): 60 drag steps across 1280–1398 dp caused exactly 1 re-layout. Otherwise the device just resizes and CSS handles the rest: `1fr` columns, and container-query units for the viewer photo fit. A single trailing pass runs 160ms after the drag rests.
- Focus, selection, density, photo paging, Info, ratio, menu, shortcut sheet and toasts all mutate only their element. A `MutationObserver` audit counted, for example, 2 attribute records for an arrow-key move, 1 for Info, 1 for next photo, and 8 for a ratio change.
- Only `transform` and `opacity` animate (the Info pane slide, the wash and ring fades, menu and toast entry).
