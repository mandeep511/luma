# AGENTS.md

## Start here and current authorization

For a short copy-ready next-agent instruction, use [HANDOFF.md](HANDOFF.md). Read [docs/start-here.md](docs/start-here.md), [project state](docs/project-state.md), [roadmap](docs/roadmap.md), [workflow](docs/development/workflow.md) and the quality standard below before work. The repo must be sufficient to continue without chat or ignored runtime files.

**App implementation is ACTIVE.** The user resumed feature work on a Pixel 11 Pro and then a Pixel 9;
the device-qualified passes are recorded in
[docs/development/session-2026-11-11.md](docs/development/session-2026-11-11.md). The working tree is
clean and the interaction wave is committed: `faad4c6` (AI robustness, gallery primitives,
emulator-walk polish), `c710469`…`c268b8f` (long-press, whole-frame thumbnails, pager anchoring,
selection/expand viewer, video letterbox, keyboard parity) and the docs that follow them. Run
`git rev-parse HEAD` for the exact tip; treat any document that names an older HEAD as stale.

**Embedding integration (16 November 2026).** `gpu-index` was merged into the in-flight tree on
`integration/gpu`, and `main` was fast-forwarded to that result. The merged runtime owns one pinned
vector space: role split as intent (Index/Query share one engine shape), space journal + v8
migration/rollback, per-space indexes, `prep-v2-txt256-img70` with `FLOAT32` on accelerated
engines, persisted accelerator qualification, and query preemption with terminal search states.
Research and repro live in
[docs/research/embedding-acceleration/](docs/research/embedding-acceleration/README.md). Device
wiring remains unqualified: no install, parity run or 23k index was performed by this merge.

The AI wave is committed through `faad4c6` and the 12–13 November interaction pass through the
commits above. Still open: the 30-minute background-index run on a physical phone, GPU parity, the
full 23k index, post-RGB face quality, result relevance, a signed multi-device APK, lint and
benchmarks. The 10 November documentation pause and its stale-log cleanup are historical.

## Required craftsmanship standard

Every builder, reviewer and verification agent must read [docs/quality-standard.md](docs/quality-standard.md) before work. It preserves the user's original-machine craftsmanship instructions and the current quality/verification loop. Apply it alongside the canonical spec; `docs/spec.md` remains the highest source of truth. Share this document with each newly assigned builder.

## Execution policy when implementation is authorized

The latest user instruction (U35) permits **multiple independent feature builders in parallel**. Give each a bounded responsibility and explicit file ownership; map dependencies, isolate overlapping source changes and preserve other builders’ work. Independent review can proceed on frozen batches. Batch broader build/test/lint after useful implementation batches and commit only verified logical groups. Coordinate a coherent freeze for shared dependencies. On this low-memory shared Windows host, run **one Gradle invocation at a time** as a resource constraint. Follow the [workflow](docs/development/workflow.md) and short [HANDOFF.md](HANDOFF.md); older one-builder and swarm rosters are historical. Preserve unrelated uncommitted work and obtain no redundant confirmation for actions already authorized.

Use applicable taste/design/UX skills to improve the native Android product. Translate their intent into Kotlin/Compose, semantic tokens, accessibility, continuity, motion and performance; ignore HTML, JavaScript and web-scaffolding rules that do not apply to native Android. The approved specification and design system remain the product contract.

## Project

Gallery is an open-source native Android gallery app, primarily for personal use initially. Goals: the smoothest, best-crafted gallery UX; aggressive speed and memory optimization; and useful on-device AI (EmbeddingGemma 2 embeddings, YOLO detection, a segmentation model) placed carefully across All, Folders, Explore/Search, People, Viewer/Editor and Wardrobe.

Stack: native Kotlin + Jetpack Compose, Room/SQLite catalog, Paging, bounded image pipeline, MediaStore/SAF adapters, LiteRT for models. The grid renderer is behind an interface so a RecyclerView/custom-View grid can replace it if benchmarks require. iOS via Kotlin Multiplatform shared logic is a possible future direction only.

Product name: Gallery. Internal codename/package prefix: Luma (app.luma.*); applicationId app.luma.gallery.

Status: integration is active. The saved integration baseline and bounded features are committed
through `2e02172`; the AI wave through `faad4c6`; the 12–13 November interaction pass through
`c710469`…`c268b8f` (long-press, whole-frame thumbnails, pager anchoring, selection/expand viewer,
video letterbox) and its follow-ups. The working tree is clean apart from git-ignored `validation/`.
Read [project state](docs/project-state.md), [session record](docs/development/session-2026-11-11.md),
[verification ledger](docs/development/verification-ledger.md) and [roadmap](docs/roadmap.md) for
verified scope, remaining work and the next handoff. Windows setup: [docs/development/windows.md](docs/development/windows.md).

## Source of truth (highest first)

Latest explicit user changes may amend the product contract; record the decision and update the canonical specification when doing so. Until amended, the spec is the desired-product authority. State/evidence documents describe implementation and do not override desired UX.

1. `docs/spec.md`: desired product, design and engineering contracts. It wins product-contract conflicts; it does not establish implementation status or override current authorization.
2. The design docs `docs/spec.md` links (`docs/design/`, `docs/architecture/`), then `design/mocks/` (current screens), then `design/system/` (component boards; raster references, so values are proposals). Per-screen contracts: `docs/screen-specs/`.
3. Rationale and evidence: `docs/decisions.md`, `docs/research/*.md`.

Read `docs/brief.md`, the user's original brief kept verbatim, before any product or UX decision. Never edit it.

## Layout

```
docs/      brief.md, spec.md, decisions.md, design-tokens.md, design-system.md, research/, screen-specs/
docs/design/        design specs: motion (lens), first-run, settings, viewer-details, notifications, empty-edge-states, adaptive-layouts, diagnostics
docs/features/      one crisp developer doc per feature/module (how it works, decisions, how to extend)
docs/architecture/  ml-runtime, telemetry, generation-providers, performance-audit
design/    mocks/ (21 PNG screens), system/ (7 boards), prototype/ (interactive HTML mock),
           explorations/ (design references: HTML prototypes, not the app; served on :8765 by .claude/launch.json)
tools/perf-lint/    check_prototypes.mjs (prototype performance lint)
app/       application (Metro graph, Navigation 3 back stack, MainActivity)
core/      common, model (pure JVM) · database (Room 3) · media · imageloading · data · designsystem (tokens, components, motion)
           · ml (AI runtime client; work runs in the :ml process) · preferences (settings storage) · telemetry (local metrics, pure JVM)
feature/   all, folders, viewer, editor, search, people, wardrobe · settings (six rooms + About) · onboarding (first run, access, AI awakening)
build-logic/  convention plugins (all build config lives here)
baselineprofile/, benchmark/   profile generation and macrobenchmarks
ml/        Python experiments, scripts, model registry (models/ and .venv/ are git-ignored)
```

The HTML prototype is very large and has its images embedded. Do not read or edit it wholesale; use grep with output limits.

Build in Kotlin/Compose. HTML prototypes in design/explorations are references only; do not create new HTML prototypes unless explicitly asked.

## Key product invariants (from the spec)

- Root navigation is All / Folders / Explore plus a separate AI Search circle. Child tasks replace the root chrome.
- Visual direction is the light pearl theme (ivory, dark taupe, restrained bronze, editorial serif titles) plus the Umber night dark theme; the app ships both. Motion follows the lens language (`docs/design/motion.md`).
- Continuity: date, photo, selection and scroll position survive round trips.
- Gestures never wait for inference. Operations are reversible. AI results show source evidence and conservative review.
- Background indexing is quiet (no sound, no heads-up, no interruption). When the app is not visible while WorkManager is actually indexing, it posts a low-importance, determinate progress notification and removes it on return, pause or completion. **Amended 12 November 2026:** the quiet notification is backed by `IndexingForegroundService` (type `dataSync`), started from `MainActivity.onPause` and stopped on resume/completion, because Android otherwise freezes the bound `:ml` process mid-invoke (`cch-empty`, 0 % CPU). The service does no work; it only keeps the UID perceptible. It is not a `setForeground` promotion from a worker and must not be marked expedited (WorkManager rejects charging constraints on expedited work). The first full index waits for a charger; Finish now remains the user-initiated foreground run. Notification permission is asked in context, never at first launch.
- Generation uploads cutouts plus the chosen reference photo only; original library photos are never uploaded. No visible mark or embedded metadata on generated images.
- Performance numbers in the docs are targets. Validate them on physical devices.

## Performance rules (non-negotiable)

Performance is the top priority. A change that makes the UI redo work it doesn't need to redo is a bug, not a style issue.

- **Update in place, never rebuild.** A changing value (progress, counts, timers, scroll position, sensor or telemetry data) updates only the leaf that shows it. In Compose that means reading the state in the smallest composable, in layout/draw lambdas where possible, with `derivedStateOf` and coarse steps. In HTML prototypes that means `textContent` or attribute updates, never an `innerHTML` rebuild of a container on a timer or event.
- **No full-screen recomposition or re-render** because of a value that only affects one element. Verify with Compose recomposition counts or layout inspector, and in HTML with DevTools paint flashing.
- **No layout shift from changing numbers.** Use tabular figures and fixed-width slots.
- **Throttle live updates** to what the eye needs: at most ~4 Hz for text, and once per frame for motion. Never faster than display refresh.
- **Nothing on the main thread that isn't drawing:** no I/O, decoding, hashing, DB access, model inference or JSON parsing.
- **No allocations in hot paths:** composition of list items, draw, scroll and gesture callbacks, telemetry record calls.
- **Stable keys and `contentType` for every lazy list or grid.** Immutable or stable models only.
- **Animate only `graphicsLayer`/transform/opacity during scroll**, never layout properties.
- **Measure, don't assume.** Benchmark build type on a physical device for performance claims, and add a Macrobenchmark or microbenchmark when touching a hot path.
- **Check prototypes before committing:** `node tools/perf-lint/check_prototypes.mjs [dir]` (no deps; flags innerHTML rebuilds on timers/frames/events and layout-property animation; `/* perf-lint: ok <why> */` marks an accepted exception). Update in place with `design/explorations/_lib/patch.js`. Compose guards and the findings table: `docs/architecture/performance-audit.md`.

## Conventions

- **Build:** follow the scoped gates in [workflow](docs/development/workflow.md) and [Windows setup](docs/development/windows.md). Default Windows Gradle flags are `--no-daemon --max-workers=2 --console=plain`; one invocation at a time. Format only the owned changed Kotlin subset with ktfmt/appropriately scoped Spotless before an eligible source commit. Never run unrestricted whole-tree `spotlessApply` against the shared dirty baseline. Documentation-only changes need no Gradle/formatting run. Judge performance only on the `benchmark` build type on a physical device (primary target: Google Pixel 9, Tensor G4), never debug; physical qualification is deferred.
- **Versions:** only in `gradle/libs.versions.toml`, stable releases only. Kotlin, KSP and Metro move together.
- **Build config:** in `build-logic` convention plugins, not module build files. Namespaces derive from the module path (`app.luma.core.media`); exceptions: `app.luma.app`, `app.luma.designsystem`.
- **Modules:** one job each. Features depend only on core modules, never on each other; each exposes a `@Serializable …Route : NavKey` and a `…Screen` composable, wired in `app/navigation/LumaNavDisplay.kt`.
- **DI:** Metro, `AppScope`. Contribute bindings beside the implementation (`@ContributesBinding`). ViewModels: `@Inject @ViewModelKey @ContributesIntoMap(AppScope::class)` + `metroViewModel()`. A module that contributes bindings must be a direct dependency of `:app`.
- **Database:** Room 3 schemas are committed in `core/database/schemas`; every schema change bumps the version and ships a migration.
- **Compose stability:** `app.luma.core.model` types stay deeply immutable (`compose-stability.conf` relies on it). Design-system components consume semantic tokens only.
- **Models:** weights (`*.tflite`, `*.litertlm`, `*.onnx`, `*.pt`, `*.bin`) never go in normal git. Every model sits behind a swappable slot (see `ml-runtime.md`).
- **One download per version.** A pinned artifact is fetched once and reused. In the app there is one live root (`filesDir/models`), unique WorkManager work per pack (`luma-model-<pack>`), range resume and an `.ok` marker, so a retry or a second consent tap cannot produce a second copy. Host scripts download Hugging Face files once into `ml/.model-cache/` (git-ignored, keyed by repo + resolved commit + path) and hard-link them into `ml/models/<name>/`; a new `--out` or a wiped `ml/models` reuses the cache instead of downloading again. Never add a second downloader or re-fetch the same repo+revision+path.
- **Tests and temp files.** Unit tests must not scatter fixtures across the machine-wide temp root. The convention plugins point `java.io.tmpdir` at a short per-module directory (`%LOCALAPPDATA%/lt/<module-tag>`, falling back to the JVM temp root), cleared before and after each test task. It is deliberately short: Robolectric appends a deep sandbox and a `databases/` path, and a module `build/` root exceeded Windows' 260-character `MAX_PATH` (SQLite error 14). Use `TestFs` (`core/ml`) or JUnit's `TemporaryFolder` for fixtures. Never size a test file from `ModelCatalog`: `RandomAccessFile.setLength` allocates real clusters, so a single test of the 388 MB embedding artifact used to cost 388 MB of disk every run. Model tests use kilobyte fixtures and inject the artifact (`EmbeddingGemmaSlot(portableArtifact = …)`, `ModelPackManager(root, catalog, …)`). To reclaim historical leaked `models*`/`acceleration*`/`vec*` directories in `%TEMP%`: `pwsh tools/clean-test-temp.ps1` (dry run), then `-Apply`.
- **License:** not chosen yet (repo is private until v0.1). Model weights keep their own terms, some non-commercial. Ultralytics YOLO is AGPL-3.0, a consideration for when a license is chosen.
- **Feature docs:** each feature/module has `docs/features/<area>.md`, written to `docs/features/WRITING-DOCS.md`. Any change to a feature's behaviour, API, decisions or wiring updates its doc in the same commit.
- Do not delete design or research content without need; when moving or renaming, fix links.
