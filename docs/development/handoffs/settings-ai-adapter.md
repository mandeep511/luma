# NEXT task: production Settings AI adapter

Portable handoff reconciled 10 November 2026. **Prepared only; not implemented.** October 26 staged `SettingsAiTruthTest.kt` was a candidate outside test sources:no RED run, no production factory/backend, no candidate compilation.12 baseline snapshots and candidate hashes saved privately are optional provenance, not prerequisites; U36 cleanup may remove stale logs/checkpoints while preserving transfer archives and unique candidate source/patches. Reconstruct regression below against current APIs. Reading this document does not start feature coding; this pass only consolidates docs. U35's next-agent instruction permits parallel bounded builders with ownership and shared-contract freezes.

Read [state](../../project-state.md),[roadmap INT-01/AI-01](../../roadmap.md),[spec](../../spec.md),[quality](../../quality-standard.md),[Settings design](../../design/settings.md),[feature](../../features/settings.md),[wiring](../../../feature/settings/WIRING.md),[ledger](../verification-ledger.md). Use approved native pages/tokens. Correct truth/wiring, not new mock/HTML design. Preserve unrelated saved integration; never bulk-stage. [Windows](../windows.md) has toolchain; one Gradle owner/coherent freeze before compile.

## Problem and ownership

`feature/settings/.../SettingsNavigation.kt` injects SettingsStore/SecretStore into SettingsViewModel and constructs `SettingsEnvironment(store,secrets)` directly. Facts/library/AI/wardrobe/privacy/about default to fakes:sample Ready/counts, enabled 0/0 complete, fake People/counter outcomes. Stored preferences alone are not real feature results.

Introduce **feature-owned `SettingsEnvironmentFactory.create(scope)`**, inject it into SettingsViewModel. Bind **app-owned `AppSettingsEnvironmentFactory`** via Metro to real AI/readiness facts/commands. Test factory→ViewModel/controller, not just directly instantiated test adapter; app compile must resolve production binding.

Own existing feature Settings paths under `feature/settings/src/main/kotlin/app/luma/feature/settings/`: `SettingsEnvironment.kt`,`SettingsNavigation.kt`,`SettingsController.kt`,`SettingsCopy.kt`,`ai/AiEnvironment.kt`,`ai/AiRows.kt`,`ai/BatteryThreshold.kt`, necessary `ai/BatteryMath.kt`,`ui/RootPage.kt`; associated LogicTest/new truth tests;`feature/settings/WIRING.md`,`docs/features/settings.md`. New app/settings production factory/backend and deterministic tests expected; declare exact new paths at resumption. Other domains stay pending. No People/Wardrobe/Viewer implementation, new MlClient, model warming, core:data rewrite or coordinator rewrite. Consume `IndexingStatus.spaces` Visual coverage, not aggregate understood(which includes Faces/Text/Provenance). Other builders may work disjoint features after shared baseline/API freeze; do not overlap app host/DI/runtime paths without one owner.

## Existing prior-feature API — preserve

These are saved integrations, not wholly committed HEAD. INT-01 establishes portable dependency boundary. Do not recreate coordinator.

- `LumaApplication.searchSetup: SearchSetupCoordinator`; main-process startup starts it;`start()` idempotent.
- `suspend setSearchConsent(enabled: Boolean,allowMobileData: Boolean)` persists consent/network policy then awaits durable enqueue/cancel acknowledgement; can throw on failure/changed consent.
- `suspend reconcile()` retries persisted policy without changing consent/network. External store writes reconcile through coordinator.
- `WorkManagerSearchDownload.UNIQUE_WORK = "luma-model-search"`; preserves matching active work, awaits real WorkManager DB operation. Download independent of library indexing/charger.
- `ModelDownloadWorker.KEY_DONE/KEY_TOTAL` progress;`KEY_NEEDED/KEY_AVAILABLE` storage failure output;`request(packId,allowMetered)` real constraints.
- `SettingsStore.suspend read(key)` authoritative;`observe(...).value` can lag writes. Preserve ack/revocation semantics.

Prior 36 focused cases:coordinator 15, WorkManager 2, controller 17, Compose feedback 1, authoritative read 1; Settings root 12 separate. Neither proves this adapter. Bootstrap source-reviewed, not device-qualified. Preserve separate People consent and quiet first-index charger policy.

## Exact model identity and truth sources

Read `core/ml/src/main/kotlin/app/luma/core/ml/models/ModelPacks.kt`; do not change pins. `ModelCatalog.Semantic`:

|Field|Exact saved value|
|---|---|
|Repository|`litert-community/embeddinggemma-2-text-vision-440m-litert-lm`|
|Revision|`e301f74d5551b0c2641bd5cb4652a76239d5c5f8`|
|Artifact|`embeddinggemma-2-text-vision-440m.litertlm`|
|SHA-256|`92dcbea108899e5d6e30d919b0744f90d9967e80c67a4ab5503ac16d54f62eb0`|
|Bytes|`387710976`|
|Source|`https://huggingface.co/litert-community/embeddinggemma-2-text-vision-440m-litert-lm/resolve/e301f74d5551b0c2641bd5cb4652a76239d5c5f8/embeddinggemma-2-text-vision-440m.litertlm`|

Derive Search rows/total from unchanged `ModelCatalog.SearchPack`, not duplicated catalog. Historical 26 October anonymous HEAD 200 matched pinned revision/size/SHA; no weight bytes downloaded/inferred, no new model validation 10 November. Preserve EmbeddingGemma 2, not older text-only model/API substitute. `yolo26n_float16.tflite` nullURL/UNPINNED hash means explicitly unavailable; never fabricate published/downloadable/ready YOLO. Other unpinned slots likewise unavailable.

Use narrow disk, worker, runtime, dispatch seams. `ModelPackManager.snapshot` is IO-only and reads existing `.ok` verification marker. Complete `.part` never equals verified; do not hash/load/warm in Settings. Separate verified disk, shared `Ml.state` connection/residency and Visual indexed coverage. Downloaded+cold means available to load on demand, not failure or necessarily resident. Consent alone never ready; 0/0 never “Every photo understood.” Disconnected runtime battery 100 is unknown, not actual battery. No invented daily counts/ETA.

Observe unique WorkInfo:honest Missing/Queued/Downloading/Retrying/Downloaded/Failed/Unavailable. ENQUEUED means queued unless actual constraint evidence supports more; never infer Wi-Fi wait from ENQUEUED alone. ENQUEUED with attempt count>0 retrying. Distinguish cancellation/failure/final verified disk. Show real progress bytes and storage/network/ack errors, no readiness during pending work.

## Acceptance sequence

1. Compare APIs/ownership/dirty baseline; preserve unowned bytes, freeze before compile. Write RED for understanding enabled+missing pack+Visual 0/0 cannot claim ready/complete. Run old implementation; retain exact command/exit/log/XML.
2. Factory/Metro binding and actual SettingsViewModel route; real AI facts, other domains pending. No shared data-layer scope needed.
3. Enable, mobile, download/retry through coordinator; await acknowledgement, show failures, reconcile external preference changes. Real download action Search only; People separate.
4. Update **all truth leaves consistently**:readiness title/count/state, root sentence, AI room summary, Finish now subtitle, SettingsCopy. Leaf-only <=4Hz sampling, fixed/tabular numeric slots, no full-screen progress recomposition.
5. Finish now checks understanding consent/actual charger; distinguish charger reject/dispatch failure; Boolean dispatch not inference completion. Empty/pending People actions avoid fake Asha/Rohan/Meera/14 count or unsupported deletion success. Do not implement People here.
6. Deterministic matrix:enabled+missing; verified+cold; disconnected; empty/partial Visual; queued/running/retrying/failed/cancelled worker;`.ok` versus full `.part`; unavailable YOLO; consent/mobile/retry ack failure; consistent copy across leaves; actual charger/dispatch rejection; production factory→ViewModel/Metro. Tiny temporary files/fake seams; no 400MB model download/provider/device needed.
7. Scoped format; focused Settings tests/affected app compile; independent production-seam/truth-matrix review. Broaden integration/lint only for coherent frozen batch. Record source hashes, diff, commands/results, limits in ledger. Never weaken assertions or treat candidate staging as implementation.

Done when real status/actions consume real sources through production factory and deterministic matrix passes with honest copy/feedback. Other Settings domains, Viewer whole image, actual model download/load/results and physical UX/performance separate. No APK overwrite, commit, push/device operation is part of docs handoff; implementation follows current authorized orchestration/curation workflow.


Example affected gate after assigning new test class names (narrow with `--tests` for the initial RED/focused iteration; broaden for the frozen lane):

```powershell
.\gradlew.bat :feature:settings:testDebugUnitTest :app:compileDebugKotlin --no-daemon --max-workers=2 --console=plain
```

Record the actual exit and XML; expected acceptance is zero failed/error tests and successful app compilation with the Metro factory binding. This command has not been run for the prepared adapter.
