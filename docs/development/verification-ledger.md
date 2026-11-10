# Verification and artifact ledger

Portable reconciliation,10 November 2026; extended 11 November with the first device-qualified
integration pass. Historical results apply to frozen source and are not whole-app coverage. Under
U36 stale logs/checkpoints may be removed after consolidation; the original transfer ZIP is
preserved. 11 November evidence comes from a Pixel 11 Pro (API 37) running
`app.luma.gallery.debug`; the exact commands/limits are below and in the
[session record](session-2026-11-11.md).

## Verified source groups

| Date / group | Commit / scope | Recorded evidence and limits |
|---|---|---|
|11 Oct telemetry|`9b52b32`; quota, idle flush, exact restart rollups|Build 34 success 1m 14s:80 tests/0 failures/0 errors; Buckets 7, Codec 10, Concurrency 4, DiagnosticsSupport 16, Flusher 15, Instruments 16, StandardCatalog 1, Storage 11. Heavy `fourHundredHeavyDaysStayUnderEightMebibytes` excluded. Corrects earlier 400KiB hard-cap failure; no full-app/device overhead/400-day claim.|
|11 Oct picker baseline|`25bc5ff`; broker/token/cancel|Six-case baseline; production UI/host and later revalidation separate.|
|25 Oct Editor redaction|`48fa3136a77f93df3688a6d4cc328485ad305ae2`; renderer, regression, doc|Full Editor test/compile/lint exit 0,3m 41s.14 suites,143 reported tests:142 executed,0 failures/errors,1 existing CropMath skip; 13 ExportRedaction cases. Controlled old-renderer comparison 13 cases/8 expected failures. Lint 0 errors/21 existing warnings(4 ConfigurationScreenWidthHeight,17 UseKtx). Scoped format/independent review passed; no physical export/HDR/whole Editor certification.|
|25–26 Oct picker/reference/consent batch|`1c2df023568f6b729e5915a7522b0c2767d67c44`,`6ea2c112f173a09253f6588dace0e8e4b17d5779`,`b17d10295743fc4ed75d3eb4b54bbd3f399b6ce5`|78 successful scoped cases:16 batch(broker 13, validator 2, reference 1), status 10, integration 52(All picker 3, Search image query 1, DataStore 4, registry 7, Wardrobe 37); 0 failures/errors/skips. Earlier intentional status RED/incorrect Wardrobe filter invocation not green. Reference-specific recreated-preferences fixture in-memory; generic DataStore has separate disk tests. Shared host callback uncommitted.|
|25 Oct permission prerequisite|`8add2779dd49184e97ac78d5eb00f17dab830f6b`; core:data manifest|`:core:data:lintDebug :app:processDebugManifest` exit 0,1m 56s; data 0 errors/0 warnings, merged permissions unchanged, ACCESS_NETWORK_STATE once. Closes earlier 2 MissingPermission errors. Earlier app lint 0 errors/111 warnings/4 hints, Wardrobe 0 errors/1 warning/2 hints, preferences 0/0 remain explicit. Not whole-project lint.|
|26 Oct model recovery/readiness|`cc49ec5d8c3231601ea3af088abb578d7da89cce`; ModelPacks, ModelsTest, recovery test, doc|Old-downloader RED 10 cases/6 expected failures, byte restoration checked. Full core:ml test/compile/lint GREEN exit 0,1m 28s:27 cases(Recovery 10, Manager 8, Geometry 2, Vector 7),0 failures/errors/skips. Lint 0 errors/10 existing warnings(StaticFieldLeak 1, UsableSpace 1, UseKtx 8). Final manager-test format only wrapping/comma. Fake HTTP/tiny artifacts; no weight download/inference.|
|26 Oct Settings access|Four-file component committed `d7d5c739412d16aaa18e766602c208204448faa8`; root integration saved/uncommitted|Final focused gate exit 0,2m 9s; app compile; 12 tests/0 failures/errors/skips:RootSettingsNavigation 3, RootSettingsAction 2, AllScreen 4, FoldersScreen 1, ExploreSettings 1, SettingsEntryContinuity 1.20 frozen hashes matched before curation. Labeled 48dp action and large-font light/dark-RTL checks. Host prerequisites absent HEAD; no isolated-HEAD/device/whole Settings claim.|
|26 Oct durable Search setup|Saved/uncommitted app AI, onboarding, WorkManager, authoritative read, test-resource convention|Final focused gate exit 0,1m 9s; app/onboarding compilation; 36 cases/0 failures/errors/skips:coordinator 15, real WorkManager DB/request 2, controller 17, actual Compose feedback 1, authoritative read 1. Independent review passed; race/stale-cache/restored-People observed RED first.20-path final freeze. Sole post-test difference approved resource copy “Search setup saved. Keep browsing.” then compiled into latest APK. Bootstrap source-reviewed, not runtime qualified. No whole-suite/lint/download/inference claim.|

|11 Nov baseline integration|`1a1d500` plus groups `0933246`/`05d6755`/`5560e37`/`f5a760e`|Saved tree protected (`validation/wip-baseline-2026-11-10/`), curated into five dependency-ordered commits; `:app:compileDebugKotlin` BUILD SUCCESSFUL (26 s). Broad `testDebugUnitTest`: 670 tests/1 failure/1 skip in 106 suites; failure `PeopleFlowsTest.reviewDecisionAdvancesAndUndoReturnsTheSameCandidate` fixed in `beab4ed` (PeopleFlowsTest green); People screenshot suite hangs in this host environment and was stopped. Not a clean-HEAD/whole-app claim.|
|11 Nov feature lanes|`48349ce` Settings AI, `7817241` Collections, `9c92389` Viewer understanding|`:app:compileDebugKotlin` green. Focused tests 0 failures: Settings/app 126 cases (incl. Settings factory/truth/WorkManager mapping), FoldersScreenTest + RootNavigationTest, full `core:data` and `feature:viewer` suites (incl. screenshots), ViewerAiSetupNavigationTest. Device: Settings real readiness, Collections tab, Viewer Understand routing, Changed-settings layout, Coverage differentiation + keyboard collapse, Back slide.|
|11 Nov indexing root causes + proof|Session changes in `core/ml`, `core/ml-scheduler`, `core/data`, `app` (uncommitted at write time)|Device Pixel 11 Pro API 37, 13,779 photos, pinned EmbeddingGemma verified (387,710,976 B + `.ok`). Fixed FGS `type none`, window-before-enqueue, DAG absent-model scheduling, load admission, lane-ban/duty veto, transient-wait cancellation, CPU fallback. Evidence: model `open`/warm-up on CPU; **42+ `EmbedImage done dims=768`** and committed `media_vectors` in one run; `INDEX_STATE` shows `FinishingNow`, Visual done increasing. Limits: not full 13.7k, no search-result/relevance qualification, no GPU/NPU success, no benchmarks, no full suite/lint after the changes.|

Earlier useful commits: `24d08c7` generation HTTP cancellation,`d39e3d3` segmented-control height,`0384323` Search empty fallback,`48204d9` Viewer shutter/pager fixture. They do not qualify whole modules. Saved image-vector lifecycle/catalog clustering tests from 11 October establish narrow historical regression scope; model recovery does not commit the whole ML integration.

## Failures and supersession

Build 47(11 Oct) ended **FAILED**,1m 43s, not merely pending: app compilation completed; reference Skip 1/1 failure, picker broker 7/1 failure. Focused manager 8, redaction 3, validator 2, image-vector lifecycle 6, People clustering 5, People consent 1 had 0 failures/errors. Later closures above supersede named failures, not the failed build verdict. Build 25 interrupted lint/telemetry hard-cap failure are superseded only within build 34's explicit scope. Broader historical failures cannot be declared resolved from compilation/old XML alone.

## APK provenance

Hashes are SHA-256. Binaries/weights are not normal source artifacts and may be absent in a fresh clone. Rebuild from an explicitly reconciled source snapshot; saved-tree APK does not imply reproducible clean-HEAD build.

|Artifact/date|Identity|What it proves|
|---|---|---|
|Pixel 9 build 40,11 Oct|`167EC9273840ACADEED5F7942339C067163B8D392BF1600B2A2AFE6F53F7AD2E`|Installed/copied Downloads/Luma-latest.apk with matching device hash. Unlocked dark All/Explore empty-state/Search/image-query picker observed. Predates later source; no complete Wardrobe, cancel-return, rotation, light, accessibility, benchmark claim.|
|Batch 2 debug,25 Oct|`3FBEA1AE19F0F757BBA881EA82A2FC32BA76A979DAF279F0588A40DD15612EDC`; 353,387,242 bytes|Assemble passed. Android 16/API 36 emulator 1080×2400 install Success/start Status ok; settled Welcome screenshot, live PID/top-resumed, no Gallery PID crash. No interaction/permission grant: not picker/Skip/model proof.|
|Gallery-universal.apk,26 Oct|`54F38C131BC85F7F012EF4445B4E8906EB8AF0772FF2F45636BB9A4DFD156517`; 349,003,387 bytes|Fresh assemble/forced packaging plus 26 focused cases:broker 13, validator 2, status 10, reference 1; 0 failures/errors/skips. Baseline packaging **excludes `cc49ec5`, new Settings access, durable setup**. Repackaging does not imply new AI. No new install/runtime/inference.|
|Gallery-settings-ai-setup.apk,26 Oct; latest|`721C8B82C1B0292EB805A516991D468ECFA530C7F82C96B78BF5A6D861A4A27A`; 351,515,037 bytes|HEAD `591490c` plus saved integration:root Settings, durable setup, `cc49ec5`. `:app:assembleDebug --no-daemon --max-workers=2` exit 0,54s,396 tasks/20 executed, code/resources packaged. Prior separate Settings 12/AI 36 reused, not rerun or summed as coverage. No install/runtime/inference/physical performance.|

Both 26 October packages: `app.luma.gallery.debug`, version 0.1.0/code 1, minSDK 29(Android 10+), target 37, ABIs `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`. APK Signature Scheme v2 verified; same debug certificate SHA-256 `b6f8621aa138cca63071f7a76bd3100272abfd18e3de1328f6fda56e8ab4ea23`.16KB ZIP/native ELF alignment passed(latest 32 libraries, all PT_LOAD>=16384). Packaging checks do not establish model/device execution; 32-bit AI unsupported/unqualified. Debug signing is not release signing.

## Reusing evidence

Follow [Windows setup](windows.md), adapt local paths. One Gradle invocation at a time. Historical decisive gates were focused Editor and ML module test/compile/lint, the permission gate above, and:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests app.luma.app.ai.SearchSetupCoordinatorTest --tests app.luma.app.ai.WorkManagerSearchDownloadTest :feature:onboarding:testDebugUnitTest --tests app.luma.feature.onboarding.ai.AiAwakeningControllerTest --tests app.luma.feature.onboarding.ai.AiConsentFeedbackTest :core:preferences:testDebugUnitTest --tests app.luma.core.preferences.AuthoritativeSettingsReadTest --continue --no-daemon --max-workers=2
```

Future regression command, not a request to run during docs reconciliation. Settings 12 is a separate scoped navigation/component/UI run. At implementation resumption record actual command, source hashes/commit, exit, count/failures/errors/skips, lint findings, device/workload, limits. Reports were inspected for this ledger; prior PASS is not fresh verification of subsequent edits. Focus checks, then affected integration/lint at coherent freeze. Do not rerun Gradle merely to update docs.

Open: current-source broader integration/full tests/lint, native visual/behavior across themes/restoration, real pinned download/load/image embedding/index/query, People/OCR/Wardrobe/provider qualification, physical benchmarks/profiles, heavy telemetry soak. Numeric budgets remain targets.
