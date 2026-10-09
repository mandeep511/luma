# Gallery

Gallery is an open-source native Android gallery: fast, memory-frugal and beautifully crafted, with on-device AI (embeddings, YOLO detection, segmentation) for search, people, cleanup and a wardrobe/outfit builder. Primarily for personal use initially. Product name: Gallery. Internal codename/package prefix: Luma (`app.luma.*`); applicationId `app.luma.gallery`. The repo is private until v0.1, then public.

Built with Kotlin and Jetpack Compose (Room/SQLite catalog, Paging, LiteRT). Ships in light (pearl) and dark themes. The repo holds the design and research package; app code is starting.

## Repo map

| Path | Contents |
|---|---|
| `docs/spec.md` | Product, design and engineering spec (source of truth) |
| `docs/decisions.md` | Decision log: what was chosen, alternatives, why |
| `docs/brief.md` | Original user brief, verbatim |
| `docs/design-tokens.md`, `docs/design-system.md` | Design tokens and component system |
| `docs/design/` | Design specs: motion (the lens), first run, settings, viewer details, notifications, empty and edge states, adaptive layouts, diagnostics |
| `docs/architecture/` | ML runtime, telemetry, generation providers, performance audit |
| `docs/screen-specs/` | Screen index (mocked and unmocked screens and sheets), per-screen contracts (JSON), parity checklist |
| `docs/research/` | Specialist research |
| `design/mocks/` | 21 screen PNGs, numbered by task |
| `design/system/` | 7 design-system / component boards |
| `design/prototype/` | `end-to-end-mock.html`, interactive 21-screen mock |
| `design/explorations/` | Design references: HTML prototypes, not the app. One folder per design doc (`motion`, `first-run`, `settings`, `details`, `notifications`, `states`, `adaptive`, `diagnostics`), shared `tokens.css` and `_lib/patch.js` |
| `tools/perf-lint/` | `check_prototypes.mjs`: flags innerHTML rebuilds and layout-property animation in prototypes |
| `app/`, `core/`, `feature/`, `build-logic/` | The Gradle build: see Modules below |
| `baselineprofile/`, `benchmark/` | Profile generation and macrobenchmarks |
| `ml/` | Python experiments, scripts, model registry |
| `design/archive/` | `review-outdated.html` — ARCHIVE ONLY: early product review showing the superseded charcoal design; do not use as reference |

## Modules

- `app`: application, Metro graph, Navigation 3 back stack.
- `core`: `common`, `model` (pure JVM), `database` (Room 3), `media`, `imageloading`, `data`, `designsystem`, `ml` (on-device AI runtime client; runs in the `:ml` process), `preferences` (user settings storage), `telemetry` (local metrics).
- `feature`: `all`, `folders`, `viewer`, `editor`, `search`, `people`, `wardrobe`, `settings`, `onboarding` (first run).
- Planned: `core:generation-remote`, `core:telemetry-android`, `core:telemetry-otlp`, `feature:diagnostics`.

## Precedence

`docs/spec.md` (with `docs/screen-specs/` and the design docs it links), then `design/mocks/`, then `design/system/`.

## Start here

Read `docs/brief.md` for intent, then `docs/spec.md`. Open `design/prototype/end-to-end-mock.html` in a browser; it is self-contained and shows fixed images with simulated actions only.

### Preview the explorations

`design/explorations/` holds design references: HTML prototypes, not the app. The `explorations` launch config (`.claude/launch.json`) serves them on port 8765; equivalently, from the repo root:

```
python -m http.server 8765 --directory design/explorations
```

Then open `http://localhost:8765/<folder>/`, for example `/motion/`, `/first-run/`, `/settings/`, `/details/`, `/notifications/`, `/states/`, `/adaptive/`, `/diagnostics/`. Check prototypes before committing: `node tools/perf-lint/check_prototypes.mjs [dir]`.

## Research (`docs/research/`)

| File | Domain |
|---|---|
| `all-timeline.md` | All grid, date scrubber, selection, stacks, restoration |
| `folders-organization.md` | Folder grid/hierarchy, collections, cleanup, safe operations |
| `viewer-editor.md` | Viewing, crop ratios, adjustments, HDR, exports, privacy |
| `search-people.md` | Semantic/exact search, face groups, corrections, saved queries |
| `wardrobe-research.md` | Garment discovery, attribution, item evidence, outfits |
| `android-performance.md` | Storage coverage, catalog/thumbnail architecture, device targets |
| `model-research.md`, `model-followup.md` | EmbeddingGemma 2, YOLO, identity, segmentation, OCR, generation, licenses |
| `segmentation.md` | Segmentation model decision (EdgeTAM, BiRefNet, fallbacks) |
| `ai-image-provenance.md` | AI-image detection signals (C2PA, SynthID) and how Gallery presents them |
| `whole-product.md` | Whole-gallery review and cross-surface ideas |

## Next step

An instrumented All/Folders/Viewer vertical slice: MediaStore plus optional SAF adapters, date rail, anchor restoration and cancellable bounded thumbnails. Confirm physical-device performance before adding background embeddings. Add models by measured product benefit and verify code/weight redistribution separately.

Large binaries (HTML prototype, PNGs, model weights) are tracked with Git LFS. Run `git lfs install` before cloning.

## Build

Requires JDK 21 and Android SDK platform 37. Put `sdk.dir=…` in `local.properties`.

```
./gradlew assembleDebug testDebugUnitTest :app:lintDebug
```

Performance is measured only on the `benchmark` build type on a physical device. The primary test device is a Google Pixel 9.

License: not chosen yet (repo is private until v0.1). Model weights keep their own terms. Ultralytics YOLO is AGPL-3.0, a consideration for when a license is chosen.
