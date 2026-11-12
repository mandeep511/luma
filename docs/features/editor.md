# Editor (`:feature:editor`)

## What it does
Non-destructive editor with Frame (crop, ratios, straighten, rotate/flip, Suggest frame, wallpaper
safe regions), Adjust (light/colour/detail, AGSL preview) and Markup (pen, highlight, arrow, text,
solid/pixelate/blur redaction). Done saves a recipe; Export copy writes new full-resolution pixels.

Video trim editor (separate route): real in/out points with frame-step preview, mute, a measured
motion-based "Suggest a moment", undo/reset and an honest stream-copy export (MP4/WebM, progress,
cancel, validation). There is no original-preserving video recipe yet, so the primary action is
Export copy; the source is never modified.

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
- **Accessibility:** the rail accepts drag/tap; the In/Out rows open a typed-time dialog with ±1
  measured frame steps. That is the non-gesture path, and it is also the precise path. The rail
  exposes a static description; live values are in the rows.
- **Suggest a moment:** a deterministic measurement, not a model. It samples up to 24 frames with
  `MediaMetadataRetriever` at 64×36, computes mean absolute luma change between neighbours, and
  proposes the strongest sustained window (quarter-clip, 2.5–12 s). It returns "No clear moment"
  below a motion floor or when the best window is not clearly above the clip median. The UI says
  "measured from N frames" and never calls it AI.
- **Export:** `MediaExtractor` stream-copies the selected video track and, unless muted, the audio
  track into `MediaMuxer`. There is no re-encode, so the cut starts at the nearest sync sample; the
  export sheet probes and shows the real keyframe shift, container (MP4/WebM by codec), whether
  sound is included and an estimated size. Samples are written interleaved by presentation time.
  The muxer writes through a pending MediaStore file descriptor; the row is validated by re-opening
  it, then published. Cancel/failure deletes the row. Progress is coarse (≤4 Hz).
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

## How to extend
- **New ratio preset:** `RatioPreset` + `AspectChoice.ratio` → tile in `ui/FramePanel.kt` (or `MorePresets` + `MoreRatiosSheet`) → `RatioCycle` → `AspectChoiceTest`.
- **New adjust parameter:** add to `recipe.AdjustParam` **and** `core.model.AdjustParam` (same name) → math in `adjust/AdjustMath.kt` and mirrored in `AdjustShader` (constants spliced) → `AdjustMathTest`. Uniform slots are `p0..p2`; add `p3` if full.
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
- Video crop/rotate/filters, speed changes and generative extension are not implemented. They
  require a re-encode/transcode pipeline and are separate future work; this slice deliberately
  stays a stream copy.
- A process death during export leaves an `IS_PENDING` MediaStore row. It is hidden from the
  gallery and cleaned on the next video-editor open after an hour; it is never published as success.
- Video export does not survive process death (it survives ordinary backgrounding while the process
  lives). A foreground-service export is future work.
- TODO: pinned custom presets, move/resize of existing markup, stylus pressure, "recent tools first", detent on/off setting (DS supports `detentEnabled`), shortcut legend in the expanded panel, tabletop posture split.
- Snapshot PNGs in `src/test/snapshots` predate markup/landscape and must be re-recorded.

## Tests
`feature/editor/src/test` (JVM; Robolectric + Roborazzi for screens).
- Math: `CropMathTest`, `HandleDragTest`, `AffineTest`, `AspectChoiceTest`, `AdjustMathTest`, `RedactionMathTest`, `ExportMathTest` (incl. all 8 EXIF orientations), `FrameSuggestionMathTest`.
- Video: `VideoEditStateTest` (bounds, minimum selection, frame snap, mute, bounded undo/redo, drag
  commits once, draft restore/clamp/codec), `VideoTimelineMathTest` (mapping, handle hit targets,
  timecode parse/format), `VideoMomentMathTest` (frame difference, active-window selection, static
  clip returns nothing), `VideoExportMathTest` (container by codec, naming, estimate, keyframe
  shift), `VideoEditorViewModelTest` (draft restore, mute persistence, cancel, failure/success,
  plan, suggestion, discard).
- Export pixels: `ExportRedactionTest` (pixelate/blur missing-region failure, off-source edges/rotated corners, quarter-turn pixel/solid-mask output and source preservation, bitmap cleanup after later failure/cancellation; Robolectric native graphics).
- Persistence: `RecipeCodecTest`, `EditHistoryTest`, `DraftCodecTest`, `CoreRecipeMappingTest`.
- Screens: `EditorScreenTest` (Frame/Adjust/Markup light+dark, landscape, undo, Done → repository + sidecar).
- Run: `./gradlew :feature:editor:testDebugUnitTest`; snapshots `:feature:editor:recordRoborazziDebug` / `verifyRoborazziDebug`.
- Not covered on JVM: real MediaStore video export, keyframe probe, muxer codec support and gain maps;
  needs an instrumented test on device.
