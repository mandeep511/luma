# Google Photos: Create (album, collage) and the editor, read against Gallery

**Date:** 27 November 2026
**Trigger:** owner asked for a Create feature (collection and collage first) at Google-Photos-or-better
UX, plus a less crowded, more useful image/video editor that scales across screen sizes.
**Method:** public product documentation read on 27 November 2026 ([G1]–[G3]); the Google Photos
APK in `C:\Projects\reverse-engineering\binaries\gphotos\base.apk` (74,003,509 bytes) decoded with
Apktool 2.12.1 and queried with `aapt2` from build-tools 37 ([G4]); previous APK teardown in this
repo ([P7], [P8]) for timing and layer behaviour; Gallery source for what already exists. Every
numeric timing below is labelled by source, never presented as measured on a device.

| ID | Source |
|---|---|
| **G1** | [Make & edit collages in Google Photos](https://support.google.com/photos/answer/12637115?hl=en&co=GENIE.Platform%3DAndroid), read 27 Nov 2026 |
| **G2** | [Edit your photos](https://support.google.com/photos/answer/6128850?hl=en&co=GENIE.Platform%3DAndroid), read 27 Nov 2026 |
| **G3** | [Edit your videos](https://support.google.com/photos/answer/10729480?hl=en&co=GENIE.Platform%3DAndroid), read 27 Nov 2026 |
| **G4** | `C:\Projects\reverse-engineering\binaries\gphotos\base.apk`, resource table and decoded layouts, read 27 Nov 2026 |
| **P7** | `docs/development/google-photos-teardown-2026-11-13.md` (7.56 classes) |
| **P8** | `docs/research/competitive/google-photos-latency-re-2026-11-26.md` (8.0 resources) |

### What the APK itself adds (resource evidence)

| Finding | Evidence | What Gallery takes |
|---|---|---|
| The selection action panel is a **bottom sheet with two detents**: peek **100 dp**, half-expand **189 dp**, full-screen expand | `dimen/photos_gridactionpanel_peek_height`, `half_expand_height`; `photos_gridactionpanel_impl_bottom_sheet.xml` (`fitToContents=false`, `peekHeight`), accessibility strings “Action list expanded to full screen” / “Actions available at bottom of screen” [G4] | we use a non-modal bottom card with a peek and one inline expansion, no scrim |
| The sheet's actions are a **horizontal carousel**, not equal-width buttons | `photos_gridactionpanel_carousel_row.xml` (`NestedCarouselRecyclerView`, 16 dp start/end padding) [G4] | `LumaToolRail` and the selection action rail scroll horizontally |
| The count is a **floating pill** 48 dp min high, 8 dp start, 8/16 dp padding, elevation 8 | `photos_gridactionpanel_impl_selection_count.xml`, `photos_gridactionpanel_selection_pill_*` [G4] | count lives in the sheet header, not repeated on the top bar |
| Create menu rows are **48 dp** with a 24 dp icon and one line of body text; the collage count is validated as “Select %1$d to %2$d photos” and videos are rejected | `photos_create_viewbinder_new_creation_item.xml`; `photos_create_mediabundle_validation_error_bounds`, `..._collage_validation_error_video_selected` [G4] | our Create cards state the 2–9 limit before the tap; the repository filters videos |
| Product words: **Album**, **Collage**, **New album** | `photos_create_mediabundle_create_new_album`, `..._create_new_mix`, `..._create_new_new_album` [G4] | same words; no invented “Smart album” |
| Collage editor: preview is constrained between a **72 dp top bar** and a bottom stack; template strip is **120 dp**, tool strip **120 dp**, exit bar **56 dp**; tool items are **96 dp min width**, icon **56 dp**, 12/18 dp vertical padding | `photos_collageeditor_ui_fragment.xml`, `photos_collageeditor_ui_tools_item_view.xml` [G4] | our tool rail uses natural widths and a bounded tray rather than squeezing; 56 dp targets |
| Collage edits include **zoom, pan, replace and reorder**, with custom actions for TalkBack; borders expose width, radius and colour | `photos_collageeditor_ui_a11y_*` / `..._accessibility_custom_action_*`; `..._border_width_tool`, `..._border_radius_tool`, `..._border_color_tool` [G4] | pinch/drag framing, tap-to-swap, gap/radius, real background swatches |
| Collage editor is a **dark theme overlay** | `CollageEditorActivity.onCreate`: `cgeq.b(this, R.style.ThemeOverlay_Photos_Next_Dark)` [G4] | Gallery keeps its pearl/Umber surfaces; we do not import a theme |

These are product facts and layout constraints, not copied assets. No Google drawable, string or
template thumbnail is used in Gallery.

---

## What Google Photos actually promises (documented)

### Create from a selection

- Select **up to 6 photos**, then **Create → Collage** ([G1]). A second entry point is the Create
  hub (`Create → Collage`), then choose an empty slot ([G1]). The selection path is the one the
  owner asked us to match.
- Collage templates group by theme, and the **number of photos is a first-class filter** in the
  template panel, with Add/Remove controls ([G1]).
- Borders expose exactly three decisions: **width, radius, colour** ([G1]).
- Inside the canvas: **tap a photo → Replace / Edit**; **hold + turn to rotate**; **pinch to zoom**;
  **hold + drag to reorder slots** ([G1]).
- Save writes a real image to the library; Share is a peer action. The product explicitly notes
  that slots themselves cannot be moved and borders cannot be dragged ([G1]) — a deliberate scope
  boundary, not a hidden capability.
- Collages are findable in Search ("Collages"), i.e. the result is a first-class library object,
  not a private editor document ([G1]).

### Photo editor

- Modes are a **scrollable action bar**: Markup, Filters, Crop, Adjust, Actions ([G2]).
- Crop bundles Straighten, Rotate, Perspective, Auto frame, Aspect ratio, Mirror ([G2]).
- Adjust includes HDR effect, Portrait light, Brightness, Contrast, Saturation, Warmth, and more
  ([G2]). The video editor names the full set: Brightness, Contrast, White point, Highlights,
  Shadows, Black point, Saturation, Warmth, Tint, Skin tone, Blue tone, **Vignette**, HDR effect
  ([G3]).
- Suggested edits are named **Enhance**, **Dynamic**, **AI Enhance**; the app says output may vary
  by device ([G2]).
- Compare is **press-and-hold the preview** ([G2]). Save has two honest outcomes: **Save** and
  **Save as copy** ([G2]).
- Undo is per tool, and Save-in-place keeps tools adjustable later ([G2]).

### Video editor

- The refreshed editor has a **streamlined layout** and tools on the **scrollable action bar**
  ([G3]) — the exact scaling problem the owner called out in our static bottom bar.
- Tools: Auto (Enhance / Stabilize), trim handles, **Export frame**, Crop/Rotate/Straighten/Mirror,
  Adjust, Filters/Effects with strength, Text, Audio/Mute, Speed, Music ([G3]).
- Speed is **1/4×, 1/2×, 2×, 4×**, optionally on a selected range ([G3]).
- Export frame is a first-class tool ([G3]); it does not require leaving the trim editor.

---

## What Gallery already owns (so we do not duplicate it)

| Capability | Existing owner | Decision |
|---|---|---|
| Albums / live collections, manual membership, undo token | `core/data` `CollectionsRepository`, `CatalogCollectionsRepository` | reuse; Create only adds the entry point and the naming flow |
| Album chooser + create-from-selection rows | `feature/folders` `OrganizeController` / `CollectionChooserSheet` | keep Folders as owner of its task; lift only the wording patterns, not the state |
| Selection ids, select-all inversion, day holds | `feature/all` `SelectionState` | reuse; never materialise ids on Main |
| Image adjustments, vignette, geometry, undo, export | `feature/editor` `EditorSession` / `RecipeCodec` / `EditorExporter` | extend; no parallel edit model |
| Video trim, mute, export, frame sampling | `feature/editor/video` | extend; no second video pipeline |

This is the parity answer: the new surfaces call the existing repositories and sessions. There is no
second album model, no second selection model, no second thumbnail decoder.

---

## The gaps the owner named

1. **Where the Create control lives.** Google puts it in the selection chrome, then a second small
   inline choice. Our selection chrome is a fixed bottom bar whose five equal actions crowd at
   360 dp and font scale 2.0.
2. **Collage depth.** Google's collage is good but its slot model is rigid: no slot movement, no
   border dragging. We can beat it where it matters to a phone user: **any 2–9 photos**, instant
   template changes, per-slot pinch/pan, tap-to-swap, and a real aspect/ratio choice.
3. **Editor crowding.** Our image editor stacks top bar + history row + mode switch + panel; video
   stacks top bar + preview + rail + scrolled list. At small widths, controls fight the photo.
4. **Editing usefulness.** Our Adjust is capable but hidden behind three modes and a segmented
   switch. There is no one-tap look, no measured "Auto", no still-frame export from video.

---

## The design we are building

### Dial (Gallery taste skill)

**VARIANCE 6 / MOTION 5 / DENSITY 6.** The photos and the collage are the loud thing. We take one
asymmetry — a bottom sheet whose **first card is Create**, with the destructive action parked at the
far end of a horizontal rail — and one deliberate wrong thing: the **inline Create tray opens
inside the same sheet**, not as a second modal. Everything else is quiet, 120–200 ms, transform and
opacity only.

Motion budget is 5, not 8: the sheet follows the finger, settles on `LumaSprings.carry`, and the
collage canvas uses direct manipulation. No perpetual animation, no confetti, no wallpaper motion.

### Selection sheet

- **Collapsed**: count sentence (`12 photos · one day`), a chevron to expand, and one horizontally
  scrollable action rail. Create leads in the accent container. Share, Add to album, Lock / Move out,
  Trash follow. On a 360 dp screen four actions are visible and the fifth is a half-visible promise
  that the rail scrolls; nothing is clipped into an unreadable equal-fifth.
- **Create tray**: opens inline above the rail, with two cards — **Album** ("Keep these together";
  one tap names it) and **Collage** ("2–9 photos, one image"). Each card states what it will do and
  the collage card states its limit before the tap, not in an error afterwards.
- **Expanded**: reveals the **album picker** in place (existing albums, counts, plus New album) and
  the selection scope. No scrim, so the user can still tap photos to add/remove while the sheet is
  open. This is the reason it is not `LumaBottomSheet`: the grid stays live.
- Destructive Trash stays last, separated by a hairline, and still asks once with the count named.

### Collage editor

- Top bar: close, title, undo/redo, Save copy. Save is the only primary.
- Canvas: one card; aspect is a real crop of the output, not a letterboxed preview.
- Tool rail (horizontal, scrollable): **Layout · Format · Border · Photos**.
  - Layout: templates for the actual count (2–9), drawn as slot diagrams, plus Shuffle.
  - Format: aspect (1:1, 4:5, 3:2, 16:9, 9:16), background swatches.
  - Border: gap and radius sliders, with a live preview.
  - Photos: filmstrip; tap a photo then a slot (or vice versa) to swap. Tap a slot to focus;
    pinch to zoom and drag to reposition; double-tap resets that slot.
- Save: renders at up to 4096 px long edge, bounded per-image decode, one output bitmap, pending
  MediaStore row, validate, publish. Failure deletes the pending row. Progress is coarse and named.

### Image editor

- One top bar: close, title, undo/redo, overflow (Compare, Reset all, Export copy), Done.
- A **horizontal tool rail** replaces the segmented switch: Frame, Look, Adjust, Markup. Each item is
  icon + word, 48 dp tall, no equal-width squeeze.
- **Look** is new and real: six named looks plus **Auto**, whose values are computed from the
  photo's own histogram on a background thread and previewed as actual filtered thumbnails. No
  neural claim, no fake "AI".
- The tool tray has a stable, bounded height and scrolls inside itself; the canvas never gets
  pushed off screen by a long adjust list.
- Compare is available in the overflow and by press-and-hold; Export copy remains one tap behind
  overflow instead of a permanent row competing with the canvas.

### Video editor

- One top bar; horizontal **Trim · Frame · Sound** rail.
- **Frame** is new and real: save the current playhead frame as a still in the library, using the
  same bounded MediaStore writer discipline. This is the most requested "I just want a photo from
  this video" task and Google already exposes it ([G3]).
- Trim keeps in/out, snap, suggestions, loop and mute; Sound is its own small panel. Export remains
  the explicit copy action with its measured keyframe truth.

---

## Evidence and honesty rules

- The collage export is **pixels**: each slot is decoded at its output size, drawn once, and the
  result is validated before publish. Nothing claims a resolution it did not write.
- The Auto look is **computed**, never inferred: mean luma, 10/90 percentiles and saturation of a
  64 px preview. If the photo is already balanced it says so and offers a neutral starting point.
- Google's numbers are not reused as ours. Our timings come from Gallery's motion tokens and are
  **unmeasured on device** until a benchmark run says otherwise.
- Selection actions never materialise an inverted select-all on the main thread; creation resolves
  against the pinned layout off Main, exactly as trash already does.

## Sources

- [G1] Google Photos Help, collages.
- [G2] Google Photos Help, photo editing.
- [G3] Google Photos Help, video editing.
- [P7]/[P8] previous Gallery teardowns, used only for already-recorded layer/timing behaviour.
