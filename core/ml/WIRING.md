# core/ml wiring (for the integration pass)

What the integration agent must do to make `:core:ml` and `:core:ml-scheduler` build and run. Nothing here has been compiled yet.

## settings.gradle.kts

Add `":core:ml-scheduler"` to the `include(...)` list (next to `":core:ml"`). Typesafe accessor: `projects.core.mlScheduler`.

## Build

- `core/ml-scheduler/build.gradle.kts`: `luma.jvm.library`; `api(projects.core.model)`, `api(libs.kotlinx.coroutines.core)`.
- `core/ml/build.gradle.kts`: `luma.android.library` + `luma.android.room` + `luma.metro`; `android { buildFeatures { aidl = true } }` (module-specific; move to a `luma.android.aidl` convention if you prefer config only in build-logic).
- Catalog entries added: `litertlm-android` (0.18.0), `mediapipe-tasks-vision` (1.1.0), `onnxruntime-android` (1.31.0). `litert` (2.3.0) and `androidx-work-runtime` already existed. All are present in Google Maven / Maven Central (checked 2026-10-09).
- Room schema for `MlDatabase` is generated into `core/ml/schemas` on the first build; commit it.
- Vendor-API surface to fix first if compilation fails: `models/backend/Backends.kt` (ONNX Runtime, LiteRT `CompiledModel`), `models/Slots.kt` (`EmbeddingGemmaSlot`: LiteRT-LM `EmbeddingEngine`; `MagicTouchSegmenter`: MediaPipe `InteractiveSegmenter`). The LiteRT-LM embedding API follows developers.google.com/edge/litert-lm/embedding_models; `computeEmbedding(...).embedding` is read with `.size`/`[i]`, so it compiles whether it is a `FloatArray` or a `List<Float>`.

## Manifest

`core/ml/src/main/AndroidManifest.xml` merges into the app:

| Entry | Value |
|---|---|
| `service app.luma.core.ml.service.MlService` | `android:process=":ml"`, `exported=false` (bound AIDL control channel) |
| `service app.luma.core.ml.service.FinishNowService` | `android:process=":ml"`, `exported=false`, `foregroundServiceType="mediaProcessing|dataSync"` (mediaProcessing on API 35+, dataSync on 34) |
| permissions | `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROCESSING`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS` |

Not declared on purpose: `android.permission.INTERNET` (and `ACCESS_NETWORK_STATE` for the unmetered constraint). The app manifest says it has no INTERNET permission until an explicit feature needs it. Model pack download is that feature: add both permissions to `app/src/main/AndroidManifest.xml` when model downloads ship. Until then `ModelDownloadWorker` fails with `Network` and every slot stays Absent (I5: the gallery is fully usable with zero models).

WorkManager: the default initializer is fine. Workers (`IndexWorker`, `ModelDownloadWorker`) run in the UI process and bind to `:ml`.

## The `:ml` process and `LumaApplication`

`LumaApplication.onCreate()` also runs in the `:ml` process. Guard UI-only setup there:

```kotlin
override fun onCreate() {
    super.onCreate()
    if (Application.getProcessName().endsWith(":ml")) return // API 28+; runtime is built by MlHost on bind
    ...
}
```

Do not build the Metro graph, the thumbnail pipeline or LeakCanary hooks in `:ml`. `MlHost` builds its own small graph by hand.

## DI (Metro, AppScope)

- `app.luma.core.ml.client.MlProviders` contributes `MlConnection` (`@SingleIn`), `Ml` and `MlControl`. `:core:ml` is already a direct `:app` dependency.
- Required binding: `app.luma.core.ml.client.AssetRefResolver` (catalog id -> `AssetRef`: uri, revision, size, mtime, orientation, mime, grid thumbnail path, screenshot flag, width/height). Implement in `:core:data` with `@ContributesBinding(AppScope::class)`. `:core:data` therefore needs `implementation(projects.core.ml)`.
- Process mode: `MlProcessMode.setInProcess(context, true)` (debug/Labs) makes the provider return `LocalMlConnection` (same runtime in the UI process) from the next start.

## Who calls what

| Caller | Call |
|---|---|
| App root (`MainActivity` / root composable) | `MlControl.signal(UiSignal.TouchDown/TouchUp/ScrollStarted/ScrollSettled/FrameActivity/FrameOverrun/FrameGpu/AppVisible/ScreenOn/ScreenEntered)`. Touch-down is feed-forward from a non-consuming root `pointerInput`; frame data from JankStats / FrameMetrics; `AppVisible` from `ProcessLifecycleOwner`. The client coalesces frame activity to 10 Hz. Compose modifiers (`Modifier.mlInteractionSignals`) are not written yet. |
| `:core:data` SearchRepository | `ml.stream(MlTask.Search(Query.Text(q), scope), supersede = SupersessionKey.SearchQuery)`; `ml.hint(Hint.SearchLikely)` in `prewarm()`. |
| `:core:data` IndexingStatusSource | Map `ml.state` (`bulkPhase`, `waitingFor`, `bulkRemaining`, `finishingNow`, `firstIndexDone`) and `ml.coverage(space)` to `IndexingStatus`. |
| `:core:data` IndexingControl | `finishNow()` -> `FinishNowService.start(context)` (app must be in the foreground); `pause()/resume()` -> `MlControl.setBulkPaused`. |
| `:core:data` library sync | `ml.enqueueBulk(BulkPlan(...))` for new/changed items (rank: recent, favourites, viewed, rest), then `IndexScheduler.schedule(context, state.firstIndexDone, policy)`; `MlControl.forget(ids)` on delete/revoke; `MlControl.setHidden(ids, true)` for locked/excluded. Fresh capture with the app closing: `IndexScheduler.indexFreshCapture(context)`. |
| Settings | `MlControl.setIndexPolicy(IndexPolicy(threshold, onlyWhileCharging, anticipate))`. |
| Model downloads | `ModelDownloadWorker.enqueue(context, "search" | "people" | "editing")`. |

## Notification channel

`FinishNowService.ensureChannel` creates channel `understanding` (IMPORTANCE_LOW) on first use. If the app keeps a central channel registry, register it there instead.
