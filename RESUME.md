# Settings curation and active AI work — 26 October 2026

Settings access is implemented and tested in the saved working tree. The saved final scoped gate exited 0 with BUILD SUCCESSFUL in 2m9s and app compilation; latest raw XML independently rechecked at curation contains 12 tests (RootSettingsNavigation 3, RootSettingsAction 2, AllScreen 4, FoldersScreen 1, ExploreSettings 1, SettingsEntryContinuity 1), with 0 failures/errors/skips. All 20 frozen file hashes matched current bytes before curation. No duplicate Gradle run was needed for unchanged Settings sources; these are saved results, not a new build.

Commit `d7d5c739412d16aaa18e766602c208204448faa8` contains ONLY the four-file reusable design-system Settings action: LumaSettingsAction.kt, the Settings-only LumaIcons.kt glyph hunk, strings_settings.xml and RootSettingsActionTest.kt. The component uses the existing labeled 48dp icon-button contract; its two regressions cover large-font light and dark/RTL clicks. Existing HEAD APIs and test dependencies were statically checked. This does not claim root Settings integration is committed or that isolated HEAD was rebuilt.

The root Settings host/callback integration remains UNCOMMITTED: LumaNavDisplay.kt includes a much broader 363-added/52-removed-line baseline with prerequisites absent from HEAD, including picker/Explore integration. Preserve the exact full before-to-frozen archive `.runtime/navigation-oct26/settings/before-to-frozen-final.patch` (SHA-256 `396bcd026da3083e3c71c78bae1b56f0d2d613972c84eaf40d3f81e99a165819`), existing worker.patch, before/, owned-paths.json, frozen-hashes.json and green-final evidence. Do not stage the broad host or callbacks against absent HEAD prerequisites.

Integration closure strategy: inventory the missing HEAD prerequisites by dependency, curate each cohesive baseline with its own regressions, then apply the already tested Settings host/callback delta onto that committed baseline and run the focused production-host tests plus app compile before committing it. Keep this distinct from the four-file component and avoid committing the entire dirty baseline as a Settings fix.

The next durable AI setup builder is ACTIVE in disjoint app AI/onboarding/IndexWork ownership. Its implementation and tests remain in progress and unverified; the real Settings AI adapter and real pack download/load/result qualification remain open. Do not stage AI files with Settings. Preserve all unrelated saved integration/formatting work and serialize Gradle. No new APK, device/visual/whole-app/performance qualification or push occurred. Delivered Gallery-universal.apk SHA-256 `54F38C131BC85F7F012EF4445B4E8906EB8AF0772FF2F45636BB9A4DFD156517` is unchanged and excludes these new Settings changes and model recovery cc49ec5.

--- Earlier checkpoint follows ---
# Latest verified closure — 26 October 2026

Model downloader/readiness work is DONE for the bounded contract in commit `cc49ec5d8c3231601ea3af088abb578d7da89cce` (exactly ModelPacks.kt, ModelsTest.kt, new ModelPackDownloadRecoveryTest.kt and model-packs.md). Complete valid partial downloads now publish locally; corrupt/oversized and HTTP416 partials recover through clean retry. Existing readiness totals/snapshot and invalid-marker repair are included with their regression cases. Pinned catalog identities and public manager entry point are preserved.

Fresh full ML module suite:27tests,0failures/errors/skips; Kotlin compilation passed, lint0errors/10warnings. Controlled old-downloader RED had10cases/6expectedfailures and finally restored original bytes. Independent static/evidence review PASS; exact four hashes matched before and after commit. The final existing manager-test formatter delta was wrapping and one optional trailing comma only. Proof: `.runtime/sequential-oct25/model-partial-recovery/verification-oct26/` including report.md, independent-review.md, final-frozen-hashes.json and raw XML/logs. No actual model/provider download, inference, whole-app, physical-device or performance qualification.

The source is newer than the delivered `Gallery-universal.apk` (SHA-256 `54F38C131BC85F7F012EF4445B4E8906EB8AF0772FF2F45636BB9A4DFD156517`), which remains unchanged and excludes this downloader recovery. That Android10+ four-ABI debug APK has its own26 focused test/assembly/signature/alignment evidence below. No new feature builder starts in this session. Index was empty after source curation; unrelated saved integration/formatting remains uncommitted and no push occurred. On next resumption choose the next bounded unclosed item from the sequential plan rather than redoing the five source groups closed here; this block supersedes the earlier in-progress descriptions below.

--- Earlier resumption ledger follows ---

# Current resumption — 26 October 2026

Fresh APK delivered26October2026: `Gallery-universal.apk` in the visualization output root, SHA-256 `54F38C131BC85F7F012EF4445B4E8906EB8AF0772FF2F45636BB9A4DFD156517`,349003387bytes. Verified package `app.luma.gallery.debug`,version0.1.0,minimum Android10/API29,target37; four packaged ABIs, APK Signature Scheme v2 and16KB ZIP/native ELF alignment checks passed. Fresh assemble/forced packaging and26 focused tests passed with0failures/errors/skips. This debug-signed APK excludes the pending model-recovery feature; no new runtime install or general device/performance qualification was performed. Metadata/raw proof: `.runtime/apk-oct26/` and the APK delivery sidecar.

The user requested a fresh APK for multiple devices and continued sequential feature development. APK packaging is separate from the one active feature builder; only one Gradle invocation may run. Read AGENTS.md, docs/quality-standard.md and docs/development/overlap-resume-2026-10-25.md. Historical pause blocks below preserve evidence and do not prohibit this resumption.

Four previously verified logical groups are now committed: `8add2779dd49184e97ac78d5eb00f17dab830f6b` data library network permission; `1c2df023568f6b729e5915a7522b0c2767d67c44` picker catalog revalidation; `6ea2c112f173a09253f6588dace0e8e4b17d5779` Wardrobe reference setup Skip persistence; `b17d10295743fc4ed75d3eb4b54bbd3f399b6ce5` independent understanding/People indexing status. Curation rechecked all15 saved source/candidate paths, archived latest test XML78/0failures/0errors/0skips, raw data lint0issues and unchanged15 merged permissions. Curation changed the index only, preserved every live file byte, and left no staged files. The unrelated shared navigation/integration/formatting work remains uncommitted; no push occurred.

A fresh APK build has released the source freeze; packaging metadata/signature/ABI verification and delivery report remain the APK agent's authority. Do not reuse the25October APK hash as the new artifact identity. The delivered APK represents the saved working-tree integration snapshot, not a clean checkout of these four commits. Earlier emulator evidence establishes install/start/settled Welcome only; no new physical-device, full feature-flow, inference or performance qualification.

Next bounded feature IN PROGRESS: complete-partial model-download recovery. Its staged candidate and synthetic regression fixtures are under `.runtime/sequential-oct25/model-partial-recovery/`; independent review, controlled RED/GREEN, focused/full affected ML tests and lint are required before commit. A declaration or staged patch does not establish real model inference. Keep one feature builder and one independent review/test lane; serialize Gradle and preserve all other work. Usage monitoring is usage-only and current quota values supersede historical snapshots.

--- Historical checkpoints follow ---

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
