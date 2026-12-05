# Create (`:feature:all` – selection actions, collection, collage)

## What it does

The Create surface starts where the owner already is: a live selection in the All grid. It offers
two creations today:

- **Collection** – a manual collection holding the selected photos, created through the existing
  `CollectionsRepository`. Files never move or copy.
- **Collage** – 2–9 photos rendered into one new JPEG through a dedicated editor.

The same sheet also adds to an existing collection, because “make one” and “put these in the one I
already have” are the same intent and should not live behind two menu levels.

The reference trace for Google Photos’ create flow (selection sheet, inline create list, collage
editor, framing context, save/exit states, validation copy and the parity matrix) is
[gphotos-create-re.md](../research/gphotos-create-re.md). It is evidence, not product source; no
Google artwork or template thumbnails are copied.

## Entry points

| What | Where |
|---|---|
| `SelectionActionSheet(...)` | `feature/all/.../create/SelectionSheet.kt` |
| Folders / collections collage entry | `feature/folders/.../FolderDetailScreen.kt` (`SelectionBar`, `collageSelection`) |
| Person page collage entry | `feature/people/.../ui/PersonDetail.kt` (`DetailActions.onCreateCollage`) |
| `CollageRoute(ids)`, `CollageScreen(...)` | `feature/all/.../create/CollageScreen.kt` |
| `CollageViewModel` | `feature/all/.../create/CollageViewModel.kt` |
| `CollageSession`, `CollageOptions`, `CollageFrame` | `feature/all/.../create/CollageSession.kt` |
| `CollageDraft` + saver (process death) | `feature/all/.../create/CollageDraft.kt` |
| Pure slot grammar | `feature/all/.../create/CollageLayouts.kt` |
| Export and framing math | `feature/all/.../create/CollageExport.kt` |
| Collection writes + one-shot completion | `AllViewModel.createCollection`, `addSelectionToCollection`, `CreatedCollection` |
| Route wiring | `app/.../navigation/LumaNavDisplay.kt` (`entry<CollageRoute>`) |

## The sheet

`SelectionActionSheet` is deliberately **not** `LumaBottomSheet`. It is a bottom card with no scrim,
because adding or removing a photo must stay possible while the actions are visible.

- **Peek:** a floating count capsule above a single action rail; the sheet itself is only as tall as
  one row of actions. The capsule carries the count *and* the scope ("17 photos · one day"), so the
  old header's second line survives without costing a header row. It rides the sheet's own offset,
  so dragging reads as one attached surface, and it swallows taps so a photo under it cannot toggle. (The reference APK's `photos_gridactionpanel_peek_height`
  is 100 dp; ours is one 76 dp rail plus insets — the same silhouette.)
- **Rail items are peers.** Icon over label, sized from the viewport so a partial next action is the
  scroll affordance at every width (`SelectionSheet` narrow test at 320 dp). Create's icon takes the
  accent; it is not a filled tile. **Trash is pinned** outside the scroller, after a hairline: it is
  always a full 48 dp target (it used to sit half under the scroll edge), and it still asks once with
  the count.
- **Create opens a list, not cards.** The reference's create menu is 48 dp rows with a 24 dp icon
  (`photos_create_viewbinder_new_creation_item.xml`); ours is two full-width rows with the reason as the
  second line. Collection and Collage state their outcome and limit before the tap.
- **The Collage row tells the truth about why it cannot act:** fewer than two photos → “Choose 2–9
  photos for a collage”; more than nine → “9 photos at most”; select-all → “Select photos
  individually” (a scope is not an arrangement). The same words are the row's supporting line before
  the tap, not an error after it.
- **Count ownership:** the top bar says only “Select”; the live count lives in the capsule, so one fact
  has one home (the old design repeated it in both).
- **One band, one spring:** the sheet reserves a fixed band under the rail for the inline panel and
  leaves it below the screen edge. Opening and closing is then a single offset spring over an
  unchanged layout — no height animation runs at the same time as the drag, which is what made the
  old sheet feel janky. `LumaSheetPhysics`-style projection decides the stop, the carry spring
  settles it, and a detent haptic marks the commit.
- **Drag:** the rail and panel move the sheet (a `nestedScroll` connection lets the inner list consume
  first); there is no grabber row to spend vertical space on. The grid underneath stays live.
- **Privacy:** on the Locked surface `creationsAllowed` is false. Create and Add to collection are not
  rendered at all, so a locked photo cannot be written into a visible collection or collage.

## Collections

`AllViewModel.createCollection` pins the `SelectionSnapshot` and layout the user saw, resolves select-all
off Main in bounded pages (the same resolver trash uses), writes through
`CollectionsRepository.createManual`, and emits `CreatedCollection` only after the catalog really holds
the row. The sheet closes then; a failure keeps the selection and reports the error.

Undo on the snackbar calls `collections.delete(id)` – it removes the collection arrangement, never a
photo. Adding to an existing collection returns the repository's `UndoToken`, so Undo removes exactly the
members that were added.

**Where the creation entry lives.** Collections already exist in this app: Folders lists them, its
Organize sheet creates them, and the viewer's **Add to collection** adds one photo. This surface adds
a *selection-first* entry to that same model — it does not introduce a second concept, a second
store, or a second picker vocabulary. Creating from a selection writes through
`CollectionsRepository.createManual`; adding reuses `collections.add` and its `UndoToken`. A Locked
selection shows no collection action at all, so a private photo can never be filed into a visible
collection.

## Collage

### Layout grammar

`CollageLayout.slots(template, count)` generates eleven families for every count 2–9:

| Family | Shape | Why it exists |
| --- | --- | --- |
| Grid | uniform rows × columns | the honest default; equal weight for equal moments |
| Mosaic | one column of taller cells | a wall with rhythm, still tidy |
| Hero | one large photo plus a column | a lead photo with supporting frames |
| Strip | full-height vertical bands | portraits, tall crops, a filmstrip |
| Rows | full-width horizontal bands | panoramas and skylines |
| Columns | two steady columns, balanced seam | pairs of moments, top to bottom |
| Split | staggered two columns | photographs, not a table |
| Rhythm | full rows alternating with paired rows | a magazine page |
| Banner | a full-width lead over a supporting row | the editorial opener |
| Triptych | three weighted columns, centre first | the gallery-wall triptych |
| Ladder | stepped rows of unequal height | Google Photos' own ninth style, extended to every count |

The names are shapes, not template IDs: no fixed asset list, no numbered “Style 7”. Tests assert the
one property that matters: **the slots cover the whole canvas and never overlap** for every family ×
2–9 photos. That is why a new photo count is a test row, not a new asset.

**No two tiles show the same picture.** At small counts some families necessarily converge (two photos
can only split left/right or top/bottom, with at most a different seam). `CollageLayout.stylesFor`
drops a family whose geometry is already represented at the current count (3% tolerance), and
`representativeOf` points the hidden family at its shown twin so the rail always has exactly one
highlighted style — adding a photo never leaves the selection unrepresented. `CollageCanvasShotTest`
renders contact sheets at six and at two photos (`build/reports/collage-styles.png`,
`collage-styles-2.png`), so a style that silently collapses into another family's picture is caught by
review, not by a user.

### State and performance

- **Decode contract (the empty-collage bug).** `BitmapFactory.decodeStream` returns **null** whenever
  `inJustDecodeBounds` is set. The first version used that null as the “can this be opened?” signal,
  so every preview decoded to nothing and the canvas showed its slot numbers while the grid rendered
  the same photos through a different pipeline. `CollageImageDecoder` now opens the stream once,
  ignores the bounds-decode result, and only treats a failed open (or non-positive bounds) as
  unreadable. `CollageDecoderTest` locks the contract: a real JPEG decodes under the cap, a missing
  file is null, a scheme this build cannot serve is null.
- **The same mistake in the writer.** `MediaStoreImageSink.validate` used the bounds-decode null as a
  failure, so every save would have deleted its own `IS_PENDING` row and reported “didn’t read back”.
  It now opens the stream and compares the reported size. `MediaStoreImageSinkTest` covers the
  matching size, a mismatched size and an unreadable row.
- `CollageSession` holds immutable `CollageOptions` (template, aspect, background, gap, radius) with
  a bounded undo stack. A slider uses `preview` while the finger moves and `commitLive` once on
  release, so one drag is one step.
- Each selected photo owns a `CollageFrame` with `mutableFloatStateOf` scale/offset/rotation. A pinch
  or twist writes those states only; the cell reads them inside a Compose `Canvas` draw lambda and
  uses the **same `frameMatrix` as the exporter**, so a gesture causes draw invalidation, not
  recomposition, and the preview cannot disagree with the saved pixels.
- **Add / replace:** the Photos tool can open the existing catalog picker (the `CatalogPhotoPicker`
  task). Add appends up to 9 photos in one undo step; Replace swaps the focused slot and recycles the
  outgoing preview immediately. The old file is never touched.
- **Rotation:** each photo can be twisted, or rotated in 90° steps from TalkBack custom actions.
  `minScaleForRotation` grows the photo enough to keep covering its slot (a square at 45° needs √2;
  a 16:9 slot at 90° needs 16/9), and pan slack is zero until that growth is paid. Preview and export
  share the matrix, so there is no “looks different in the file” branch.
- Preview bitmaps are decoded one at a time on IO at 720 px and published as they land; a slow
  original never blocks the canvas. The bitmap set is bounded to nine and recycled when the route
  changes or the ViewModel clears.
- **Nothing fails silently:** a source that cannot be opened (deleted file, unmounted card, revoked
  grant, a debug-only fixture URI) decodes to `null` instead of throwing, and the sheet says
  “N of M photos couldn't be read” once. A crash here used to take the whole app down from a
  background coroutine, so the decoder now treats every unreadable source as an empty slot.
- `CollageViewModel` filters videos (the collage grammar is photos). With fewer than two photos left
  it shows a failure panel that names the counts and offers **Choose photos**, which reopens the
  editor with the repaired set; the picker runs in the ViewModel's scope because the navigation
  transition that pushes it must not cancel the task waiting for the answer, and identical ids are
  allowed to retry because a failed open owns no session. It refuses to start while a save is running.
- The Layout tray keeps the template strip on its own full-width row; Add photos and Shuffle order
  move to a second row instead of squeezing beside it. The first open of the screen has no empty
  canvas: previews land one at a time, and a slot paints its own number until its photo arrives.
- **Style tiles are true previews.** `TemplateTile` draws the same `CollageLayout.slots`, gap fraction
  and corner radius the canvas and the exporter use, inside a 64 dp box. A tile cannot advertise a
  looser gap than the file will have.

### Moving photos (drag and drop)

A photo is not moved through a menu. **Hold a photo**: it lifts (a detent), a ghost follows the
finger, and the slot under it takes a quiet accent wash and one border. Drop it on another slot and
the two photos swap, as one undo step with a second detent. Drop it anywhere else and it simply
returns. The frame gesture and the move gesture are distinguished by the long press: a drag without a
hold frames the photo; a hold lifts it. The old filmstrip tap-to-swap stays as the accessible path
(the custom actions and the Photos tool), but it is no longer the only way.

The ghost's position is read in a layout offset, not in composition, so following the finger does not
recompose the cells or the tray. The hit test uses the same slot rects the preview and the exporter
use (`CollageExportMath.slotIndexAt`), so a drop lands where the seam says it will.

### Framing context

Touching one photo — a tap, or the first movement of a drag/pinch/twist — opens a context in the tray:
**Photo N of M**, the live angle, a cross, and the framing verbs (Align, Straighten, 90°, Reset,
Replace, Remove), with the live **Zoom** slider (1×–4×, detent at 1×, one slider drag is one undo
step) directly under them. The tray is a **real sheet with two meaningful positions**: the peek
(196 dp: handle, tool rail and the first style row) and the point where the active panel's own
content ends. It is not 62 % of anything. Fixed fractions were useless in both directions — the low
one hid most of a tool, the high one covered the collage — so the sheet measures its panel
(`CollageTray.onContentHeight`, reported from the content column) and snaps to `content + nav inset`,
capped at `min(72 % of the stage, 580 dp)`; a longer panel stops at the cap and scrolls instead of
growing. The framing panel is therefore about 250 dp, not a half-empty drawer, and the collage keeps
the rest of the screen. `LumaSurface` propagates its min constraint, so the sheet must wrap its
content (`.heightIn(max = …)`, not `.height(…)`) — forcing a height made the panel measure its own
container and never shrink. A drag snaps to the nearer of the two positions on release; both are
reachable and neither is a dead zone. The cross — or Back — returns to the tool the person was
using.

- **Align assist.** While a finger is down, a photo snaps to the slot centre within 2 % of the slot
  and to the nearest right angle within 3°; a 1 dp accent guide marks the axis that engaged and the
  detent ticks once when it engages, never every frame. The thresholds are deliberately small: the
  photo agrees, the finger never loses control. The aid draws inside the cell, so it cannot leak
  outside the collage or into another screen.
- **The same two decisions are buttons.** Align centres; Straighten lands on the nearest right angle.
  Both tick the shared detent and both are undoable.
- **Framing is undoable.** One gesture is one undo step (`beginFrameEdit` on first movement,
  `endFrameEdit` on release; an unchanged gesture removes its own step). Align, Straighten, 90°,
  Reset and Remove each push the value the person saw. Undo/Redo restore pan, zoom and rotation — not
  just layout and order. The snapshot stores transforms by media id, so it never copies frame objects.
- **Remove** takes the photo out of the collage, never the file; the layout re-flows and the action is
  refused at the two-photo floor.
- **The live angle** is its own leaf: twisting invalidates 44 dp of text, not the header, the rail or
  the canvas.
- **TalkBack has the whole framing grammar.** Each slot exposes Rotate clockwise / anticlockwise,
  Straighten, Pan image left/right/up/down and Zoom in/out as named actions. Pan and zoom share
  `panFrame` / `zoomFrame` with the gesture path, so the same pan limits apply and a zoom-out
  re-clamps the offset inside the slot; an action that cannot move reports no change instead of
  pushing a no-op undo step. `CollageFramingMathTest` pins the clamp.

### Export

`AndroidCollageExport` is sequential and bounded:

1. Resolve the real items; refuse if a photo vanished.
2. Allocate **one** output bitmap (long edge 4096 by aspect).
3. For each slot: decode that source at the slot's target edge (bounds first, sampled), apply the
   catalog orientation, clip to the rounded slot, draw with `CollageExportMath.framedDest`, recycle
   the source immediately.
4. Reserve one `IS_PENDING` MediaStore row, write JPEG, re-open and validate the exact pixel size,
   then publish. Any failure or cancellation deletes the pending row.

`framedDest` is the one owner of centre-crop + zoom + pan. It clamps pan so a photo can never expose
the background through its slot, even if a bad state arrives from a restore. The preview uses the
same slot rect and the same gap fraction, so the exported framing matches what was on screen.

Saved files go to `Pictures/Gallery` as `Collage-yyyyMMdd-HHmmss.jpg`. The snackbar names the file and
offers **View**. The crop/collage never touches an original photo.

A failed export keeps the session intact and offers **Try again** in the same snackbar: the collage is
still on screen, so re-running the save is the honest recovery, not a trip back through the picker.

**View** is always offered, and it always works:

- If the catalog has already ingested the new row, View opens it in the app's own viewer and pops the
  collage, so Back returns to the grid. The save calls `LibrarySync.requestSync()` and resolves the
  id for ~2 s, which is what makes this the normal path when the catalog is warm.
- The lookup cannot be a plain URI equality: MediaStore returns the volume it inserted into
  (`content://media/external/images/media/127`) while the catalog stores the canonical volume
  (`…/external_primary/…`) for the same file. `MediaRepository.findByUri` matches the path after the
  volume, and `CatalogFindByUriTest` locks both spellings to one row (and proves unknown files and
  non-media schemes stay unresolved).
- When the id is still unknown, View opens the published URI in the system viewer with
  `FLAG_GRANT_READ_URI_PERMISSION`. The button is never a no-op, and the save is never gated on
  indexing.

## Performance

- No decode, encode, DB read or collection write on Main. `AllViewModel` resolves selection pages off
  Main; collage previews and export run on the injected IO dispatcher.
- Preview memory is bounded to nine bitmaps at a 720 px cap; export holds one output bitmap and one
  decoded source at a time. `CollageImageDecoder` samples from bounds first, so a 48 MP original is
  never allocated whole.
- `CollageCanvas` draws each photo with the shared `frameMatrix` inside a Compose `Canvas`, so a
  pinch/twist invalidates draw only and the preview and exporter cannot disagree. A border drag
  invalidates the canvas (it must re-measure) but not the slider tray.
- **Dragging works before pinching.** `panLimits` derives the slack from the actual drawn bounds
  (cover-crop overflow plus rotation growth) per axis, so a 4:3 photo in a square slot already pans
  sideways at scale 1. The old `panLimit` returned zero until the user pinched, which is why photos
  felt undraggable. Preview and export clamp with the same function.
- **Focus is a set, not a toggle.** The transform gesture calls `focus()` on every pointer frame;
  when it toggled, the "Photo N" capsule appeared and disappeared at frame rate. `CollageSession.focus`
  is now idempotent and a test calls it eight times to prove the pill cannot flicker.
- **Style tiles show your photos.** The Layout rail draws the owner's own previews inside each
  template's slots (same slot math, gap fraction and corner radius as the canvas and the export), so
  choosing a style is a look at the result rather than a guess at a diagram. The bitmaps are the
  previews already in memory — no extra decode, no extra memory — and a slot falls back to the flat
  shape until its photo lands, so the rail never shows a hole. Drawn through the native canvas with a
  remembered `Paint`/`Path`/`RectF`, clipped to the rounded slot; the selected tile keeps its accent
  border. Verified on `emulator-5554` with six photos: Grid, Mosaic, Hero and Strip each render the
  same six pictures in their own arrangement (`tiles-live.png`).
- **A framing drag is one history entry.** The canvas pushes a transform snapshot on the first
  movement past slop, not on every frame, and drops it on release when nothing changed. Undo restores
  the exact pan/zoom/rotation the person left, which the old history did not hold at all.
- The collection chooser is a `LazyRow` with stable keys and `contentType`; the action rail is a short
  horizontal scroller whose item width is derived from the viewport, not a composed list per frame.

Physical-device frame timing for a 9-photo collage and a 3 000-photo collection write is **unmeasured**
on this host. The measurement is one reproducible command that refuses to run while another app owns
the screen, while the phone is asleep, or when the catalog holds more than the seeded library:

```powershell
# Refuse to start while another app owns the screen; --plan touches nothing.
node tools/measure/create-perf.mjs --plan -s 51031VDAQ0008S

# First time only: install the benchmark build and finish its onboarding by hand.
node tools/measure/create-perf.mjs --install -s 51031VDAQ0008S

# Then, with the phone unlocked and idle:
node tools/measure/create-perf.mjs -s 51031VDAQ0008S --seed 3000
```

**28 Nov 2026 attempt (the important negative result).** The phone was finally idle, so the benchmark
build was installed and seeded with 3 000 synthetic photos. The script used to grant
`READ_MEDIA_VISUAL_USER_SELECTED` by adb so the grid would replace the permission panel. On this Pixel
9 that grant was reported as **“All photos”**: the app's own Sources screen showed `Sample library
3,000 items` beside `Internal shared storage 21,940 items`, and the All title read `24,954 photos`.
The run was stopped before any writing; `pm clear` removed the benchmark catalog and the media
permissions were revoked (all three now `granted=false`).

The lesson is now enforced in code: the authoritative gate is the **catalog count**, not the
permission flags. After seeding, `assertSeedOnly()` reads the All title and refuses unless it equals
the seed, or `--allow-real-media` was passed deliberately. A run over a clean profile (no personal
photos) is the only privacy-safe way to get these numbers on this device; full access cannot be
narrowed to the synthetic source.

**3 Dec 2026 emulator run.** The benchmark build ran on `emulator-5554` with **no photo permission**
and 3,000 synthetic photos. Three harness defects were fixed to get there: R8 renamed
`AndroidComposeView` (a keep rule restored the provider), create rows merge their title and supporting
line (label matching is line-aware), and the grid starts selection with a real long press (the harness
holds the tile for 900 ms). The collection naming dialog is a separate window, so that one surface is
driven with UiAutomator. The fixture grid flag shows the seeded rows with no personal library.

`tools/measure/create-perf.mjs` seeds the app's own synthetic source, drives the real UI through the
automation provider (`luma act <node-id> --action longClick` enters selection; no coordinates, no
screen scraping), resets `gfxinfo` per bucket and writes:

- collage: selection + editor open, pan/format/style, save (three buckets);
- collection: select-all → Create → Collection → name → create → Undo of the 3 000-member write;
- `summary.json`, `summary.md` and the raw `gfxinfo`/`framestats`/`meminfo` dumps under
  `tools/measure/out/<stamp>/`.

It reads frame percentiles and PSS, not averages. The wall times are upper bounds because the
automation polls every 250 ms. The emulator baseline below is labelled and is not a device claim; the
Pixel 9 table above it is.

### Pixel 9 baseline (4 Dec 2026, benchmark build, real library)

Measured on `51031VDAQ0008S` (Pixel 9, API 37) over the owner's real catalog (22,065 items, read with
`--seed 0 --allow-real-media`), `dumpsys gfxinfo` per bucket:

| Journey | Wall ms | Frames | Janky | p50 | p90 | p95 | p99 | PSS KB |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Collage open (9 photos, includes the driven selection) | 68,662 | 205 | 2.93 % | 8 | 11 | 17 | 40 | 194,778 |
| Collage route open (8 photos, no selection) | 6,675 | 15 | 6.67 % | 8 | 19 | 24 | 24 | 191,933 |
| Collage edit (pan/format/style) | - | 29 | 10.34 % | 6 | 25 | 34 | 36 | 190,185 |
| Collage save (export + publish) | 7,748 | 20 | 5 % | 5 | 9 | 19 | 19 | 233,932 |

- The app's own work is **p50 5–10 ms, p99 19–40 ms**; the 9-photo bucket's 205 frames include the
  harness's long press, eight selection taps and the sheet animation. The route bucket (15 frames,
  p99 24 ms) is the screen's own composition.
- The editor buckets from the same run (open 10 frames p99 53 ms, Adjust p99 28 ms, drag p99 36 ms)
  are in [editor.md](editor.md) with the same caveats.
- The collection write was **skipped** by the real-library rule (`--write-collection` opts in); the run
  read the selected photos and wrote one collage copy, leaving originals untouched.
- This is `dumpsys gfxinfo`, not macrobenchmark FrameTimingMetric; wall time includes 250 ms polling.

### Emulator baseline (API 36, SwiftShader, not a Pixel 9 claim)

Measured 3 Dec 2026 on `emulator-5554`, benchmark build, 3,000 synthetic catalog items, `dumpsys
gfxinfo` per bucket:

| Journey | Wall ms | Frames | Janky | p50 | p90 | p95 | p99 | PSS KB |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Collage open (select 9 + editor) | 63,511 | 151 | 35.1% | 32 | 53 | 85 | 550 | 93,443 |
| Collage edit (format, style, pan) | - | 38 | 23.68% | 24 | 38 | 57 | 73 | 100,230 |
| Collage save (export + publish) | 10,847 | 303 | 16.5% | 32 | 46 | 53 | 73 | 217,458 |
| Collection write (3,000) | 18,680 | 121 | 36.36% | 34 | 69 | 81 | 117 | 86,240 |

What the numbers say, and what they do not:

- Software rendering inflates both jank and frame times; these numbers are a **baseline for the
  journey and the memory shape**, not evidence of Pixel smoothness.
- The open bucket is the slowest and the noisiest: nine preview decodes, the first composition and
  the automation-driven selection, with a p99 of 550 ms on the emulator.
- Save is the memory high-water: ~217 MB PSS with one 4096 px output and the decoded sources alive.
- The 3,000-member write finished in ~19 s wall (automation upper bound); its busy state keeps the
  list at 36% janky on the emulator.
- The Undo snackbar expired before the harness reached it, so the benchmark collection remains in the
  emulator app's own catalog. No owner photo was involved.
- Measured build: the **04:22 benchmark APK** — draggable sheet, photo context and expanded Zoom
  included. The sheet changes lowered edit jank from 50% to 23.7% and save jank from 27% to 16.5%
  versus the 03:16 build on the same emulator; the open bucket's p99 is noisier and not comparable
  run-to-run because it contains the automation-driven selection.
- **A second run on the preview-cap build (05:31)** measured 51.6 % janky open, 35.5 % save and
  217,892 KB PSS. Emulator/SwiftShader variance (35–52 % janky across runs) is larger than the
  preview-cap effect, and the 4096 output still dominates the save high-water, so that run is
  recorded as variance — not as a regression or a win. The cap's regression test is
  `largeCollagesDecodeSmallerPreviews`.
- Previews are decoded at **560 px for 5+ photos** and 720 px below (`previewEdge`): a
  9-slot cell is about a third of the canvas, so 560 is already oversampled and the smaller set cuts
  resident preview pixels ~40 % (about 7 MB) without a visible difference. Below nine, a full-height
  cell still gets 720.

Device-free checks of the harness: `node tools/measure/create-perf.mjs --self-test` (parsers plus
label-to-clickable hit-testing) and `node --check tools/measure/create-perf.mjs` both pass; the guard
was exercised against the live phone while another app was in front and refused to start.

## Known limits (honest)

- Collages are photos only; videos are rejected with a sentence, not silently dropped.
- **Folders and collections have Collage.** Their selection top bar shows a contextual **Collage**
  link exactly when the selection is 2–9 explicit photos; it opens the same editor route, so the
  framing, export and View behaviour are identical to All. A whole-folder select-all is refused
  (a scope is not an arrangement), and collection creation already lives in Folders' Organize flow
  ("New collection"), so the two creation verbs are both reachable there.
- **People has Collage too.** A person's selection top bar shows the same contextual link for 2–9
  chosen photos (select-all excluded), routed to the same editor. Its five-action bottom bar is left
  untouched — the comment there is right that a sixth weighted action would squeeze the destructive
  one — so the creation entry lives beside the count where Folders put it.
- **Still not a single shared sheet.** All owns the rich `SelectionActionSheet` (Create tray, collections,
  collage); Folders and People expose the creation verb through their own contextual bar. A unified
  surface means moving the sheet (and its collection/collage trays) into a shared UI module and teaching
  each grid to feed it; that is the next structural step, not a missing capability.
- The exported collage is a new library item with a working **View** action (in-app when the catalog
  has it, system viewer otherwise).
- **Process death:** `CollageDraft` (format + order, including photos added after the route) uses
  `rememberSaveable`; the same photos reopen in the same layout. Per-photo zoom/rotation is
  deliberately not persisted, so a kill resets framing to fit while keeping the arrangement. Undo
  also restores order/layout, not the live pinch.
- A replacement uses the catalog picker’s single-selection path; it does not add a new picker or a
  second media source.

## Verification

- `CollageLayoutTest` (16): coverage/non-overlap across 10 templates × 8 counts, no two visible styles
  are the same picture at any count (and every hidden family resolves to a shown twin), at least six
  distinct styles from four photos up, pan slack from the cover crop at scale 1 (4:3 drags sideways,
  square does not until zoomed), snap thresholds, drop hit-testing against the drawn slot rects, a
  framing gesture is one undo step and an unchanged one leaves none, Align/Straighten undo, Remove
  undo and the two-photo floor, repeated `focus()` cannot toggle the pill, rotation cover/pan, aspect
  output, add/replace/undo, draft round-trip, post-save baseline.
- `CollageTrayTest` (3): the photo context shows the header, live angle, verbs and the cross; the
  verbs edit the frame and Undo restores it; leaving the context brings the tool rail back
  (`build/reports/collage-photo-panel.png`).
- `CollageFramingMathTest` (5): pan is refused when the photo exactly covers its slot, stops at the
  real slack, zoom clamps to 1×–4× and reports no change at the ends, zooming out re-clamps a pan that
  was legal at a higher zoom, and an unmeasured slot refuses instead of guessing. These are the
  TalkBack pan/zoom actions' contract, shared with the gesture path.
- `SelectionActionSheetTest` (8): Create list, 2–9 rule, 10 photos says “9 photos at most” and does
  not open, select-all says “Select photos individually”, pick order, rail reachability, Locked has no
  creation path, and the 320 dp narrow sheet renders with its action labels intact
  (`build/reports/create-sheet-narrow.png`).
- `:feature:folders` (107, incl. `CollageSelectionTest` 4): 2–9 accepted, 1 and 10 refused, select-all
  never becomes a collage.
- `:feature:people` (73, incl. `PersonCollageSelectionTest` 4): green after the person-page collage
  entry; 2–9 accepted, 1 and 10 refused, select-all never becomes a collage.
- `CollageCanvasShotTest` (5): six real slots with a rotated, a zoomed/panned and a reset frame; a
  real touch swipe moves a photo at fit; a real 700 ms hold then a drop on the next slot swaps the two
  (the reported "falls back" bug); contact sheets of the visible styles at six and at two photos.
  Captured for visual review at `feature/all/build/reports/collage-canvas.png`, `collage-styles.png`,
  `collage-styles-2.png` and `collage-photo-panel*.png`.

**Emulator gesture verification (3 Dec, final benchmark 04:22).** A real `input draganddrop` from
Photo 1 to Photo 2 swapped the two photos (the purple/blue tiles reversed, focus moved to the target,
Undo lit). Dragging the handle expanded the sheet from the 196 dp peek (tool rail + first style row)
to the full styles, buttons and hint; tapping a photo opened the framing context automatically, with
the Zoom slider revealed and the canvas staying exactly where it was. The harness also completed onthis build; its table is above and is measured on the final chrome.

**Content-driven sheet (4 Dec).** Replaced the fixed 62 % expansion with the measured content height.
On `emulator-5554` (1080×2400, API 36, debug build): the peek still shows handle + rail + first style
row; tapping a photo opens the framing panel at its own ~250 dp, so the verbs and Zoom are visible
**and** all eight collage tiles stay on screen (previously the sheet covered the lower half with empty
surface); tapping Layout opens to rail + styles + Add photos/Shuffle + hint with nothing clipped; a
real `input swipe` down on the handle snapped to the peek and a swipe up snapped back to the full
panel — two positions, no half-open stop. `CollageTrayTest` now asserts
`theFramingContextShowsZoomAndSizesToItsContent` (measured height under 400 dp) instead of the old
"expanded reveals Zoom" behavior, since Zoom is always present. Still `:feature:all` **147 tests, 0
failures**.

**Mixed-media recovery (4 Dec, `emulator-5554`, debug build).** Opening
`collage?ids=<photo>,<video>` shows **“Can't make this collage”** — *“This selection has 1 photo and 1
video. A collage needs at least two photos.”* — with **Choose photos** and **Close**. Choose photos
opens the catalog picker; two photos and **Use photos** reopen the editor at `2 photos`. The first
build wired that button to a `rememberCoroutineScope` and it did nothing: the navigation transition
that pushes the picker cancels the composition's coroutine, so the broker's request was dropped
before the picker could answer. The call now runs in `CollageViewModel.viewModelScope`
(`requestChoosePhotos`), the same ownership `requestAddPhotos`/`requestReplacePhoto` already had.

**Main-thread evidence (4 Dec, debug build with StrictMode `detectAll`).** Cleared logcat, then opened
a collage (eight decodes) and saved it (4096 px export + MediaStore publish): **zero**
`StrictMode policy violation` lines, so no disk, database or decode call reached the UI thread. An
idle 1.9 s window renders 0 frames, so frame counting is not a stall detector on a static screen; the
save window rendered 65-109 frames with p50 23-65 ms and 8-67 % janky across three runs on the shared
emulator. That spread is machine noise, not a product number - no win is claimed from it. The export
now runs at `THREAD_PRIORITY_BACKGROUND` (restored in `finally`) so it cannot outrank the render
thread; its effect is unmeasured on this host.

**Save memory and jank, measured (4 Dec).** Eight photos, `emulator-5554`, debug build, `dumpsys
gfxinfo` reset immediately before each Save and read 1.9 s later; `dumpsys meminfo` sampled nine times
during the export for the peak. Five windows per variant:

| Variant | Peak PSS | Spike over base | Janky (median of 5) | p50 | Slow-UI frames |
| --- | --- | --- | --- | --- | --- |
| 4096 px output (shipped) | 274-278 MB | ~120 MB | 11.1 % (4.6-17.1) | 31 ms | 3 |
| 3072 px output (trial) | 222-234 MB | ~60 MB | 17.2 % (6.9-40.0) | 30 ms | 3 |
| 4096 + opaque output (final) | 293 MB | ~113 MB | 10.2 % (2.8-16.1) | 24 ms | 2 |

What this says, honestly:

- The spike is the output, not waste: a 4096x4096 `ARGB_8888` bitmap is 67 MB, and the JPEG encoder
  needs roughly its own fraction again, so ~120 MB for ~2 s is the floor at that resolution. The
  write path itself is clean - `MediaStoreImageSink.writeJpeg` streams `Bitmap.compress` straight to
  the provider, no copy and no in-memory JPEG buffer.
- **3072 halves the spike (about -60 MB) but does not improve jank** (the median is worse, inside the
  noise) and it gives up real resolution, so it is **not adopted**: a transient, bounded spike on a
  modern phone is the cheaper thing to spend than the sharpness of a saved photo.
- Releasing the resident previews before the allocation would save only ~11 MB and would blank the
  artwork under the progress bar for the duration, so it is deliberately not done.
- The final build adds one free touch: the output is marked `setHasAlpha(false)` when the background
  is opaque (all six are), so Skia skips the alpha channel through the encoder. Delta and jank both
  moved in the right direction (113 MB, 10.2 %, p50 24 ms) but inside the noise - recorded as "no
  regression", not as a win.
- Emulator jank at this magnitude (10-17 % of 30-50 frames) cannot separate these variants; the
  decision above rests on the memory arithmetic and the quality trade, not on frame counts. A Pixel
  run is still the only way to qualify smoothness.

**Reference catalog, reverse-engineered (4 Dec).** From `binaries/gphotos/base.apk`:
`assets/grid_template_group.binarypb` ships the collage **grid catalog** — `GRID_ONE`,
`GRID_TWO_1..4`, `GRID_THREE_1..6`, `GRID_FOUR_1..5`, `GRID_FIVE_1..4`, `GRID_SIX_1..4`, each with a
remote preview name (`preview_gridone_02.webp`, …) and a `GRID` / `GRID_SQUARE` tag. So Google offers
**4 / 6 / 5 / 4 / 4** arrangements for 2 / 3 / 4 / 5 / 6 photos, drawn from six shape families
(`gridone…gridsix`), some square-cropped on a mat. `assets/template_family_group.binarypb` adds the
*decorated* families (Basic Grid, Grid Border, Grid Retro, 3D Shadow, Film Plus, Diwali, Valentine,
Botanical…) — those are artwork, not geometry, and are deliberately not copied.
`assets/local_template_group.binarypb` lists the legacy portrait/landscape frames.

The per-template geometry is **not** in the APK — it is fetched from
`https://www.gstatic.com/photos-create/collage-templates/` — so the 23 referenced preview images were
downloaded and measured (gutter detection over the public thumbnails) to read the real arrangements:
full-width bands equal and unequal (`.38/.57`, `.57/.38`, `.30/.10/.21/.30`), side-by-side columns,
hero-left + two stacked, 2×2/2×3 grids, and a big cell with a 2×2 of small ones. Nothing of that
artwork or those names ships here; only the *shape grammar* informed the families we generate.

What that changed: our grammar already had ten families, and `Rows` was the only band layout — equal
heights. Google's ladder (`GRID_TWO_3/4`, `GRID_FOUR_1`) is the missing shape, so `CollageTemplate`
now includes **Ladder**: full-width bands with a heavy lead band and stepping supporters, distinct
from `Rows` (equal) and `Rhythm` (single/paired alternation). `CollageLayoutTest` gained
`theLadderIsWeightedBandsNotEqualRows` and `everyCountMatchesOrBeatsTheReferenceCatalog`, which
asserts we never offer fewer arrangements than the reference (4 at two photos, at least 6 above).

**The whole flow, end to end (audited 4 Dec).**

- **In:** the selection sheet's Create tray (2–9 photos, exact selection only — no select-all, which
  is a scope and not an arrangement), the contextual **Collage** link in Folders and People when
  2–9 explicit photos are chosen, or a restored draft for the same route. What travels is the photos,
  their pick order (which becomes the tile order), and the draft's format/order/frames.
- **While in:** the canvas is the subject; the sheet has two positions (peek, content); tapping a
  photo opens framing; every gesture is one undo step; a save is non-modal with a progress bar.
- **Out on completion:** Save publishes to `Pictures/Gallery`, the snackbar says what was saved and
  offers **View**, the unsaved baseline resets, and the collage stays open for more edits (deliberate:
  a second save should not warn about discarding). Closing after a save does not ask to discard.
- **Out on cancel:** the cross, Back, or the system gesture. With edits it asks *Discard this
  collage?*; without edits it leaves. Back inside a photo context leaves the context first, so one
  control always owns one exit.
- **Out on error:** fewer than two readable photos → a Failed screen with the reason and Close;
  unreadable sources → "N of M photos couldn't be read." with the rest usable; save failure →
  snackbar with the specific reason (out of space, memory, access revoked); a save in flight cannot
  be dismissed by Back or double-fired by Save.
- **Gap found and fixed:** a route or draft with **more than nine** photos used to say "10 photos",
  draw nine and then fail at export with a layout error the owner could not act on. The load now
  bounds to nine and says "A collage holds 9 photos. 1 more was left out." The picker and the
  selection sheet already enforced the bound; this covers the paths that bypass them.
- **Known, not changed:** a selection that happens to include a video still enables Collage (the
  selection state tracks ids, not kinds); the video is dropped and now announced by a sentence rather
  than silently. Refusing the entry outright would need a per-kind count in `SelectionState`.

**Collage open: what it costs, and one thing that did not work (4 Dec).** The open decodes previews
one at a time and republishes `CollageUi.Ready` after each, so an eight-photo open is eight decodes
plus eight full-screen frames of ~48 ms. Measured warm route open, eight photos, `gfxinfo` reset
before the open and read 2.2 s after, five runs, repeated in two separate sessions:

| Variant | Janky (median) | p50 | p99 | Frames |
| --- | --- | --- | --- | --- |
| Sequential decode (shipped) | 50 % / 54.5 % | 48 ms / 48 ms | 117 ms / 133 ms | 9-11 |
| Sequential decode, same build, 20 min later | 66-75 % | 57-69 ms | 121-150 ms | 12 |
| Window of 3, publish per window | 85.7 % | 65 ms | 133 ms | 6-10 |

**Deterministic trace of the open (4 Dec).** `atrace --async_start -c -b 32000 -a app.luma.gallery.debug
view gfx`, one 8-photo route open, `--async_dump` parsed into per-tid B/E slices (`parse_trace.py`
in the workspace root). 7408 slices, 1823 on the main thread. What the main thread actually spends:

| Phase | Slices |
| --- | --- |
| First frame after navigation | `Choreographer#doFrame` 134-188 ms; inside it `measureAndLayout` 127-134 ms and `Record View#draw()` 152-168 ms |
| Each preview publish | 11-49 ms depending on run and photo count (2 photos: 1-3 ms; 8 photos: 11-64 ms) |
| GPU sync inside some frames | `postAndWait` up to 125 ms, `present`/`HwcPresentDisplay` 25 ms — emulator GL, not our code |

So the open is **dominated by the first composition** (one layout and one draw pass over the top bar,
eight cells and the tray), not by the decodes, and the per-publish frames scale with the number of
tiles — which pointed at the thumbnails re-uploading: `asImageBitmap()` was called bare in
composition, so every publish built a new `ImageBitmap` wrapper for all N thumbnails and Compose
re-uploaded each texture. Both call sites now cache it with `remember(bitmap)`. That is correct on
its own terms (it removes a wrapper allocation and a texture upload per recomposition) but **it is
not a measured win**: three traces gave publish medians of ~40 ms without it, ~25 ms and ~50 ms with
it, while single frames swung from 162 ms to 475 ms between runs on the same build. The trace
separates the *sources* cleanly; it does not separate the *variants* on this host.

Conclusion: on `emulator-5554` the open cost is 134-190 ms of first composition plus N publishes of
11-64 ms, with emulator GPU sync adding up to 125 ms per frame and run-to-run outliers of 380-475 ms.
Reducing it further, and proving the reduction, needs a device where `postAndWait` is not a
confound.

**First composition, trimmed (4 Dec).** Two structural wastes were removed from the open path: the
screen had a **nested `BoxWithConstraints`** whose only output was one `wide` boolean (a whole extra
subcomposition on every open — now `LocalConfiguration.screenWidthDp`), and the style tiles allocated
a `RectF` per slot per draw (hundreds per open — now `slotRect(..., out)` writes into the remembered
rect, matching the no-allocation-in-draw rule). Eight-photo open, one atrace each, same protocol —
build 04:08 (before) against build 04:15 (after):

| Sub-metric (main thread) | 04:08 | 04:15 |
| --- | --- | --- |
| `Record View#draw()` | 246 ms | **195 ms** |
| `AndroidOwner:measureAndLayout` | 184 ms | **143 ms** |
| `Recomposer:recompose` | 228 ms | **189 ms** |
| First frame after navigation | 119 ms | **87 ms** |

**Then the same build was traced twice in a row, and the numbers moved 35 %:** `Record View#draw()`
237 ms vs **175 ms**, `measureAndLayout` 170 ms vs **120 ms**, identical APK, identical protocol,
back to back. That invalidates the table above as evidence: every "before/after" column in it is
inside the same-build spread. The three changes stand on their own terms — one fewer subcomposition,
no `RectF` per slot per draw, and the tile slot rects and rounded clip `Path`s now cached in a
`TilePathCache` and rebuilt only when the tile's geometry changes instead of ~30 `Path` constructions
per tile per draw — but **no speed-up is claimed from them**. What is verified is correctness: 147
tests, the tiles render with rounded corners and real photos, and a save on the same build published
`Collage-20261204-042330.jpg` at 4096x4096.

The honest conclusion after nine traces: this emulator has a ~35 % run-to-run spread on the very
metric meant to grade the work. It cannot validate single-digit-millisecond changes, so further
open-path tuning stops here until the Pixel numbers exist.

**Release vs debug: most of the measured cost was the debug build (4 Dec).** Every number earlier in
this section came from `assembleDebug`. The benchmark build (`assembleBenchmark`, R8 + minified, no
StrictMode/JankStats/LeakCanary) was rebuilt from the same tree (04:28:54) and traced with the same
protocol, same 8 photos, same emulator:

| Main-thread slice (one open) | Debug (04:15-04:20) | **Release (04:28)** |
| --- | --- | --- |
| `Record View#draw()` | 175-246 ms | **86 ms** |
| `AndroidOwner:measureAndLayout` | 120-170 ms | **62 ms** |
| `Recomposer:recompose` | 189-252 ms | **52 ms** |
| Slowest frame | 87-188 ms | **81 ms** |
| Frames in the open | 6-14 | 57, 3, 10, 46, 30, 30, 81, 3, 1, 12 ms |

So **60-75 % of the "134-188 ms first composition" was debug overhead**, not product cost. The build
that ships composes the open in 52 ms of recomposition and 62 ms of layout, with a worst frame of
81 ms — on an emulator with a software rasteriser.

Save on release: four consecutive saves each published a 4096x4096 JPEG; peak PSS during export was
**185 MB** against 275 MB on debug (no JIT heaps, no debug instrumentation). The 1.9 s export window
itself is still busy — 53-83 % janky frames, p50 57-73 ms — while the longer harness window reported
16.5 %; the denominators differ (a 1.9 s slice of pure export versus the whole journey), so both are
recorded rather than the flattering one.

What that means for the objective: the alarm was largely an artifact of profiling the debug build.
Hardware smoothness still needs the Pixel, but the product cost is a fraction of what the debug
traces suggested.

**The export jank is encoder-bound, not UI-bound (4 Dec).** Two suspected causes were removed and
measured on the release build, three save windows each, `gfxinfo` reset before Save and read 1.9 s
later:

| Variant | Janky (median of 3) | p50 | Frames in window |
| --- | --- | --- | --- |
| Baseline | 62.5 % | 65 ms | 21-32 |
| Progress ticks no longer recompose the screen (derived `savingNow`/`failure`, fraction read in the bar's draw lambda, effects keyed on the result instead of `save`) | 78 % | 65 ms | 21-32 |
| Also no spinner in the Save button (determinate bar only) | 65 % | 61 ms | 18-20 |

Removing the recompositions and the spinner did **not** move the jank. What it did do is cut the
frames the app asks for (32 → 18) — and every remaining frame is still 57-73 ms, because the JPEG
encoder owns the CPU for those two seconds. That is the honest shape of it: during an export the
screen is deliberately inert (Back blocked, Save disabled) and the only truthful feedback is the
determinate bar advancing once per photo. The changes are kept — fewer recompositions and no
decorative animation competing with the encoder is right — but no jank win is claimed from a window
that is 18-20 frames long on a software rasteriser.

**Reconciling the save numbers: the percentage was lying (4 Dec).** The harness reported 16.5 % janky
for the save step while the 1.9 s slice reported 60-85 %. Both are correct; the denominators differ,
and the harness's own window was reproduced to prove it (reset, click Save, read after the "Saved"
snackbar — identical to a 4 s window because idle adds no frames):

| Window | Frames | Janky % | Janky frames | p50 | p99 |
| --- | --- | --- | --- | --- | --- |
| 04:22 build, spinner still present | 303 | 16.5 % | ~50 | 32 ms | 73 ms |
| 1.9 s export slice, current | 18-22 | 60-85 % | ~13 | 57-69 ms | 73-89 ms |
| Harness window, current | 22 | 50-64 % | ~13 | 53 ms | 73 ms |

So the spinner removal **stopped the app requesting ~280 frames it did not need**, and the absolute
number of janky frames fell from ~50 to ~13. The percentage rose only because the frame count
collapsed from 303 to 22. For an export that the user cannot interact with (Back blocked, Save
disabled), frames-requested and janky-frame-count are the honest metrics, not a share of a shrinking
denominator. Every remaining frame is 53-73 ms because the encoder owns the CPU.

Open item from the reconciliation, now closed — it was **not** an app defect. The harness's 3,000-photo
collection step timed out because the IME was still up when it read the dialog's button bounds: the
keyboard animates away on the tap, the dialog shifts down, the tap lands on the scrim, the dialog
closes and nothing is created. `fillCollectionName` now hides the IME first (`input_method` says
`mInputShown=true` → Back), re-reads fresh bounds, and verifies the typed name before confirming. The
journey then completes and undoes its own write.

The write itself is proven independently: `aThreeThousandPhotoCollectionWritesEveryMember` seeds 3,000
photos and asserts 3,000 membership rows in **0.167 s**, which is what the chunked `bindChunks()` insert
exists for (SQLite caps bound variables at 999).

Full table on the release build, same run (`app.luma.gallery`, benchmark, seed 3000):

| Journey | Wall ms | Frames | Janky | p50 | p99 | PSS KB |
| --- | --- | --- | --- | --- | --- | --- |
| Collage open (9 photos, includes 9 driven taps + sheet animation) | 55,569 | 122 | 68.0 % | 53 | 200 | 106,354 |
| **Collage route open (8 photos, no selection)** | 5,697 | **10** | 60.0 % | 61 | **81** | 116,607 |
| Collage edit (pan/format/style) | - | 31 | 54.8 % | 44 | 93 | 113,516 |
| Collage save (export + publish) | 6,502 | 15 | 60.0 % | 40 | 69 | 229,917 |
| Collection write (3,000) | 23,170 | 117 | 52.1 % | 44 | 150 | 110,359 |

The first row and the second row are the same screen measured two ways. The 9-photo bucket contains
the harness's own work — one long press, eight selection taps and the sheet animation all land inside
the window, hence 122-127 frames. The route bucket opens the same destination straight from the grid:
**10 frames, worst 81 ms**, which matches the atrace worst-frame figure exactly. So the app's own open
is ten frames of work on a software rasteriser, not the 68 % the selection bucket suggests; the
selection journey is real but it is mostly the harness driving the UI.

Wall times include 250 ms automation polling and the open bucket includes the driven 9-photo selection,
so both are upper bounds. These are emulator numbers on a software rasteriser; they are a baseline for
the device run, not a smoothness claim.

**Deferring the tray was tried and reverted.** Composing the canvas alone for the first frame and the
tray on the next (`withFrameNanos`) was the obvious way to put the photos on screen sooner. Traced:
first frame **178.9 ms** against a 162 ms median baseline, followed by a **310.7 ms** second frame
(`animation` 152 ms, `Recomposer:recompose` 151 ms, `measureAndLayout` 171 ms) — so the split cost
more than it saved and added a one-frame empty band under the collage. Reverted; the single pass is
kept.

**Parallel decode, tried and reverted — with a caveat that matters.** Decoding three at a time and
publishing per window cuts the publish count from eight to three. It measured p50 26 ms in one quiet
session and 65 ms in a back-to-back session, so it was reverted: no win was demonstrable on this
surface. `CollageViewModel` carries the reasoning beside the loop so it is not re-attempted blindly.

What that points at: the cost was the per-publish recomposition (a new `CollageUi.Ready` invalidated
everything that reads `ui`, so each preview repainted the top bar, canvas and tray), not the decode
count. **That is now fixed and measured by counting, not by frame times.** `CollageUi.Ready` holds a
`CollagePreviews` — a `SnapshotStateMap` created once and mutated in place — and each `CollageCell`
reads its own key. atrace recomposition slices for one open: **11 slices at 8 photos vs 10 at 2
photos** (previously the count grew with the photo count), with a largest slice of 93 ms at 8 photos
vs 22 ms at 2. Preview arrivals no longer rebuild the screen.

The remaining scaling is draw and layout, and it is the feature: `Record View#draw()` 246 ms at 8
photos vs 133 ms at 2, `measureAndLayout` 184 vs 107. That is the photo-filled style tiles and eight
cells being rasterised — 88 bitmap draws per tile pass on the emulator's software GL, which a real
GPU does as textured quads. Worth stating plainly rather than "fixing" by making the tiles abstract
again.

Frame-time caveat, kept because it is still true: absolute p50 drifts by more than 30 % on this host
with identical code (48 ms → 57-69 ms, same build, host CPU 22 %), so frame metrics over 6-12 frames
are not a measurement surface here. The recomposition **counts** above are; they are stable.

- `AllScreenTest` (40): existing selection/trash/day flows still pass with the new sheet; a new
  test proves collection creation uses the pinned selection and the pick order.
- `LooksTest` and the editor suite cover the editor upgrade.
- Compiles: `:feature:all`, `:feature:editor`, `:feature:viewer`, `:app` (`compileDebugKotlin`).
- Full run on 3 Dec 2026 after the photo framing context, align assist, framing undo, hold-to-move
  and the draggable sheet: `:feature:all` **147 tests, 0 failures** (146 after the sheet work, plus
  `everyCountMatchesOrBeatsTheReferenceCatalog` and `theLadderIsWeightedBandsNotEqualRows`); `:feature:viewer` 328 and `:app`
  151 were green in the previous pass and are untouched by this one; `:app:assembleDebug` builds
  (218,449,128 B at 04:18). `:app:assembleBenchmark` (127,436,753 B at 04:22) was built with the
  lint-vital tasks excluded: lint itself crashes on `core:data` (`ZipException`), not on this code.
- **The installed debug build was stale.** The Pixel 9 was running an 18:19 APK, which is why the old
  "album" wording and the old bottom sheet were still on screen after the source was renamed. The
  00:30 APK was installed at 00:31 (`lastUpdateTime=2026-11-28 00:31:45`); `aapt2 dump strings` on it
  contains `Add to collection` and `New collection` and no `Add to album` / `New album`.
- `CatalogFindByUriTest` (1, in `:core:data`): `external` and `external_primary` spellings resolve to
  the same row; an unknown media id and a `file://` URI resolve to null.
- Emulator reproduction of the reported defect: the debug APK was installed on an API 36 emulator
  with nine real JPEGs in MediaStore. The grid rendered all nine; Create → Collage showed the two
  selected slots as empty numbered placeholders. The decode fix was then re-verified on the same
  emulator (next bullet); `CollageDecoderTest` keeps it from regressing without a device.
- Post-fix emulator run (27 Nov, API 36, unlocked storage, current debug APK): select two photos →
  Create → Collage → **0 placeholder numbers, no unreadable-source message, empty crash buffer**.
  Save published `Collage-20261127-124146.jpg` (312,801 B), `…-124522.jpg` and `…-124554.jpg`
  (320,513 B each), all `is_pending=0`. Tapping **View** closed the collage and opened the published
  image in the system viewer (`com.google.android.apps.photos/.pager.HostPhotoPagerActivity`) via the
  documented fallback, with the app's own viewer used when the catalog id is already known.
- Emulator memory after three saves (debug build, SwiftShader): TOTAL PSS 192,665 KB. This is a
  smoke check, not a performance claim.
- **Not yet observed:** the in-app View path (catalog id known). It is implemented and unit-tested
  (`CatalogFindByUriTest`) but the only device available is a shared emulator: the parallel agent
  reinstalls the app there every few minutes, and with the host under load it hit
  `ANR in app.luma.gallery.debug … failed to complete startup` (`Load: 11.34`, memory pressure
  `some avg10=25.89`). Only the system-viewer fallback has been seen on a device. The fallback is the
  documented, always-correct branch; the in-app branch is the optimization.
- A device that had a newer build's database (version 10) refused the downgrade to this build's
  schema; the test emulator was reset with `pm clear` and re-seeded. That is a build-over-build
  artifact, not an app defect, and it is why the phone and emulator must run the same build when
  comparing behaviour.
- **Known failure in the shared tree, unrelated to this feature:** `:core:data` has one failing test,
  `PeopleIncrementalPublicationTest.movingOneFaceDoesNotRewriteAnUnrelatedIdentity` (parallel People
  lane). The two suites above are green.
- The device run of this build was interrupted (the phone disconnected after `install -r` succeeded),
  so the on-device collage/collection frame and memory numbers are still unmeasured.
