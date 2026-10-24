# Editor (`:feature:editor`)

## What it does
Non-destructive editor with Frame (crop, ratios, straighten, rotate/flip, Suggest frame, wallpaper
safe regions), Adjust (light/colour/detail, AGSL preview) and Markup (pen, highlight, arrow, text,
solid/pixelate/blur redaction). Done saves a recipe; Export copy writes new full-resolution pixels.
Spec: `docs/spec.md` "Crop studio"; motion: `docs/design/motion.md`; layout: `docs/design/adaptive-layouts.md` "Editor".

## Entry points
| What | Where |
|---|---|
| `EditorRoute(mediaId)`, `EditorScreen(mediaId, onDone)` | `EditorNavigation.kt` |
| `ExportService` (shared contract, implemented here) | `export/LumaExportService.kt` |
| `EditorExport` (internal recipe incl. markup) | `export/EditorExporter.kt` |
| `FrameSubjectSource` (detected boxes for Suggest frame) | `data/FrameSuggestions.kt` |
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

## Performance contracts
- Drag/pinch/straighten/slider/markup moves write snapshot floats or plain fields; only draw lambdas read them. Nothing recomposes per frame (`EditorSession` KDoc).
- No allocation in draw or gesture move callbacks: `CanvasScratch`, `MarkupRenderer` caches (built at commit), `LiveMarkup` buffer grows geometrically.
- Size readout: ≤ 4 Hz, tabular figures, alpha via `graphicsLayer`.
- Off main: decode, draft/sidecar JSON, redaction composite (`Dispatchers.Default`), suggestions, export (IO + Default), CPU adjust fallback.
- Chrome recomposes only on commit-level state: mode, ratio lock, history flags, markup list, sheets.

## How to extend
- **New ratio preset:** `RatioPreset` + `AspectChoice.ratio` → tile in `ui/FramePanel.kt` (or `MorePresets` + `MoreRatiosSheet`) → `RatioCycle` → `AspectChoiceTest`.
- **New adjust parameter:** add to `recipe.AdjustParam` **and** `core.model.AdjustParam` (same name) → math in `adjust/AdjustMath.kt` and mirrored in `AdjustShader` (constants spliced) → `AdjustMathTest`. Uniform slots are `p0..p2`; add `p3` if full.
- **New markup tool:** node in `recipe/Markup.kt` (+ `MarkupLimits.sanitize`) → draw/hit-test in `MarkupRenderer` → live shape in `LiveMarkup` + `markupInput` → tool in `MarkupTool`/`MarkupPanel` → `DraftCodecTest`.
- **Real detectors:** implement `FrameSubjectSource` (persons/objects, `horizonTiltDegrees`) and move the binding; rules live in `FrameSuggestionMath`.

## Wiring
See [`feature/editor/WIRING.md`](../../feature/editor/WIRING.md). Needs `EditRepository` and `PeopleRepository` bound in `:core:data`.

## Gotchas & TODOs
- The sidecar is a stopgap: when `:core:model` gains markup nodes, map them in `CoreRecipeMapping` and delete the sidecar.
- `ExportService.export(id, null, …)` exports the **original** (identity), not the active recipe.
- `ExportService.outputSize` uses catalog dimensions (may be raw vs oriented on odd devices); the editor itself measures the file.
- HEIF export falls back to JPEG (no platform bitmap encoder). PNG/WebP flatten HDR.
- If the EXIF rewrite drops an Ultra HDR gain map, the copy is rewritten without EXIF.
- Preview is SDR; HDR display in the editor is TODO. Gain-map behaviour under heavy adjustments needs device checks (Pixel 9).
- TODO: pinned custom presets, move/resize of existing markup, stylus pressure, "recent tools first", detent on/off setting (DS supports `detentEnabled`), shortcut legend in the expanded panel, tabletop posture split.
- Snapshot PNGs in `src/test/snapshots` predate markup/landscape and must be re-recorded.

## Tests
`feature/editor/src/test` (JVM; Robolectric + Roborazzi for screens).
- Math: `CropMathTest`, `HandleDragTest`, `AffineTest`, `AspectChoiceTest`, `AdjustMathTest`, `RedactionMathTest`, `ExportMathTest` (incl. all 8 EXIF orientations), `FrameSuggestionMathTest`.
- Export pixels: `ExportRedactionTest` (pixelate/blur missing-region failure, off-source edges/rotated corners, quarter-turn pixel/solid-mask output and source preservation, bitmap cleanup after later failure/cancellation; Robolectric native graphics).
- Persistence: `RecipeCodecTest`, `EditHistoryTest`, `DraftCodecTest`, `CoreRecipeMappingTest`.
- Screens: `EditorScreenTest` (Frame/Adjust/Markup light+dark, landscape, undo, Done → repository + sidecar).
- Run: `./gradlew :feature:editor:testDebugUnitTest`; snapshots `:feature:editor:recordRoborazziDebug` / `verifyRoborazziDebug`.
- Not covered on JVM: real MediaStore export and gain maps; needs an instrumented test on device.
