# Gallery

Gallery is an open-source native Android gallery: fast, memory-frugal and beautifully crafted, with on-device AI (embeddings, YOLO detection, segmentation) for search, people, cleanup and a wardrobe/outfit builder. Primarily for personal use initially. Product name: Gallery. Internal codename/package prefix: Luma (`app.luma.*`); applicationId `app.luma.gallery`. The repo is private until v0.1, then public.

Built with Kotlin and Jetpack Compose (Room/SQLite catalog, Paging, LiteRT). Ships in light (pearl) and dark themes. The repo holds the design and research package; app code is starting.

## Repo map

| Path | Contents |
|---|---|
| `docs/spec.md` | Product, design and engineering spec (source of truth) |
| `docs/decisions.md` | Decision log: what was chosen, alternatives, why |
| `docs/brief.md` | Original user brief, verbatim |
| `docs/design-tokens.md` | Design tokens |
| `docs/screen-specs/` | Screen index, per-screen contracts (JSON), parity checklist |
| `docs/research/` | Specialist research |
| `design/mocks/` | 21 screen PNGs, numbered by task |
| `design/system/` | 7 design-system / component boards |
| `design/prototype/` | `end-to-end-mock.html`, interactive 21-screen mock |
| `design/archive/` | `review-outdated.html` — ARCHIVE ONLY: early product review showing the superseded charcoal design; do not use as reference |

## Precedence

`docs/spec.md` (with `docs/screen-specs/`), then `design/mocks/`, then `design/system/`.

## Start here

Read `docs/brief.md` for intent, then `docs/spec.md`. Open `design/prototype/end-to-end-mock.html` in a browser; it is self-contained and shows fixed images with simulated actions only.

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
