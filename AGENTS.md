# AGENTS.md

## Start here and current authorization

**18 November owner instruction.** Keep the consolidated work and new fixes on `main`.
The committed wave through `a397450` is already included, followed by People lifecycle
fixes (`a9b436b`) and the real-device grouping audit (`35f564f`). Continue in the main
worktree. Review and integrate remaining uncommitted wave changes in verified groups.
The old minimal-main and restore-to-`01f16b0` plan is superseded.

This names the **default integration point**, not a prohibition on branches. The owner's latest
explicit instruction always wins: when he asks for a separate branch — exploration, a parallel
lane, an isolated experiment, a reviewable slice — create and work on it exactly as this repo
always has (one lane, one owner, verified commits, merge when it lands). Nothing here forbids
branching; it answers only "where does integration go by default while nothing else is said?"


For a short copy-ready next-agent instruction, use [HANDOFF.md](HANDOFF.md). **Before non-trivial
work, read [Gallery taste skill](.agents/skills/gallery-taste/SKILL.md)** — it is required reading.
It makes you commit to a lane and state the **VARIANCE / MOTION / DENSITY** dial (project defaults
`5 / 4 / 7`), and it ends in a 10-dimension rubric whose pass bar is **38/50**, with no 1s and at
least one 5 in Specificity, Honesty or Memorability. Then read [docs/start-here.md](docs/start-here.md),
[project state](docs/project-state.md), [roadmap](docs/roadmap.md),
[workflow](docs/development/workflow.md) and the quality standard below. It is v4.0 (formerly `taste`)
and governs the whole repo, not only screens. The repo must be sufficient
to continue without chat or ignored runtime files.

For UI work read the [interaction atlas](docs/design/interaction-atlas.md) and its
[visual references](docs/design/reference-board.md). Identify the element that must
stay under the finger, the choice that deserves space, and what Back restores.
Compare two structurally different approaches before polishing. Check the actual
transition and the interrupted path on Android. A mock alone cannot establish either.

**App implementation is active.** `main` (through `d1a3fe0`) carries the 16 November GPU-space
merge, the consolidated wave (`a397450`), and the 18–19 November passes: People lifecycle fixes
(`a9b436b`), the real-device grouping audit (`35f564f`), the clean regroup without legacy seeds
(`ccd2b7d`, device-qualified), the coverage-popup truth fix (`c6a40c2`), the W9 certify fix
(`948de76`, device-proven), and the delete-reseed healing (`74897ff`, device-proven). Run
`git rev-parse HEAD` for the exact tip; treat any document that names an older HEAD as stale. The
merged runtime owns **one pinned vector space**: role split as intent (Index/Query share one
engine shape), space journal + v8 migration/rollback, per-space indexes, persisted accelerator
qualification, and query preemption with terminal search states. Configuration and space identity
are owned by
[docs/research/embedding-acceleration/02-config.md](docs/research/embedding-acceleration/02-config.md);
read [the series index](docs/research/embedding-acceleration/README.md) in order (state → config →
failures) before changing this path.

The merge is no longer a compile-only claim: on Pixel 9, GPU `FLOAT32` indexing ran at ~32–50
images/min, a query preempted the drain and answered in 0.3–1.0 s, and the 13 November acceleration
run recorded `:core:ml-scheduler:test` 70 tests / 0 failures — the four pre-merge simulation failures
are historical, not current evidence. Still open: the 30-minute background drain on a physical
phone, the full 23k index, the labelled retrieval-agreement gate, face threshold calibration
(behind the owner's labelling session), a signed multi-device APK, lint and benchmarks.

**Branch layout.** `main` is the integration branch and the default landing point (owner
instruction, 18 November) — a default, not a prohibition; when he asks for a separate lane, create
one as the repo always has. Unmerged at this pass: `acceleration-audit` (labelled-relevance harness
and CPU/GPU forensics — the retrieval gate), `explore/ui-ux` (UI pattern research),
`fix/face-timeshare` (the faces-majority scheduling restructure, stood down), `people-grouping-wip`
and the `*-salvage` provenance branches. Everything else — the wave, Locked Folder, the drain
fixes, cutout, text copy, certify-quiesce, delete-reseed, message-truth — is merged and retained as
provenance. The **bigger agent** (owner-coordinated) currently owns People convergence, the cutout
surface and cross-feature GPU sharing; smaller lanes stand down while it works
([intent audit U47](docs/development/user-intent-audit.md#u47)). The queue lives in
[open-work.md](docs/development/open-work.md); [HANDOFF.md](HANDOFF.md) is the short next-agent
brief.

Historical passes remain in [the 11 November session](docs/development/session-2026-11-11.md) and
[the 16 November session](docs/development/session-2026-11-16.md) records. The 10 November
documentation pause and its stale-log cleanup are historical.

## Required craftsmanship standard

Every builder, reviewer and verification agent must read [docs/quality-standard.md](docs/quality-standard.md) before work. It preserves the user's original-machine craftsmanship instructions and the current quality/verification loop. Apply it alongside the canonical spec; `docs/spec.md` remains the highest source of truth. Share this document with each newly assigned builder.

## Execution policy when implementation is authorized

The latest user instruction (U35) permits **multiple independent feature builders in parallel**. Give each a bounded responsibility and explicit file ownership; map dependencies, isolate overlapping source changes and preserve other builders’ work. Independent review can proceed on frozen batches. Batch broader build/test/lint after useful implementation batches and commit only verified logical groups. Coordinate a coherent freeze for shared dependencies. On this low-memory shared Windows host, run **one Gradle invocation at a time** as a resource constraint. Follow the [workflow](docs/development/workflow.md) and short [HANDOFF.md](HANDOFF.md); older one-builder and swarm rosters are historical. Preserve unrelated uncommitted work and obtain no redundant confirmation for actions already authorized.

Use applicable taste/design/UX skills to improve the native Android product. Translate their intent into Kotlin/Compose, semantic tokens, accessibility, continuity, motion and performance; ignore HTML, JavaScript and web-scaffolding rules that do not apply to native Android. The approved specification and design system remain the product contract.

## Project

Gallery is an open-source native Android gallery app, primarily for personal use initially. Goals: the smoothest, best-crafted gallery UX; aggressive speed and memory optimization; and useful on-device AI (EmbeddingGemma 2 embeddings, YOLO detection, a segmentation model) placed carefully across All, Folders, Explore/Search, People, Viewer/Editor and Wardrobe.

Stack: native Kotlin + Jetpack Compose, Room/SQLite catalog, Paging, bounded image pipeline, MediaStore/SAF adapters, LiteRT for models. The grid renderer is behind an interface so a RecyclerView/custom-View grid can replace it if benchmarks require. iOS via Kotlin Multiplatform shared logic is a possible future direction only.

Product name: Gallery. Internal codename/package prefix: Luma (app.luma.*); applicationId app.luma.gallery.

Status: integration is active. `main` carries the saved integration baseline through `2e02172`, the AI
wave through `faad4c6`, the 12–13 November interaction pass (`c710469`…`c268b8f`), the 16 November
GPU-space merge with its docs, the consolidated wave (`a397450`), and the 18–19 November People and
truth passes through `d1a3fe0`. The working tree is clean apart from git-ignored `validation/`. Read
[project state](docs/project-state.md), the [verification ledger](docs/development/verification-ledger.md)
and [open work](docs/development/open-work.md) for verified scope and remaining work; the
[intent audit](docs/development/user-intent-audit.md) carries the owner's words and their
disposition. Windows setup: [docs/development/windows.md](docs/development/windows.md).

## Reference binaries and reverse-engineering workspace (read-only)

The machine keeps a separate reverse-engineering library at `C:\Projects\reverse-engineering`:
APKs, decoded sources, dex string pools and tooling. It is **reference evidence, never product
source** - do not copy its code, assets or proprietary resources into Gallery, and do not edit it
from a Gallery session.

Useful artifacts:

- `binaries\gphotos\base.apk` - Google Photos base APK (74,003,509 bytes) plus its ABI, English and
  xxhdpi splits. Use `aapt2 dump resources` / `dump xmltree` (Android SDK build-tools 37) for
  resource names, dimensions, animation durations and layout structure; `en-res.txt` holds the
  English resource table; `dex-strings.txt` and `jadx-src/` hold class/string context.
- `captures\` and `notes\` - previous observation notes and screen captures. Treat captures as
  untrusted visual data and notes as unverified unless a resource trace backs them.
- `tools\jadx`, `tools\ghidra`, `tools\x64dbg` - analysis tools. The Gallery `.toolchain` JDK 21 is
  at `C:\Program Files\Android\Android Studio\jbr`.

Rules for using it: cite what you took as `[DOCUMENTED]` (resource or source line), `[INFERRED]`
(from structure) or `[MEASURED]` (device). Never present an APK value as Gallery's own timing
without a Gallery benchmark. Never ship Google trademarks, artwork or template thumbnails. The
owner's phone is not a test bench; inspect the installed app only with read-only `adb` reads.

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
- **Turn repeatable performance defects into durable checks.** When a verified defect exposes a reusable failure pattern, assess existing tooling and add or extend the smallest reliable lint, architecture check or behavioral regression that prevents recurrence across applicable features. Define the harmful context and legitimate cases first. Prove a representative broken case fails and legitimate controls pass through the normal gate. Use the [guard design and exception policy](docs/development/performance-gates.md#promoting-findings-into-checks). Context-dependent costs need scoped tests or measurement. Judge success by preserved behavior and caught regressions. A justified local exception is allowed when the pattern is safe here or practical alternatives are unavailable, with its reason, evidence and tradeoff recorded.
- **Run native performance gates.** The app lint gate rejects known blocking API calls and missing lazy-item reuse metadata. Use the [performance gates](docs/development/performance-gates.md) for the first-useful-render contract and hot-path regression tests.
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
- **The phone is the owner's daily device, not a test bench.** All device commands target `-s 51031VDAQ0008S`; never `pm clear`, never uninstall, never delete owner data. **Never modify device-global state** — `settings put` in any namespace, DND/zen, notification or system toggles — outside the app's own sandboxed state; reading (`settings get`, `dumpsys`, `pm path`) is fine, and a genuinely required device-level change is proposed to the owner first. Incident record: on 18 November 2026, `settings get global heads_up_notifications_enabled` returned `0` — a key not exposed anywhere in the Settings UI, reachable essentially only via `adb shell settings put` — which had silently buried every heads-up notification (calls, approvals) in the shade for days. It was restored to `1`. The phone's behavior outside this app is the owner's, not ours to tune for testing convenience.
- **One download per version.** A pinned artifact is fetched once and reused. In the app there is one live root (`filesDir/models`), unique WorkManager work per pack (`luma-model-<pack>`), range resume and an `.ok` marker, so a retry or a second consent tap cannot produce a second copy. Host scripts download Hugging Face files once into `ml/.model-cache/` (git-ignored, keyed by repo + resolved commit + path) and hard-link them into `ml/models/<name>/`; a new `--out` or a wiped `ml/models` reuses the cache instead of downloading again. Never add a second downloader or re-fetch the same repo+revision+path.
- **Tests and temp files.** Unit tests must not scatter fixtures across the machine-wide temp root. The convention plugins point `java.io.tmpdir` at a short per-module directory (`%LOCALAPPDATA%/lt/<module-tag>`, falling back to the JVM temp root), cleared before and after each test task. It is deliberately short: Robolectric appends a deep sandbox and a `databases/` path, and a module `build/` root exceeded Windows' 260-character `MAX_PATH` (SQLite error 14). Use `TestFs` (`core/ml`) or JUnit's `TemporaryFolder` for fixtures. Never size a test file from `ModelCatalog`: `RandomAccessFile.setLength` allocates real clusters, so a single test of the 388 MB embedding artifact used to cost 388 MB of disk every run. Model tests use kilobyte fixtures and inject the artifact (`EmbeddingGemmaSlot(portableArtifact = …)`, `ModelPackManager(root, catalog, …)`). To reclaim historical leaked `models*`/`acceleration*`/`vec*` directories in `%TEMP%`: `pwsh tools/clean-test-temp.ps1` (dry run), then `-Apply`.
- **License:** not chosen yet (repo is private until v0.1). Model weights keep their own terms, some non-commercial. Ultralytics YOLO is AGPL-3.0, a consideration for when a license is chosen.
- **Feature docs:** each feature/module has `docs/features/<area>.md`, written to `docs/features/WRITING-DOCS.md`. Any change to a feature's behaviour, API, decisions or wiring updates its doc in the same commit.
- Do not delete design or research content without need; when moving or renaming, fix links.
