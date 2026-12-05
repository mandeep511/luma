# Google Photos create flow (collage and album) — reference trace

Reference evidence for Gallery's Create feature. Nothing here is product source: no Google
artwork, template thumbnails or code ships in this repository. The screen photographs and window
dumps used below stay outside git (`.re/`) because they contain Google's imagery and branding.

**Instrument.** Google Photos `7.8.0.697873850` (versionCode 49342124) installed on the API 36
emulator, 1080×2400 at 420 dpi, driven with `adb shell input` + `uiautomator dump`. Copy comes from
`en-res.txt` (`aapt2 dump resources` of `base.apk`); every quotation is marked:

- **[MEASURED]** — read off the running build (a dump or a screen).
- **[DOCUMENTED]** — a resource string or dimension in the APK.
- **[INFERRED]** — structure read from the resource table but not exercised.

Google templates and categories are fetched from their servers; the APK carries the shape grammar
(`grid_template_group.binarypb`) and the string table, not the template artwork. Gallery deliberately
does not copy that artwork — see "Where Gallery diverges" at the end.

---

## 1. The selection sheet (the entry point)

Selecting one item raises a rounded sheet over the grid, peeking at a header line
(`1 selected`) above the action row. It is a **vertical sheet**, not two bars: the header is the
grab affordance, and the sheet expands upward when a submenu opens. **[MEASURED]**

The action row adapts to the selection rather than showing a fixed set:

| Selection | Actions shown (left to right) | Notes |
| --- | --- | --- |
| 1 item | Create · Open · Share · Add to collection · Trash | `Open` exists only here **[MEASURED]** |
| 3 items | Create · Share · Add to collection · Move to Locked · Trash | `Open` disappears **[MEASURED]** |
| All 3 000 | Create · Share (disabled) · Add to collection · Move to Locked (disabled) · Trash | too large to share or lock **[MEASURED]** |

`Add to collection` is the longest label and wraps to two lines at 1080 px; the row keeps its
baseline and never clips. **[MEASURED]** The rail is horizontally scrollable in principle, but at
this width the five actions fit by wrapping, so the scroll is the fallback, not the default.

Tapping **Create** does not open a dialog. It toggles the Create action into a selected state
(filled container) and pushes an inline list up inside the same sheet: **[MEASURED]**

```
Collection        Photos stay where they are
Collage           Turn 2-9 photos into one image
```

The supporting line is the validation message, in place, before the tap:

| State | Collage supporting line |
| --- | --- |
| 0–1 photos | `Choose 2-9 photos for a collage` (row disabled) **[MEASURED]** |
| 2–9 photos | `Turn 2-9 photos into one image` **[MEASURED]** |
| select-all | `Select photos individually` (row disabled) **[MEASURED]** |

Resource copy that backs the same matrix **[DOCUMENTED]**:

- `photos_create_mediabundle_validation_error_bounds` — "Please select %1$d to %2$d items."
- `photos_create_mediabundle_validation_error_avtype_static_images_only` — "Please select %1$d to %2$d photos."
- `photos_create_mediabundle_collage_validation_error_video_selected` — "Collages can't contain videos. Select %1$d to %2$d photos."
- `photos_create_mediabundle_collage_validation_error_animation_selected` — "Collages can't contain animations. Select %1$d to %2$d photos."
- `photos_create_mediabundle_validation_error_add_to_album` — "Select at most %1$d items."
- `photos_create_error_collage_creation` — "Can't create a collage. Try again soon."

So the cap is enforced **at the menu**: a mixed photo+video selection is refused there, with the
repair named. The editor never opens on an impossible set.

---

## 2. The collage editor

Top bar: close, `Collage` title in the display serif, `N photos` subtitle, Undo, Redo, and a filled
`Save` pill. No overflow menu. **[MEASURED]**

Canvas: the collage sits in a white card with generous outer margin, the sheet below. The editor
uses the same two-surface grammar as the selection sheet: **work above, tools below**. **[MEASURED]**

Four tools, as a tab rail with icon-over-label and a filled container on the active one:
**Layout · Format · Border · Photos**. The sheet height follows the active tool, so Border (two
sliders) is shorter than Photos (button + hint + tray). **[MEASURED]**

### Layout

A horizontally scrolling strip of style tiles, each a true preview of the current photos in that
geometry, a name under it, and a bronze ring on the chosen one. For 3 photos the strip is
**Grid · Mosaic · Hero · Rows · Columns · Split · Rhythm · Banner · Ladder** (nine). **[MEASURED]**

### Format

Aspect chips (`1:1`, `4:5`, `3:2`, `16:9`, `9:16`) with a check on the selected one, then a
**Background** row of colour dots (white, off-white, tan, dark grey, black, brown in this build).
The chosen dot carries a bronze ring. **[MEASURED]**

### Border

Two sliders, label on the left, the live value right-aligned in a fixed slot (`8 dp`, `12 dp`):
**Gap** and **Corner radius**. **[MEASURED]** Border is a grid-template affordance; non-grid
templates show `To edit borders, use a grid template` **[DOCUMENTED]**. Slots cannot be added to or
removed from a template that doesn't support it:
`Can't add more photo spaces to this template`, `Can't remove photo spaces from this template`
**[DOCUMENTED]**.

### Photos

`+ Add photos` (an outlined pill), one sentence of gesture help, then the current photos as
numbered thumbnails. **[MEASURED]** The help line is the whole interaction model:

> Hold a photo on the canvas to move it. Or tap a slot, then a photo here. **[MEASURED]**

First-run coaching states the same three gestures **[DOCUMENTED]**:

- `Long press and drag a photo to change its position`
- `Pinch a photo to zoom in or out`
- `Tap a photo to edit or swap it out`

### Add photos

`Add photos` opens an in-editor picker: the grid, dates, selection circles, a `Use photos` pill
floating over the list. Adding one photo reflows the canvas (3 columns → 2×2), updates the subtitle
to `4 photos`, renumbers the slots and appends to the tray. **[MEASURED]** Adding a photo that is
already in the collage is a silent no-op — the set is deduplicated. **[MEASURED]** The cap is 9
**[DOCUMENTED/MEASURED]**.

---

## 3. The per-photo framing context

Tapping a slot replaces the tool rail with a framing panel; the canvas does not move. **[MEASURED]**

```
Photo 1 of 3                              0°   ×
Align   Straighten   90°   Reset   Replace
Zoom                                     1.0×
[ slider ]
Drag to move · hold to move to another slot · twist to straighten
```

- **Align** centres, **Straighten** snaps to the nearest right angle, **90°** rotates a quarter
  turn, **Reset** is disabled until something changed, **Replace** opens a picker titled
  `Replace photo` **[DOCUMENTED]**.
- The angle readout is a live, fixed-width value (`0°`).
- Zoom is a real slider (`1.0×`), and the same operation is a pinch.
- The selected slot gets a 2 dp accent border; the rest stay quiet. **[MEASURED]**

Accessibility exposes the same grammar as named actions, not as a gesture description
**[DOCUMENTED]**:

- `Zoom in`, `Zoom out`
- `Pan image left/right/up/down`
- `Rotate clockwise`, `Rotate anticlockwise`
- slot labels: `Filled photo space %1$d of %2$d`, `Empty photo space %1$d of %2$d`
- slot state: `Style %1$d` for template tiles

---

## 4. Save, exits and failures

Save keeps the editor open and reports in place:

> Saved Collage-20261204-160339.jpg to Pictures/Gallery — **View** — **Dismiss** **[MEASURED]**

Exit with unsaved changes asks once, and the body names the consequence without threatening the
photos: **[MEASURED]**

> **Discard this collage?**
> The arrangements and framings you chose won't be saved. The photos are untouched.
> [Keep editing] [Discard]

Other states the resources cover **[DOCUMENTED]**:

| Situation | Copy |
| --- | --- |
| Save with an empty space | `Please fill all photo spaces to save your collage` |
| Share with an empty space | `Please fill all photo spaces to share your collage` |
| Template list partly fails | `Not all collage layouts are available. To see more, check your Internet connection and try again.` |
| No connection at all | `Check your Internet connection and try again. You can only create collages using photos already stored on your device while you're offline.` |
| Creation from the menu while offline | `You need an Internet connection to create a collage` |
| Generic failure | `Something went wrong. Please try again later.` + `Retry` / `Try again` |
| Out of storage | `Not enough storage to create a collage` |
| Text tool | `Editing text in collages isn't supported yet` |
| Re-editing a saved collage | `Revert to original?` — `Re-editing this image is not supported…` |

The offline copy is the important one: in this build, **Google's collage templates come from the
server**, so collage creation is refused offline. That is a product weakness, not a pattern to copy.

---

## 5. What Gallery does with this

Feature parity is already complete; the differences are deliberate.

| Concern | Google Photos **[MEASURED/DOCUMENTED]** | Gallery |
| --- | --- | --- |
| Entry | Selection sheet → Create → inline list | Same grammar: `SelectionSheet` toggles an inline `CreateTray`; the Create action carries the selected state |
| Sheet sizing | Content-driven peeks/expands | Content-driven: 196 dp peek, content height capped at min(72 %, 580 dp) |
| Collage cap | 2–9, enforced in the menu | 2–9 `MIN/MAX_PHOTOS`, enforced in the menu and again in the view model |
| Select-all | `Select photos individually` | Same sentence, same disabled row |
| Mixed photo+video | Menu refuses: "Collages can't contain videos…" | Videos are dropped with a sentence, and the editor opens if ≥2 photos remain; if not, it now offers "Choose photos" to repair in place instead of a dead end |
| Templates | Server-fed styles + categories + artist series; offline refused | 11 generated shape families (adds Strip and Triptych to Google's 9), all offline, with a dedupe so no two tiles show the same arrangement |
| Style tiles | True previews of the photos | True previews drawn from the already-decoded bitmaps; same slot math as the export |
| Border | Gap + radius sliders, grid templates only | Same two sliders, applied to every family (all families are grids) |
| Framing | Align, Straighten, 90°, Reset, Replace, Zoom + gestures | Same verbs + Remove; TalkBack gains pan and zoom actions (Google's set) so the gestures are not the only road |
| Reorder | Long-press drag + tap-slot-then-photo | Same, plus **Shuffle order** |
| Save | Snackbar + View | Snackbar + View (opens the exported item) |
| Save failure | Retry | Snackbar with **Try again**, session intact |
| Exit | Discard dialog naming the consequence | Same copy, same two buttons |
| Draft | Restores a draft after the editor is reopened | `CollageDraft` survives process death; a restored draft still asks before discarding |
| Export | 4096 px long edge | 4096 px long edge, opaque, background-priority thread |
| Collection (album) | Create album + Add to album exist as separate actions | `Collection` row ("Photos stay where they are") and `Add to collection` in the same rail |

Two Gallery-only bets, both visible in the flow:

1. **Offline is a feature.** No style or category requires a network, so the collage is never
   refused because a server didn't answer.
2. **The menu never opens a dead end.** Selection problems are explained where the selection is
   (supporting line), and when a failure does happen the recovery verb is in the failure panel.

### Evidence kept out of git

The screen photographs and `uiautomator` dumps live in `app/.re/gphotos-flow/` (ignored). They are
reference only; do not commit Google's imagery, template thumbnails or branding.
