# Resume notes

Read this first on a new machine. It covers the current state and what to do next, in order.

## State (9 Oct 2026)
- **Verified, compiled and tested:** the All grid slice (core/model, common, media, database, data, imageloading, feature/all, app shell). Earlier design-system commits.
- **Written but NOT compiled:** everything else. Commits saying "Not yet compiled" or `wip(...)` are unverified:
  - Features: viewer, editor, settings + preferences, onboarding, folders, search + explore, people, wardrobe, diagnostics.
  - Data layer (schema v2, all repositories), design system (lens motion, rail, settings components, charts).
  - Infrastructure: AI runtime (core/ml + core/ml-scheduler), telemetry (+ android), generation (core/data/generation + core/generation-remote).
- **Feature docs:** `docs/features/<area>.md`, written to `docs/features/WRITING-DOCS.md`. Each has a Wiring section, plus `WIRING.md` / `IMPLEMENTATION_NOTES.md` in some modules.

## Step 1: Integration pass (do this first, one agent, one build)
1. **settings.gradle.kts:** add `:core:ml-scheduler`, `:core:generation-remote`, `:feature:diagnostics` (check that `:core:telemetry-android` is included).
2. **`:app` dependencies:** core.preferences, core.telemetry-android, core.generation-remote, core.ml, feature.diagnostics.
3. **Wire `:app/navigation/LumaNavDisplay.kt`** from each feature doc's Wiring section:
   - Use `rememberLumaWindowInfo` and the navigation rail.
   - Render the viewer as an overlay over All, so the shared-element return works.
   - Overlay onboarding over All.
   - Hook the Explore tab.
4. **Manifest:**
   - The `:ml` service, process, permissions and FGS type are in `docs/features/ml.md`.
   - Add `networkSecurityConfig`.
   - Add backup exclusions for secrets, `luma_generation` and the reference photos.
   - Add a FileProvider for wardrobe camera captures.
5. **Application:**
   - Return early in the `:ml` process.
   - Call `AndroidTelemetry.install`.
   - Make the app a WorkManager `Configuration.Provider` using `GenerationWorkerFactory` (remove the default initializer).
   - Add `lifecycle-process`.
6. **Metro DI:**
   - Delete the stand-in fake bindings now that the real `:core:data` ones exist. Otherwise you get duplicate bindings:
     - Search: `FakeSearchRepositoryBinding`, `FakeExploreRepositoryBinding`, `FakeSearchPeopleDirectoryBinding`.
     - People: `InMemoryPeopleRepository`, `FakePeopleIndexing`.
     - Folders: `NoFileActivitySource`, until a ledger read API exists.
     - Wardrobe: swap `InMemoryWardrobeEnvironment` for a real one.
   - Bind `AssetRefResolver` in core/data, and add `Set<MetricGroup>` multibinding on AppGraph.
7. **Reconcile `core/data/ml/CoreMlGateway.kt`** with the real `core/ml` API names.
8. **Compile everything once:** `./gradlew assembleDebug`. Fix the errors. Expect them in:
   - the vendor ML calls (LiteRT-LM, LiteRT, ONNX, MediaPipe in `core/ml/.../models`);
   - the folders imports;
   - the AGP/Compose API guesses.
   Confirm `okhttp 5.3.0` resolves.
9. **Tests and checks:**
   - Export Room schemas (`core/database/schemas/.../2.json`, `core/ml/schemas`).
   - `./gradlew testDebugUnitTest test`.
   - `recordRoborazziDebug`, then review the renders against `design/mocks`.
   - `:app:lintDebug`, `spotlessApply`.
10. **Commit verified fixes per module.**

Build hygiene: run at most 2–3 agents at once, and only one Gradle invocation at a time.

## Step 2: On the Pixel 9 (Tensor G4)
- **Install and drive:** install the benchmark build and drive every flow.
- **Benchmarks:**
  - macrobenchmarks: grid scroll and scrub, viewer open/close, cold start;
  - generate baseline profiles;
  - the dual-process benchmark B11.
- **ML:** model downloads and latency (GPU + Tensor NPU via LiteRT).
- **Device-only checks** listed in each feature doc: permissions on Android 14+, the hang, Ultra HDR export, the region decoder.

## Step 3: Known gaps (from writer reports; details in feature docs)
- **Decisions to confirm:**
  - `ai.understand_enabled` and `ai.faces` now default to off (consent-first). Recheck onboarding's `keepOffUntilAsked` and `docs/design/settings.md`.
  - Viewer "dark background" also turns the bars dark. Check that this is intended.
- **AI:**
  - Face clustering, OCR, NPU calibration, the shadow index for model upgrades.
  - Pin YOLO26n and MagicTouch packs.
  - Switch the fingerprint to xxh3 before release.
- **Data:**
  - Offline place-names gazetteer.
  - C2PA validation.
  - A provenance bulk scheduler.
  - The 1→2 migration test.
  - Calibrate search thresholds.
- **Editor:** markup nodes in the shared EditRecipe (remove the sidecar); moving markup; HDR preview.
- **Viewer:**
  - Paging over non-All collections (search, folders, people).
  - Private share honouring "remove location".
  - Date and location edit sheets.
- **Motion:** move the date rail to `LumaDetentWarp`; move viewer springs onto `LumaSprings`; add new components to `DesignSystemCatalog`.
- **Generation:** move providers, queue and records from JSON into Room; the on-device adapter.
- **Telemetry:** debug ring, Perfetto mirroring, eviction of the ml/ files.
- **Docs:** `docs/design/adaptive-layouts.md` still lists the old 2/3/4/6 densities (use 3/4/5/7).

## Working style
- Delegate to subagents with strict file ownership.
- Performance rules in CLAUDE.md are non-negotiable.
- Kotlin/Compose only; no new HTML prototypes.
- Commit only verified work, except clearly labelled snapshots.
- Update the feature doc with every change.
- Each commit ends with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
