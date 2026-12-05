# Editor (`:feature:editor`)

## What it does
Non-destructive editor with Frame (crop, ratios, straighten, rotate/flip, Suggest frame, wallpaper
safe regions), **Look** (a measured Auto plus seven fixed looks, each previewed with the real
filtered pixels), Adjust (light/colour/detail with the classic six tonal controls — Exposure,
Contrast, Highlights, Shadows, Whites, Blacks — plus warmth/tint/saturation/vibrance/sharpness/
vignette, AGSL preview) and Markup (pen, highlight, arrow, text, solid/pixelate/blur redaction).
**Copy edits / Paste edits** carry those values between photos as one undo step. Done saves a
recipe; Export copy writes new full-resolution pixels.

The top bar is one row: close, mode title, undo, redo, overflow (Export copy / Compare / Reset all)
and Done. The modes are a horizontally scrolling `LumaToolRail`; the active tool's controls scroll
inside a bounded tray, so a long Adjust list can no longer push the canvas off screen.

Video trim editor (separate route): real in/out points with frame-step preview, mute, a measured
motion-based "Suggest a moment", **save the current frame as a photo**, **lossless quarter-turn
orientation**, undo/redo, and an honest stream-copy export (MP4/WebM, progress, cancel, validation).
There is no saved video recipe on the original yet; the source is never modified.
The video tools are a horizontal Trim / Frame / Orient / Sound rail. The primary
video action is **Save copy**; the preview takes at least two thirds of the phone above a bounded
control tray (the active tool viewport is capped at 30% / 240 dp).

The strip is the instrument. The **picture** carries the playhead and clip duration in a 4 Hz chip
at its bottom centre (`0:12.4 / 0:30`), as Google Photos' video editor does; the line above the
strip states only what the copy keeps (`0:02.7 selected`, bronze once trimmed). The stage is the
`mediaStage` semantic role — a warm near-black in both themes — because video is emissive and a
dark stage removes letterbox seams. The light sheet keeps Gallery's identity; the picture is the
only light source. Save copy lives in the strip header, in the lower half and within thumb reach,
and enables only when there is an unsaved edit. The top bar is close / title / undo / redo.
The tool tray is deliberately shallow: Trim shows one inline Start/End chip row, one Reset/loop
row and one compact suggestion row, so the picture keeps at least two thirds of the phone.

Handle targeting is decided from the **touch-down** x, not Compose's post-slop drag-start position
(`VideoTimeline.downX`): a quick drag that begins on a handle is a trim, never a scrub. This was
found by using the editor, and it is the difference between a handle that works and one that feels
unreliable. On the 4 GB benchmark emulator (`emulator-5554`, API 36) the 3 s fixture opened with
the dark stage, time chip, strip, 48 dp targets, centred tool rail and compact suggestion row; a
drag from the in handle produced `Start 0:00.2`, `0:02.7 selected`, the Trim badge and an enabled
Save copy. The export sheet then completed a real 24,772-byte copy. Screenshots:
`.re/gallery-checks/gallery-video-editor-dark-stage.png`, `gphotos-7.8-video-editor.png`. Gesture
smoothness and large text are still unmeasured.
The rail is an 84 dp, 20 dp-rounded filmstrip with 16 dp handle bars inside 48 dp touch targets,
a 3 dp playhead with a top marker, and a 2 dp keep-range border. Dragging a handle seeks the edge
it controls. Release snaps only the moved edges to the measured frame grid and commits one undo
step. A measured suggestion is drawn where it applies — a 3 dp bronze band across its range and a
tappable 4 dp marker at its start — so the suggestion is visible in the timeline, not only in a
row. Tapping the picture plays or pauses. The tool rail carries a dot on Trim when the clip is
trimmed, Orient when rotated and Sound when muted; the selected tool is scrolled to the centre.
These are adapted from the supplied Google Photos 8.1 video editor
(`ScrubberViewController`, `ScrubberDotView`, `TabContainerView`); see
[the evidence table](../research/editor-interactions.md).

### Interaction and recovery

- Photo Look and Adjust expose **Compare / Show edits** beside the image. Applying an edit, changing
  tools or using history returns to the edited preview. Landscape keeps actions and tool navigation
  pinned while the current controls scroll; switching tools starts their controls at the top.
- Trim uses compact Start/End controls and one playback control on the preview. Typed times retain
  milliseconds (including nominal 33 ms nudges); changing one endpoint clamps against the other.
  Dragging a handle previews its edge, interruption rolls back, and Reset trim keeps sound/orientation.
- Export success retains the written URI and a **View copy / Open copy** action. No-handler/access
  failures explain that the saved copy remains in the library. Completing while a cancellation
  confirmation is open preserves the receipt. A saved video can be left without a discard prompt;
  changing it again restores the unsaved state and recovery draft. Leaving an edited clip asks
  **Exit video editor?** — "You have unsaved changes. Exiting the editor will discard these
  changes." — with **Stay in editor** / **Discard and exit**. A failed open offers **Try again**
  (re-runs the measured open path) and **Close**, not a dead end.
- Both editors use `EditorDraftWriter`: commits coalesce off the gesture path, carry session identity,
  and serialize with removal. Exit waits for in-flight writes; storage failures keep exit retryable.
  File replacement/removal errors propagate instead of reporting a successful discarded draft.
- Look rendering and analysis run on the worker dispatcher. Each thumbnail is bounded to a 120 px
  longest edge without upscaling; results from a replaced photo are not published.
- Exceptions and export flows ending without a terminal event become retryable failures. Messages
  are collected from a stable effect so acknowledging a message cannot cancel its own snackbar.

Reference evidence and capability limits: [editor interaction study](../research/editor-interactions.md).
This pass is code-first; emulator visual/layout/motion acceptance is deliberately deferred.

Spec: `docs/spec.md` "Crop studio"; motion: `docs/design/motion.md`; layout: `docs/design/adaptive-layouts.md` "Editor".

## Entry points
| What | Where |
|---|---|
| `EditorRoute(mediaId)`, `EditorScreen(mediaId, onDone)` | `EditorNavigation.kt` |
| `VideoEditorRoute(mediaId)`, `VideoEditorScreen(mediaId, onDone)` | `VideoEditorNavigation.kt` |
| `ExportService` (shared contract, implemented here) | `export/LumaExportService.kt` |
| `EditorExport` (internal recipe incl. markup) | `export/EditorExporter.kt` |
| `FrameSubjectSource` (detected boxes for Suggest frame) | `data/FrameSuggestions.kt` |
| `VideoEditorSource` / `VideoExporter` / `VideoMomentAnalyzer` | `video/VideoData.kt`, `video/VideoExport.kt` |
| Wiring | [`feature/editor/WIRING.md`](../../feature/editor/WIRING.md) |

## How it works
```
EditorViewModel ── open ──> EditorSource (info + screen-size preview)
      │                     EditRepository (active core recipe) + EditorDraftStore (draft, markup sidecar)
      ▼
EditorSession  (live float states, read in draw)  ── commit ──> EditHistory ──> draft (250 ms, off main)
      │
CropCanvas draw: base bitmap ─AdjustRenderer(AGSL|CPU)─> markup overlay ─> scrim/frame/grid
Done: internal recipe ─CoreRecipeMapping─> EditRepository.save ; markup -> sidecar
Export: EditorExporter ─TileSource tiles─> ExportRenderer (same math) ─> MediaStore pending → validate → publish
```
- `recipe/`: internal `EditRecipe` (geometry, adjustments, markup), `EditNode`/`MarkupNode`, `CropMath`, `Affine`, `EditHistory`, `AspectChoice`, `CoreRecipeMapping`.
- Coordinates: crop is normalized **base** space (after quarter turns + flip); markup is normalized **oriented source** space (`recipe/Markup.kt` KDoc). Preview and export both use `CropMath.orientedToOutput`.
- Pipeline order: orient → pixel redactions (pixelate/blur patches) → rotate/flip/straighten/crop → adjust → markup + solid redaction.
- Export fails if a pixel redaction intersects the source but its source region cannot be decoded; it never silently omits the requested edit. Redactions wholly outside the source are no-ops. Each built patch is owned immediately and recycled on later failure or cancellation.
- Undo: every commit pushes an immutable `EditStep` (recipe + ratio lock). Gestures commit once at the end.
- **Look (`look/`)**: `EditLooks` defines Original, Warm, Clear, Film, Fade, Mono, Noir and Vivid as
  ordinary `Adjustments`, so they persist through the same recipe and export path as manual edits.
  `EditLooks.auto(stats)` is **measured**, not inferred: a 64 px sample gives mean luma, the 10/90
  percentiles and mean saturation, and bounded exposure/contrast/shadow/highlight/vibrance values
  follow. `EditorViewModel.prepareLooks` renders one real 120 px filtered thumbnail per look off
  Main using `renderAdjusted`; a tile cannot promise a colour the file will not contain. A balanced
  photo says so (“Already balanced…”) instead of inventing a change.
- **One-row chrome:** `EditorTopBar` replaced the title row plus the history strip. The overflow
  sheet keeps Export copy, Compare and Reset all without competing with the canvas; press-and-hold
  compare still works in Look and Adjust.
- **Whites and Blacks** complete the six-control tonal set. `AdjustMath` adds two narrow opposite
  masks to the existing tonal stage: `wMask = smoothstep(0.6, 1, L)` (the top end only) and
  `bMask = 1 - smoothstep(0, 0.22, L)` (the toe only, so a true black can be lifted or crushed —
  Shadows' mask pins black, which is why this is a real control and not a second name for one).
  `AdjustShader` mirrors it line for line; the free `p2.zw` uniform slots carry them, so no new
  uniform and no extra per-frame cost. `AdjustMathTest` pins both behaviours.
- **Copy edits / Paste edits.** The overflow menu copies the live `Adjustments` (which include the
  current Look) into an app-scope `EditClipboard`; pasting applies them through
  `EditorSession.applyAdjustments`, the same one-undo-step path a Look uses. Crop, straighten and
  markup deliberately stay with the photo they were drawn on — pasting a crop across a set is how a
  batch edit ruins photos. A neutral photo copies nothing (the row explains why), and the paste row
  names the source photo. `EditClipboardTest` and `EditorScreenTest` cover the session and the menu.

### Video trim (`video/`)
```
VideoEditorViewModel ── open ──> VideoEditorSource (MediaStore metadata, measured fps/audio)
      │                          + VideoEditorDraftStore (in/out + mute, process death)
      ▼
VideoEditSession (immutable VideoEdit + bounded history) ──> VideoPlayerController (one ExoPlayer)
      │                                                       range enforced in the frame loop
      ├── Suggest a moment: MediaStoreVideoMomentAnalyzer samples ≤24 real frames
      └── Export: PlatformVideoExporter ── probe keyframe/container ──> MediaExtractor →
          MediaMuxer into a pending MediaStore row → validate → publish
```
- **Preview:** one ExoPlayer; the clip is loaded once and the trim range is enforced by
  `updatePosition` (loop or pause at the out point), not by rebuilding a clipping configuration.
  Handle drags therefore never restart the decoder. The playhead is snapshot state read only in the
  timeline's draw; the elapsed text samples it at 4 Hz.
- **Preview geometry:** the stage is whatever the layout gives it (a wide box above the controls on a
  phone, a tall one beside the panel on a tablet). The clip is **letterboxed at its own aspect
  ratio** inside it (`VideoPreviewMath.fitRect`, measured once per layout by `Modifier.mediaFit`),
  never stretched to fill the box. `VideoSourceInfo` reports display dimensions (rotation already
  applied); the poster and the first frame use the same rect, so the hand-off has nothing to jump
  between. An unmeasured clip fills the stage instead of collapsing, and the play/pause/time chrome
  lives inside the media rect.
- **Trim state:** `VideoEdit` is immutable; `withStart`/`withEnd` clamp to `0..duration` and keep at
  least 200 ms (or the whole short clip). A handle drag previews without history, snaps to the
  measured nominal frame step on release, and commits one undo step. Mute, reset, suggestion and
  typed times are immediate steps. `VideoEditHistory` is bounded to 50 steps.
- **Orient (Orient tool):** one quarter turn at a time, 0/90/180/270, committed as one history step
  and persisted in the draft. It is a **container orientation hint**, not a pixel operation: the
  stream copy keeps the source resolution and quality, and `MediaMuxer.setOrientationHint` writes
  `source rotation + delta` (the same mechanism a phone camera uses). The preview rotates the media
  content inside an already-swapped display rect (`VideoPreviewMath.displayWidth/Height` plus
  `Modifier.mediaRotation`), so a portrait clip turned 90° is previewed as landscape while the
  transport controls stay upright. Saving a still frame applies the same delta. The filmstrip stays
  in source orientation — it is a time reference, not the output. Crop and filters are *not* offered:
  they need a real decode→render→encode pipeline, which this tool deliberately does not pretend to
  be. `mp4-rotation.mjs` reads the written matrix from the file for verification.

**Export runaway (found 4 Dec while verifying rotate, fixed).** The copy loop had a severe,
**pre-existing** defect: `TrackReader.advance()` read a sample but never called
`MediaExtractor.advance()`, so it returned the same frame forever and the mux loop wrote it without
bound. A 3-second clip produced a **3.17 GB** pending file before the process was force-stopped and
the file deleted. `advance()` now moves past the sample it returns, and the loop carries two
independent guards: the source timeline must strictly increase, and total sample bytes may not exceed
`VideoExportMath.maxOutputBytes` (3× the bitrate estimate with a 32 MiB floor; 1 GiB when unmeasured).
`VideoExportMathTest` covers the ceiling. **End-to-end proof (4 Dec, fresh-boot `emulator-5554`,
fixed benchmark build):** rotating the 3-second clip 90° and saving produced
`/sdcard/Movies/Gallery/seedscrub-trim.mp4` at **24,772 bytes** (source 23,503) with duration 3,000 ms
— no runaway — and `node tools/measure/mp4-rotation.mjs` printed:

```
seedscrub-trim.mp4: rotation=90° track=1
luma-editor-test.mp4 (source): rotation=0° track=1
```

The earlier "export sheet ANR" was the memory-starved instance (144 MB free); a fresh boot opened the
sheet and completed the copy without one.
- **Accessibility:** the rail accepts drag/tap; the In/Out rows open a typed-time dialog with ±1
  measured frame steps. That is the non-gesture path, and it is also the precise path. The rail
  exposes a static description plus the suggested-moment state when one exists; the playhead and
  selection readouts are live text outside the gesture surface. The picture exposes a "Play/Pause"
  semantics action alongside the visible transport button.
- **Suggest a moment:** a deterministic measurement, not a model. It samples up to 24 frames with
  `MediaMetadataRetriever` at 64×36, computes mean absolute luma change between neighbours, and
  proposes the strongest sustained window (quarter-clip, 2.5–12 s). It returns "No clear moment"
  below a motion floor or when the best window is not clearly above the clip median. The UI says
  "measured from N frames" and never calls it AI.
- **Save a frame (`video/VideoFrameExport.kt`):** the Frame tool asks `MediaMetadataRetriever` for
  the exact frame at the playhead (`OPTION_CLOSEST`, with a sync-frame fallback), caps it at 4096 px,
  and writes one validated `IS_PENDING` JPEG through
  `core/data/export/MediaStoreImageSink` into `Pictures/Gallery`. The button names the exact time it
  will save. Success becomes a receipt — "Photo created", the real file name, the saved size,
  **View photo** and **Done** — instead of a toast that can disappear before the result is checked.
  Failure stays in the Frame tool with a checkable error and "Try saving again". No clip is modified
  and no second video pipeline exists.
- **Tools:** `VideoTool.Trim / Frame / Orient / Sound` on a horizontal rail. Trim keeps the summary,
  precise endpoints and the measured suggestion; Sound is one mute decision; Frame is the still
  export. The same mute decision is one tap on the picture: a quiet speaker glyph when there is
  sound, a tappable "Muted" chip when there is not. Silent clips show no quick control and the Sound
  tab explains why its switch is disabled. Undo/redo moved to the single top bar.
- **Export:** `MediaExtractor` stream-copies the selected video track and, unless muted, the audio
  track into `MediaMuxer`. There is no re-encode, so the cut starts at the nearest sync sample; the
  export sheet probes and shows the real keyframe shift, container (MP4/WebM by codec), whether
  sound is included, an estimated size and the free space on the destination volume. If the
  estimate exceeds the free space, the sheet names both numbers and how much to free; the save stays
  possible because a bitrate estimate is conservative. Samples are written interleaved by
  presentation time. The muxer writes through a pending MediaStore file descriptor; the row is
  validated by re-opening it, then published. Cancel/failure deletes the row. Progress is coarse
  (≤4 Hz) and the sheet asks the person to keep Gallery open; the screen is kept awake while the
  export runs. If a committed edit invalidates a plan while the sheet is open, the sheet re-plans.
- **Process/background:** the export runs in `viewModelScope` with IO work on `Dispatchers.IO`, so
  it continues while the app is backgrounded and the process lives. A process death leaves a
  pending row; `cleanupStalePending()` deletes this app's pending video rows older than an hour on
  the next open. A completed export is never reported before validation; a killed export is not
  reported as success.

## Decisions & why
| Choice | Why | Rejected |
|---|---|---|
| Markup in a file sidecar keyed by the core recipe's signature | `core.model.EditNode` has no markup nodes; dropping markup on Done would lose work | Encoding markup as `EditNode.Unsupported` (makes the recipe read-only) |
| Markup-only edit saves a `Crop(Full)` anchor node | An empty core recipe means "revert" | Separate "markup active" flag in core |
| Markup attached to oriented source pixels | Stays on the same content through crop/rotate/flip | Output-space markup (moves when re-cropped) |
| Pixel redactions as small resolution-independent patches applied before adjust | Preview == export, no detail survives, adjustments stay uniform | Blur/pixelate in output space after adjust (different in preview vs export) |
| Solid redaction drawn after adjust | Stays solid black under exposure/vignette | Treat like pixel redactions |
| Tiled export (1024px tiles, region decode at coarsest sample) | Bounded memory for 200 MP sources | Full decode then transform |
| Ultra HDR: transform gain map with the same matrices, clear it under markup; flatten otherwise | Keeps HDR for crops; no leak under redactions | Always flatten |
| Draft format with a shared markup node table | Size grows with markup, not markup × undo steps | Serialize `EditHistory` directly |
| Video export is stream copy (no re-encode) | Fast, lossless, bounded memory, and honest about keyframe-aligned cuts; Media3 Transformer would add a transcode path and a new dependency | Pretending a frame-exact cut without re-encoding |
| Video preview uses one ExoPlayer with a manual range loop | Handle drags never reload/reset the decoder; one codec total | Rebuilding a `ClippingConfiguration` on every trim change |
| Video preview letterboxes at the clip's aspect | A fixed-ratio stage stretched portrait clips sideways (reported). Fit + centred matte is the only honest geometry for arbitrary clips | `fillMaxSize` on the surface, or a cover-crop that hides part of the frame while trimming |
| Motion suggestion is a measured frame-difference window | Useful without a video model, and never fabricated; returns "No clear moment" | Calling a heuristic "AI" or inventing a highlight |
| Video primary action is Export copy, not Done | `core.model.EditRecipe` has no video trim node; a Done that no viewer honours would be fake | Saving a private trim recipe that the rest of the app ignores |
| Pending row + validation before publish | A successful UI state means a real, re-openable file; cancel leaves no orphan | Reporting Done when the muxer returned |

## Performance contracts
- Drag/pinch/straighten/slider/markup moves write snapshot floats or plain fields; only draw lambdas read them. Nothing recomposes per frame (`EditorSession` KDoc).
- No allocation in draw or gesture move callbacks: `CanvasScratch`, `MarkupRenderer` caches (built at commit), `LiveMarkup` buffer grows geometrically.
- Size readout: ≤ 4 Hz, tabular figures, alpha via `graphicsLayer`.
- Off main: decode, draft/sidecar JSON, redaction composite (`Dispatchers.Default`), suggestions, export (IO + Default), CPU adjust fallback.
- Video: metadata/filmstrip/moment sampling/export all run on IO; one ExoPlayer; eight 160×90 filmstrip
  frames; a 1–32 MB per-track copy buffer sized from `KEY_MAX_INPUT_SIZE`; the playhead is read in
  draw and text is sampled at 4 Hz; a handle drag writes only snapshot values and the timeline's
  draw lambda.
- Chrome recomposes only on commit-level state: mode, ratio lock, history flags, markup list, sheets.

## Layout under load (3 Dec 2026)

- The phone tool viewport follows the stage: `(maxHeight * 0.33).coerceIn(220.dp, 300.dp)`. The Frame
  tool's ratio row, straighten ruler and action row fit without a half-cut row on a normal phone;
  small screens cap lower rather than starving the photo.
- The Frame action row (Rotate, Flip, Grid, Reset, Suggest frame) scrolls horizontally with natural
  widths, so "Suggest frame" keeps its whole label instead of being squeezed off a narrow edge. The
  ratio row already scrolled the same way.
- Video trim puts the precise **In/Out** rows first, then Play selection, the summary and the optional
  moment suggestion. The Out row is visible in the first viewport instead of sitting below a playback
  button.
- **320 dp:** below 360 dp the top bar drops its duplicate mode title (the rail directly below names
  the mode), so "Frame" is no longer truncated to "F…" between four icon buttons and Done. The ratio
  and action rows scroll horizontally; the straighten ruler and secondary actions sit inside the
  scrollable tool viewport rather than being clipped unreachably. Verified at a 960×1706 / 480 dpi
  override (320 dp) with the display reset afterwards.
- Verified on `emulator-5554` with a real JPEG (Frame panel fully visible, action row scrolls) and a
  real 3 s MP4 (filmstrip loads, In/Out 0:00.0/0:03.0 and Play visible); `:feature:editor` **199
  tests, 0 failures** after the six-control tonal set and Copy/Paste edits. Emulator evidence, not a
  Pixel claim.
- **Debug vs shipping cold start (4 Dec).** On the memory-starved emulator (≈130 MB free, ~1 GB
  swap) the **debug** build wedged the main thread for >5 s when the editor route gained focus
  (`ANR ... Waited 5005ms for FocusEvent`), reproducibly, while the **release/benchmark** build on
  the same emulator opened the same photos and switched Frame → Adjust → slider without an ANR.
  Debug Compose + JIT on a swapped-out emulator is not a shipping number; it is recorded here so the
  debug stall is not mistaken for a release regression. The release build is what the harness and
  the Pixel run use.

### Editor bucket in the create harness

`tools/measure/create-perf.mjs` measures four journeys now: the collage select/open/edit/save, a
direct route open, **the editor** (open a real photo → Adjust panel → drag Exposure → discard) and the
collection write. The editor journey skips itself honestly when the profile only has synthetic
fixtures (`luma-synthetic:` has no file to edit). Its discard confirmation is a Dialog window, so the
harness taps that one control through UiAutomator (`tapWindowText`), not the activity's semantics
tree. `--seed 0` now launches the app once instead of the clear-then-seed double launch, and the
app-window wait is 60 s for a cold device. After the drag it reads the slider readout and warns if the
value is still `0`, so a swallowed gesture cannot masquerade as an empty, "fast" bucket.

On a **real library** (`--seed 0`) the collection journey is **skipped by default**: "select all"
would mean the owner's entire 20k+ catalog, so it needs the explicit `--write-collection` flag. The
synthetic profile still measures the 3,000-member write, and the data-layer test proves it.

**Measured on Pixel 9 (`51031VDAQ0008S`, API 37, benchmark build, 22,065 real items, seed 0)** —
the hardware baseline this objective was waiting for. Same harness, same journeys:

| Journey | Wall ms | Frames | Janky | p50 ms | p90 ms | p95 ms | p99 ms | PSS KB |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Collage open (9 photos, includes the driven selection) | 68,662 | 205 | 2.93 % | 8 | 11 | 17 | 40 | 194,778 |
| Collage route open (8 photos, no selection) | 6,675 | 15 | 6.67 % | 8 | 19 | 24 | 24 | 191,933 |
| Collage edit (pan/format/style) | - | 29 | 10.34 % | 6 | 25 | 34 | 36 | 190,185 |
| Collage save (export + publish) | 7,748 | 20 | 5 % | 5 | 9 | 19 | 19 | 233,932 |
| Editor open (real photo) | 8,014 | 10 | 10 % | 10 | 53 | 53 | 53 | 238,291 |
| Editor Adjust panel | - | 8 | 12.5 % | 10 | 28 | 28 | 28 | 246,044 |
| Editor slider drag | - | 15 | 6.67 % | 10 | 23 | 36 | 36 | 248,752 |

On hardware the app's own work is **p50 5–10 ms, p99 19–53 ms** with 3–12.5 % janky frames. The
9-photo open bucket is 205 frames because it contains the harness's long press, eight selection taps
and the sheet animation; the route-open bucket (15 frames, p99 24 ms) is the screen's own cost. The
collection write was skipped (see the real-library rule); collage and editor buckets are complete.
This is `dumpsys gfxinfo`, not macrobenchmark FrameTimingMetric, and wall time includes 250 ms
polling.

The earlier emulator run of the same journeys (software rasteriser, ~130-180 MB free) is kept for
comparison; it is a baseline, not a smoothness claim:

| Journey | Wall ms | Frames | Janky | p50 ms | p99 ms | PSS KB |
| --- | --- | --- | --- | --- | --- | --- |
| Editor open (real photo) | 7,434 | 9 | 100 % | 150 | 200 | 86,817 |
| Editor Adjust panel | - | 4 | 100 % | 300 | 300 | 85,453 |
| Editor slider drag | - | 0 | 0 % | 4,950 | 4,950 | 83,765 |
| Collection write (54, pre-skip rule) | 46,382 | 142 | 88 % | 93 | 700 | 89,249 |

These are emulator numbers on a software rasteriser with only ~130–180 MB free and are **not a
smoothness claim**; wall time includes 250 ms automation polling. The drag bucket recorded 0 frames in
that run — the gesture ran, but no draw landed inside the gfx window, which is exactly why the value
check exists. The separate on-device run below proves the drag's draw path (Whites 0 → +48 with the
preview visibly brightening). A second harness attempt hit an app-launch ANR on the same starved
emulator, so the new value assertion has not itself been exercised yet. The collection row in that
table was measured before the real-library skip rule was added; it is the emulator's own 54-item
collection, not owner data.

### Whites and Copy/Paste verified on device (4 Dec)

- **Whites:** on a real 3,276×4,096 collage, selecting the Whites chip and dragging its slider moved
  the live readout **0 → +48**; the preview's highlights visibly brightened while the black region
  stayed black (`Adjust` gained its changed dot, `Reset` enabled). Screens:
  `.re/gallery-checks/whites-before-final.png`, `whites-after-final.png`.
- **Copy edits:** the menu row was enabled with "Light, colour and detail from this photo". After
  copying, **Paste edits** changed from "Copy edits from another photo first" (disabled) to "Light,
  colour and detail from Collage-20261204-210728.jpg" (enabled).
- **Paste on another photo:** the second photo's Adjust → Whites showed **+48**; one **Undo** returned
  it to **0**, proving the paste is exactly one history step (`paste3.json`, `paste4.json`).
- **Video orient:** the fourth tool renders on device (`Trim · Frame · Orient · Sound`). **Rotate
  right** changed the label to **90° clockwise**, revealed **Reset orientation**, recomputed the
  presented copy size **1080 × 2400 → 2400 × 1080**, and the preview rotated the clip into a landscape
  band while the transport controls stayed upright (`.re/gallery-checks/v5-rotated.png`). The export
  hint is `VideoExportMath.orientationHint` (unit-tested) written through
  `MediaMuxer.setOrientationHint`. The written-file proof now passes on a fresh-boot emulator: the
  saved 3-second copy is **24,772 bytes**, duration 3,000 ms, and
  `node tools/measure/mp4-rotation.mjs` reports **rotation=90°** while the source is 0°.

## How to extend
- **New ratio preset:** `RatioPreset` + `AspectChoice.ratio` → tile in `ui/FramePanel.kt` (or `MorePresets` + `MoreRatiosSheet`) → `RatioCycle` → `AspectChoiceTest`.
- **New adjust parameter:** add to `recipe.AdjustParam` **and** `core.model.AdjustParam` (same name)
  → math in `adjust/AdjustMath.kt` and mirrored in `AdjustShader` (constants spliced) →
  `AdjustMathTest`. Uniform slots `p0..p2` are full (p2 = sharpness, vignette, whites, blacks); add
  `p3` for the next one.
- **New markup tool:** node in `recipe/Markup.kt` (+ `MarkupLimits.sanitize`) → draw/hit-test in `MarkupRenderer` → live shape in `LiveMarkup` + `markupInput` → tool in `MarkupTool`/`MarkupPanel` → `DraftCodecTest`.
- **Real detectors:** implement `FrameSubjectSource` (persons/objects, `horizonTiltDegrees`) and move the binding; rules live in `FrameSuggestionMath`.
- **Video trim presets:** add to `VideoEdit`/`VideoEditSession` and a row in `VideoControls`; commit as one history step.
- **Video model assist:** implement a second `VideoMomentAnalyzer` behind the existing interface. Keep
  `VideoMomentResult.None` honest and keep the measured-evidence copy in `VideoControls`.
- **Video recipe persistence:** when `core.model` gains a trim node, map it in a video counterpart of
  `CoreRecipeMapping`; only then should the video editor gain a Done that viewers honour.

## Wiring
See [`feature/editor/WIRING.md`](../../feature/editor/WIRING.md). Needs `EditRepository` and `PeopleRepository` bound in `:core:data`.
Video adds `VideoEditorSource`, `VideoExporter`, `VideoEditorDraftStore` and `VideoMomentAnalyzer`
bindings and a second route. The orchestrator must add `entry<VideoEditorRoute>` in
`app/navigation/LumaNavDisplay.kt` and expose an Edit action for `MediaKind.Video` in the viewer.

## Gotchas & TODOs
- The sidecar is a stopgap: when `:core:model` gains markup nodes, map them in `CoreRecipeMapping` and delete the sidecar.
- `ExportService.export(id, null, …)` exports the **original** (identity), not the active recipe.
- `ExportService.outputSize` uses catalog dimensions (may be raw vs oriented on odd devices); the editor itself measures the file.
- HEIF export falls back to JPEG (no platform bitmap encoder). PNG/WebP flatten HDR.
- If the EXIF rewrite drops an Ultra HDR gain map, the copy is rewritten without EXIF.
- Preview is SDR; HDR display in the editor is TODO. Gain-map behaviour under heavy adjustments needs device checks (Pixel 9).
- Video export is a **stream copy**, not a transcode. A cut starts at the nearest sync sample; the
  sheet shows the measured shift. It cannot trim inside a GOP to an exact frame without re-encoding.
- Video export supports codecs the platform muxer can place in MP4/WebM. Unsupported codec
  combinations fail with a readable error; there is no silent transcode fallback.
- Video export does not verify or transform HDR metadata. It copies the source tracks; HDR display
  and gain-map behavior for video are unverified on device.
- Video preview uses one ExoPlayer. If preview fails, trimming and export still work from the rail's
  measured frames; the UI says so instead of showing a black success.
- Video **rotation** is implemented as a container orientation hint (lossless, no re-encode); crop,
  filters, speed changes and generative extension still need a decode→render→encode pipeline and are
  separate future work. The export sheet's "no re-encode" sentence stays true for a rotated copy.
- A process death during export leaves an `IS_PENDING` MediaStore row. It is hidden from the
  gallery and cleaned on the next video-editor open after an hour; it is never published as success.
- Video export does not survive process death (it survives ordinary backgrounding while the process
  lives). A foreground-service export is future work.
- TODO: pinned custom presets, move/resize of existing markup, stylus pressure, "recent tools first", detent on/off setting (DS supports `detentEnabled`), shortcut legend in the expanded panel, tabletop posture split.
- **Pixel 9 qualification (4 Dec).** The benchmark APK (with the six tonal controls and Copy/Paste
  edits) is installed on `51031VDAQ0008S`. It appeared on adb once but was locked
  (`deviceLocked=1`, keyguard showing) with the app waiting on first-run photo access, then
  disconnected. The hardware table is therefore still pending an owner step: unlock, leave it idle
  on the charger, and let the app finish photo access; then
  `node tools/measure/create-perf.mjs -s 51031VDAQ0008S --seed 0 --allow-real-media` prints the
  collage and editor rows (add `--write-collection` to include the whole-library collection write).
  The emulator table above is the baseline to compare against.
- Snapshot PNGs in `src/test/snapshots` predate markup/landscape and must be re-recorded.

## Tests
`feature/editor/src/test` (JVM; Robolectric + Roborazzi for screens).
- Math: `CropMathTest`, `HandleDragTest`, `AffineTest`, `AspectChoiceTest`, `AdjustMathTest` (incl. the
  Whites/Blacks endpoint masks and neutral round-trip), `RedactionMathTest`, `ExportMathTest` (incl.
  all 8 EXIF orientations), `FrameSuggestionMathTest`.
- Copy/paste: `EditClipboardTest` (one undo step, no duplicate step, neutral copies nothing, source
  remembered) and `EditorScreenTest.copyThenPasteIsOfferedFromTheEditingMenu`.
- Look: `LooksTest` (histogram split, bounded measured Auto on dark/flat/bright inputs, fixed looks
  distinct, Mono/Noir remove colour).
- Video: `VideoEditStateTest` (bounds, minimum selection, frame snap, mute, rotation normalization,
  clamp/draft round-trip, bounded undo/redo, drag commits once, draft restore/clamp/codec),
  `VideoTimelineMathTest` (mapping, handle hit targets, suggestion-marker hit target, timecode
  parse/format), `VideoMomentMathTest` (frame difference, active-window selection, static clip
  returns nothing), `VideoExportMathTest` (container by codec, naming, estimate, keyframe shift,
  orientation hint, storage shortfall), `VideoEditorViewModelTest` (draft restore, mute persistence,
  cancel, failure/success, plan, suggestion, discard, frame receipt with its real URI, failed frame
  save stays retryable), `VideoSoundPanelTest` (a silent clip says "There is no audio to keep",
  a clip with sound says the original keeps it). The frame-save path compiles through a fake
  `VideoFrameExport`; real MediaStore frame publication is instrumented-only.
- Export pixels: `ExportRedactionTest` (pixelate/blur missing-region failure, off-source edges/rotated corners, quarter-turn pixel/solid-mask output and source preservation, bitmap cleanup after later failure/cancellation; Robolectric native graphics).
- Persistence: `RecipeCodecTest`, `EditHistoryTest`, `DraftCodecTest`, `CoreRecipeMappingTest`.
- Screens: `EditorScreenTest` (Frame/Adjust/Markup light+dark, landscape, undo, Done → repository + sidecar).
- Run: `./gradlew :feature:editor:testDebugUnitTest`; snapshots `:feature:editor:recordRoborazziDebug` / `verifyRoborazziDebug`.
- Not covered on JVM: real MediaStore video export, keyframe probe, muxer codec support and gain maps;
  needs an instrumented test on device.
