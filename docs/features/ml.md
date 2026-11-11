# ML runtime (`:core:ml-scheduler`, `:core:ml`)

Design: [architecture/ml-runtime.md](../architecture/ml-runtime.md) (sections cited as §). Contracts: [architecture/contracts.md](../architecture/contracts.md). Models: [research/model-research.md](../research/model-research.md), [segmentation.md](../research/segmentation.md). Historical wiring checklist: [core/ml/WIRING.md](../../core/ml/WIRING.md). Runtime modules are integrated and earlier scheduler/host tests passed; current image-result publication awaits independent validation. Real model inference and physical performance remain unqualified. Every performance number is a target or prior.

## 1. What it does
It runs every on-device model (EmbeddingGemma 2, YOLO26n, YuNet, ArcFace, EdgeTAM, BiRefNet_lite, MagicTouch) behind one scheduler in a separate `:ml` process. It sits above the kernel and makes sure inference never costs a frame (I1). Interactive work waits at most one bounded quantum (I2). No work is done twice and none is lost (I3). The gallery works with zero models (I5).

## 2. Entry points
| What | Where |
|---|---|
| `Ml` (§8): `run`, `stream`, `hint`, `enqueueBulk`, `coverage`, `state` | `core/ml-scheduler/.../api/Ml.kt` |
| `MlTask`, `MlResult`, `Partial`, `Hint`, `SupersessionKey`, value types | `api/Ml.kt`, `api/Types.kt` |
| `MlControl`: UI signals, `forget`, `setHidden`, pause, policy, bulk windows | `api/Control.kt` |
| Runtime (Conductor host, implements both) `MlRuntime` | `ml-scheduler/.../scheduler/MlRuntime.kt` |
| `Ml.imageVectorPage(cursor)`; bounded committed-vector replay | `api/ImageVectors.kt`, `MlHost`, `MlClient`, `LocalMlConnection` |
| UI-process client `MlClient`, `MlConnection`, `AssetRefResolver`, DI `MlProviders` | `core/ml/.../client/` |
| `:ml` service `MlService` + `MlBinder` (AIDL), graph `MlHost` | `core/ml/.../service/`, `src/main/aidl/` |
| `IndexScheduler`, `IndexWorker`, `ModelDownloadWorker`, `FinishNowService.start` | `core/ml/.../work/`, `service/` |

```kotlin
ml.stream(MlTask.Search(Query.Text(q), Scope(deny = locked)), supersede = SupersessionKey.SearchQuery)
  .collectLatest { p -> if (p is Partial.Value) show(p.value, final = p.isFinal) }   // stage 1 coarse, then final
val lease = ml.hint(Hint.SearchLikely)                         // on press-down, not click; close() when done
ml.run(MlTask.Detect(id, DetectKind.Faces), Priority.Visible)  // MlResult.Ok / Unavailable / Failed
ml.enqueueBulk(BulkPlan(items, setOf(IndexSpace.Visual, IndexSpace.Faces), BulkOrigin.Incremental))
```

## 3. How it works
```
UI process                         | :ml process
features -> MlClient --AIDL/SHM--> | MlBinder -> MlRuntime ── Conductor (1 thread) ── grants quanta ──> lane threads
UiSignal (touch, frames, visible)  |               │  Governor  ResidencyManager  WorkLedger(Room)    gpu cpu-big cpu-little decode net
IndexWorker / FinishNowService ─── |  bulk streams (one per DAG node) ── VectorIndex (mmap) ── slots (LiteRT-LM, LiteRT, ORT, MediaPipe)
```
- **Classes & lanes (§1.2, §2.4):** `Priority` maps to C0..C4. Strict priority across classes with no aging. Within a class the order is EDF (C0), viewport distance (C1), FIFO (C2/C4), or EEVDF virtual deadline per bulk stream (C3, `StreamFairness`; weights come from `NodeDef.streamWeight` and hints boost them). Each lane has one quantum in flight on its own thread at a fixed nice value (`LaneThreads`).
- **Quanta (§1.4):** every bounded step is `QuantumScope.quantum(spec) { work }`. The work runs `NonCancellable` on the granted lane. If the job was superseded meanwhile, the result is dropped (Abandoned). Non-C0 quanta are admitted only if the predicted p95 (from `CostModel`) fits the mode cap: Gesture 0, Animating 8, Still 30, Background 250, ScreenOff 1000 ms.
- **Supersession / coalescing / inheritance (§1.3):** a new job with the same key cancels the old one, which returns `Unavailable(Superseded)`. Tasks with the same `ResultKey` share one job (`sharedFlight`), and that job is raised to the most urgent waiter's class.
- **Governor (§4):** feed-forward on touch and scroll. Hysteresis is 250 ms after the last frame and 150 ms after touch-up. A foreground duty cycle limits bulk. Thermal headroom above 0.85 means C0 only. AIMD batch sizing and lane bans react to frame overruns. Bulk outside the app only runs inside an open window (WorkManager, Finish now). `BulkPowerPolicy` holds the D2 charger and battery rules.
- **Residency (§2):** levels Absent < OnDisk < Mapped < Prepared < AccelResident < Hot. Admission works from declared bytes. Eviction picks the lowest `P(use) × reloadCost / bytes`, where P(use) combines pins, hints, a screen Markov model and queued bulk, and models step down one level at a time. Hints never evict anything worth more than the hinted model. A C0 load that doesn't fit asks bulk lease holders to checkpoint. 4 GB devices run single-heavy-model mode.
- **Model truth ladder:** *declared* (catalog/pin), *downloaded* (verified `.ok` marker), *loaded* (residency above `OnDisk`), *indexed* (committed result row) and *useful* (a query actually returns it) are separate facts. Coverage and Settings may claim only the level they can prove; `model_absent` skips are deferrals, never "understood".
- **DAG + ledger (§3, §1.6):** `fingerprint` -> `embed.image`, `detect.obj`, `detect.face` -> `face.embed`. `ocr.latin` is defined, but the DAG only includes nodes that have an executor. `node_key = H(node, model@ver, preproc, input digests)`, which gives early cutoff. Gates write `skipped` rows so scheduling can complete; a skip is never counted as "done": `Coverage.understood` is `done` only, while `Coverage.complete` (`done + failed + skipped >= total`) is the scheduling predicate. A skip whose reason is `model_absent` is a deferral: when the slot's pinned files are verified on disk, `MlRuntime.rearmSkippedWork()` returns exactly those rows to `queued` (at start, after a download callback and on policy change). Intentional skips (`not_texty`, `no_faces`, `unreadable`) keep their reason. The ledger (`ml_work_item`, `ml_asset`) is keyed by content fingerprint and uses 60 s leases. Two crash-attributed failures quarantine an item; three failed attempts mark it failed.
- **Vector index (§6, D4):** 256-D int8 with per-dimension scale, plus 256 sign bits, in 16k-row mmap'd segments. Search runs stage A (Hamming, top 2,000), stage B (int8·int8, top 200, emitted as the coarse partial), then stage C (fp32 query · dequantized int8). Hidden and dead rows are masked before scoring. The vectors act as a WAL: append, fsync once per batch, then commit to the ledger. On open, the index truncates to the ledger's highest committed `payload_ref`. Faces use a second 512-D index keyed `assetId << 8 | faceIndex`.
- **IPC (§12):** AIDL carries control messages only. Payloads use the `Wire` binary codec. Anything over 64 KB, such as masks or large scopes, moves through read-only `SharedMemory`. If `:ml` dies, in-flight requests fail with `Unavailable(Restarting)`, the client rebinds with backoff up to 8 s, and replays visibility, policy, pause, windows and hints.

## 4. Decisions & why

- **Committed image publication:** the UI pulls up to 32 256-D vectors from completed current-model ledger rows, ordered by `(payload_ref, asset_id)`. WAL append/fsync alone never certifies a result. The index read also caps the newest row at that completion's WAL end; hidden/dead rows remain masked. The cursor advances over masked rows, avoiding an endless retry of invisible media.
- **Replay:** Binder/local transports share this page contract (wire version 3). Null means temporarily unavailable or consent disabled, not successful completion. CoreMlGateway polls idle pages once per second and uses a rendezvous flow; collection/consent restart replays from zero. A transport handoff is not a catalog acknowledgement, so process death cannot lose a committed page.
- **Catalog acceptance:** MlResultsBridge rechecks understanding consent, exact current source revision, photo kind and visibility inside its write transaction. A malformed, stale, hidden, deleted or wrong-model result is dropped. Revocation before commit rolls back the page. Identity (`model:revision`) in existing `kv_state` is committed with the vector; identical replay leaves sequence unchanged, while a new revision forces replacement. Deletion cleanup runs from media invalidations with indexed 32-key pages; no full identity list or schema change.
- **Model gate:** this connects real inference output but does not supply weights. Download/verify the pinned Semantic artifact separately from the unpinned detector dependency, then validate physical inference/search and model quality. No production fake vectors or fallback model are used.
- **Indexing consent status:** `MlIndexingStatusSource` observes `SettingKeys.AiUnderstandEnabled` through `SettingsStore` independently of People consent. Visual/Text/Provenance coverage requires understanding; Faces coverage requires granted People consent. Status aggregates only enabled spaces: Faces-only indexing remains active when understanding is off, and declined/unanswered Faces cannot turn understanding off. With no enabled spaces the idle fallback waits for consent; otherwise it keeps the charger fallback. Explicit runtime phase/wait reasons win; enabled-space counts and the distinct, 250 ms throttle stay unchanged. This adapter never clears stored analysis or changes scheduler policy.
- **Image lifecycle:** catalog search eligibility joins the visible photo, stored vector model and exact `model:revision` identity. A changed source is excluded immediately, including example-image lookup, until current inference is published. Legacy identityless vectors fail closed and require reindexing. Ranked candidates are rechecked in bounded database batches to close asynchronous Room invalidation timing. The sequence high water lives in `kv_state` (`ml.image.sequence`) in the vector write transaction; deletion to zero, model replacement and catalog reopen cannot rewind it. Per-media identity pruning never deletes that global key.
- **User-started whole-image understanding:** `:core:data` exposes `MlGateway.understandImage(mediaId)` and `observeImageIndexed(mediaId)`. The implementation checks authoritative `SettingsStore.read(AiUnderstandEnabled)`, then a verified `ModelCatalog.SearchPack` on disk (a complete `.part` is not verified), then `Ml.state.connected`, then catalog accessibility/hidden/photo kind. It enqueues exactly one `BulkPlan` item for `IndexSpace.Visual` at `BulkOrigin.Viewport` (the supported C1 path) and never requires face consent. Results are `Accepted`, `ConsentOff`, `ModelMissing`, `OutOfScope`, `RuntimeUnavailable` or `Failed`; `Accepted` is a queue fact only. Completion is the committed `ml.image.identity:{id}` value (`ModelCatalog` model + current revision) observed through `SearchDao.observeKv`, so hidden, stale-revision and legacy identityless rows fail closed.
- **Viewer truth states:** the Viewer maps the seam to `Idle / Queued / Working / Done / Failed(reason) / NeedsConsent / NeedsModel`. Only the catalog identity produces `Done`; the runtime phase can move an accepted item between Queued and Working. Swiping to another photo, leaving the Viewer or revoking consent cancels the observation. Missing consent/model offers Settings; returning keeps the Viewer entry and settled photo. Device inference and model quality remain unqualified.

| Decision | Why | Rejected |
|---|---|---|
| Separate `:ml` process (D1), in-process switch `MlProcessMode` | A model crash or LMK kill never takes down the UI | Single process by default |
| Scheduler is pure JVM | Simulation tests on virtual time prove I1/I2/I3 without a phone | Android-coupled scheduler |
| Hand-written binary `Wire` codec | No reflection or JSON on the hot boundary; versioned | Parcelables, kotlinx-serialization JSON |
| Flat 3-stage scan, 288 B/item (D4) | Exact privacy filters; 99.3% R@20 of fp32 in the eval | HNSW, IVF, sqlite-vec |
| Bulk image embed waits for windows | A ~120-175 ms invoke can't fit the 30 ms Still cap (§1.4) | Running bulk in the foreground at a lower nice value |
| Quiet WorkManager; FGS only on Finish now (D2) | No permanent scanner and no notification spam | Always-on FGS |
| CPU ONNX Runtime for EdgeTAM/BiRefNet/YuNet/ArcFace | Phone-ready exports exist today; the GPU/NPU paths need calibration | Converting everything to LiteRT up front |

## 5. Performance contracts
- No caller thread does work. `MlClient` does binder transactions on IO or the ordered `luma-ml-client` thread. Frame activity is coalesced to 10 Hz. `hint()` and `signal()` only enqueue a message.
- State and coverage are published only on change, at most 4 Hz, and only when something marked them dirty, so there is no idle polling.
- The Conductor allocates per quantum, but only in `:ml`. The UI process allocates nothing per frame for ML.
- The GPU is the renderer's while the app is visible. C0 gets frame-gap slots only (`vsync − lastGpu − 2 ms`). C1 may use it when Still. C2–C4 never use it while visible.
- An in-flight invoke is never interrupted. The worst-case wait for C0 is the remainder of one quantum. `markPreemption()` records it for the B2 benchmark.

## 6. How to extend
- **New model slot:** pin the files in `ModelCatalog` (URL at a fixed revision, sha256, bytes) and add them to a pack. Add a typed interface in `models/ModelSlot.kt` if the role is new. Implement it as a `FileSlot` in `models/Slots.kt`, keeping vendor calls in `backend/Backends.kt`. Register it in `MlHost.slots`.
- **New interactive task:** add an `MlTask` subtype (add members, never change them) and its `Wire` tag (append only; bump `Wire.VERSION`). Then add `Wire.assetsOf`, an `AndroidTaskExecutor.execute` branch (each step a quantum with lanes and a prior in `Priors`), `resultKey` if it should coalesce, and a `FakeTaskExecutor` branch plus a simulation test.
- **New bulk node:** add a `NodeDef` in `AnalysisDag.standard` with inputs, a gate, a space and a weight. Write a `BulkNodeExecutor` that flushes the WAL before it returns, and register it in `MlHost`.
- **Swap a model version and re-index:** change the slot `version` and the pack file. Node keys change only for that node and its dependents. Re-seed by calling `enqueueBulk` again, which reconciles everything. TODO: shadow index plus RRF migration for a new embedding space (§3.4).

## 7. Wiring
See [core/ml/WIRING.md](../../core/ml/WIRING.md). In short:
- Include `:core:ml-scheduler` in settings.
- `:core:data` binds `AssetRefResolver`.
- Guard `LumaApplication.onCreate` for the `:ml` process.
- Add INTERNET to the app manifest when model downloads ship.
- The manifest entries come from `core/ml`.

## 8. Gotchas & TODOs
- Vendor API names to verify on the first compile: the LiteRT-LM `EmbeddingEngine`, LiteRT `CompiledModel`, ONNX Runtime `OnnxTensor` fp16, and MediaPipe `InteractiveSegmenter`. The EdgeTAM decoder I/O is matched by name (`*point*`, `*label*`, `*mask*`, `*iou*`); verify it against the export. The polarity of the MagicTouch category mask is unverified.
- `ObjectDetector` is now RF-DETR Nano LiteRT (pinned, split graph); `MagicTouch` remains unpinned. OCR is implemented with PP-OCRv6 Small. `Generate` still returns `NotSupported`.
- The fingerprint uses truncated SHA-256 over the §3.3 samples instead of xxh3_128. Switch before the first release, because every fingerprint changes.
- Segmentation and matte inputs are a stretched square resize, not an aspect-preserving letterbox. Masks are normalized to the full image (1024² final, 256² low-res partial).
- Not built yet: the NPU lane and calibration/parity (§4.6, so `CostModel` uses priors), `ExitHistory`-driven delegate disabling, shadow-index migration, the query-vector disk cache (it is in RAM only), materialized chips, Compose signal modifiers, the dev overlay, and a UIDT download notification. Face clustering now exists catalog-side (`OnlineFaceClusterer`), not a full C4 re-cluster.
- `FinishNowService` hard-codes the 50% threshold text and uses the launch intent instead of `gallery://settings/understanding`.
- `bindService(BIND_NOT_FOREGROUND)` must be checked against B11 so that the LMK kills `:ml` first and the freezer doesn't freeze it.

## 9. Tests
| Where | Covers |
|---|---|
| `core/data/src/test/.../IndexingConsentStatusTest.kt` | Real catalog/status flow: independent understanding and Faces consent, live changes, enabled-space counts, runtime wait reasons and user pause |
| `core/data/src/test/.../ml/CoreMlGatewayUnderstandingTest.kt` | Consent off queues nothing; faces off still accepts Visual/Viewport; unverified pack, disconnected runtime and hidden/missing media refuse; committed identity must match the current revision |
| `core/ml-scheduler/src/test/.../ConductorSimulationTest.kt` | I2 preemption bound, Gesture stops bulk, supersession, coalescing and inheritance, EEVDF weights, duty cycle, charger rule, hint warm-up, kill -9 resume (zero lost, only the in-flight batch redone) |
| `.../GovernorTest.kt`, `ResidencyLedgerDagTest.kt`, `RuntimeRequeueCoverageTest.kt`, `wire/WireTest.kt` | Hysteresis, caps, AIMD and bans, D2 policy; eviction value, pins and revokes, single-heavy; ledger leases and quarantine; DAG gates and early cutoff; skipped-vs-done coverage and re-arm on verified weights; codec round-trips |
| `core/ml/src/test/.../VectorIndexTest.kt`, `models/ModelsTest.kt` | Three-stage recall, exact filters, WAL truncation, masks across restarts; YuNet decode and NMS, Umeyama, pack verification |

Run: `./gradlew :core:ml-scheduler:test :core:ml:testDebugUnitTest`. All tests use the `fake/` harness (`Burner.Delay` for virtual time, `Burner.Spin` for real load on a device) and run without a phone.

## Integration update (9 October 2026)

App includes ml-scheduler; module service/FGS declarations merge into the manifest. LumaApplication returns before UI setup in :ml. CoreMlGateway uses core.ml.api task types, plural detect kinds and Vector.toFloatArray; runtime phases and pause/resume/finish-now controls now map to real APIs. CatalogAssetRefResolver supplies bounded catalog metadata, omitting inaccessible/hidden rows. Enqueue pages 256 IDs at a time and requires AI consent; no unsupported OCR space is falsely queued. Results streaming, region/garment embeddings, scheduler consent policy and model downloads still need end-to-end wiring.
Consent integration: CoreMlGateway continuously forwards the understanding/face switches and charger/battery/speculation policy. Enabling an analysis space seeds its library work; changing settings cancels that seeding pass. Runtime consent suppresses durable work, cancels revoked stream jobs at their next bounded quantum boundary, and releases leases for later re-consent. Android persists policy before acknowledging changes and loads it before starting recovered work; absent consent fails closed. Wire policy is version 2. Regression tests cover withdrawal with an open window, independent face-stream suppression, and policy round-trip. Device verification remains required.

Validation: source wiring applied; awaiting first full assembleDebug and device checks. No performance targets are claimed as measured.

Compiler fixes: the model catalog KDoc now avoids a nested comment opener; the object-digest sort reads its lambda item; MagicTouch uses MediaPipe 1.1's InteractiveSegmenterLegacy API (the existing model-compatible path, verified against the resolved AAR). Room emitted the ML v1 schema and catalog v2 schema. Vendor-model behavior still requires device verification.


Integration validation fixes (10 October 2026): bulk and fingerprint loops retry after the durable lease horizon when no work is immediately claimable, so crash recovery progresses without a new enqueue. Conductor gives resumed producers one control turn before selecting bulk work, preserving weighted fairness after batch-cap replies. Binder and local consent-policy updates await host initialization before applying the new policy, preventing persisted startup policy from overwriting withdrawal. Scheduler simulations cover lease recovery, weighted streams, and separate face withdrawal/re-consent; face fixtures include the face embedding consumer so detection is actually seeded.

## 11 November 2026 — first device inference

Pixel 11 Pro (API 37, arm64-v8a), pinned EmbeddingGemma verified on disk. The first real index run
produced **42+ embedded images (`dims=768`)** and committed `media_vectors`, continuing at roughly
one image per second on CPU. This required fixing: FGS type, window-before-enqueue, DAG scheduling
of absent models, model-load admission, lane bans and the 1-second duty budget in a Finish-now
window, and a CPU fallback (the GPU load stalled on this device). Not yet qualified: full 13,779
index, GPU/AI Core acceleration, result relevance, memory/time, and the background notification.
See the [session record](../development/session-2026-11-11.md).

### Background execution truth (late 11 November 2026)

The runtime was not receiving `AppVisible`/`ScreenOn`, so `Governor` stayed in `Still`; its 30 ms cap
rejected the 45 ms C3 text probe and background workers did nothing. The app host now forwards both
signals and `IndexWorker` re-sends the real state when it changes. Background/ScreenOff C3 bulk uses
the same 15 s quantum cap as Finish now; interactive C1/C2 keep the 250 ms cap, so a cold first
sample cannot veto the rest of the index. `IndexWorker` posts a low-importance, determinate
`understanding` notification only while the app is not visible; it is a normal notification, not an
FGS, and is removed on return/pause/end. Device evidence: `EmbedImage done 819..837` while hidden,
notification `829 of 13,779 · Continues while you're away.` The accelerator resolver is present but
the persisted default is CPU because GPU text declared support without real progress.

## AI results on device (late 11 November 2026)

The runtime half of OCR, objects, people and model management is committed (`e1ad1f2`) and the
catalog/UI half in `d1bf179` / `6d1a227`. All four packs were downloaded and verified on the Pixel;
RF-DETR opened its documented split tensors (`A [1,3,384,384] → [1,576,91]/[1,576,4]/[1,576,256]`,
`B [1,576,256]+[1,300,4] → [1,300,4]/[1,300,91]`). Same-session catalog evidence:

- `media_vectors` 1,831 · `media_text` 49 · `media_objects` 1,099 rows over 726 photos ·
  `faces` 212 · `persons` 10 · `face_clusters` 135.
- Ledger: `embed.image` 1,828 done, `detect.obj` 726, `detect.face` 454, `face.embed` 58,
  `ocr.latin` 110. Skips (`no_faces`, `not_texty`) are separate and never results.
- Face identities: a catalog transport bug decoded little-endian float32 as big-endian, so every
  identity was near-orthogonal (max cosine 0.16). After the explicit little-endian read, max cosine
  is 0.785 and median 0.569; the shipped clustering produced 10 unnamed people.

`refreshModels()` now rebuilds the DAG and always reconciles missing dependent rows, and face
clustering is catalog-side with a stable 0.57 cosine threshold. Still unqualified: the full 13.7k
index, labelled identity/relevance quality, GPU/NPU parity and speed (CPU only), an unlocked UI walk,
and full tests/lint/benchmarks.
