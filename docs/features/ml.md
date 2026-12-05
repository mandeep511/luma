# ML runtime (`:core:ml-scheduler`, `:core:ml`)

Design: [architecture/ml-runtime.md](../architecture/ml-runtime.md) (sections cited as §). Contracts: [architecture/contracts.md](../architecture/contracts.md). Models: [research/model-research.md](../research/model-research.md), [segmentation.md](../research/segmentation.md). Historical wiring checklist: [core/ml/WIRING.md](../../core/ml/WIRING.md). Runtime modules are integrated and inference has run on device; full-corpus quality and physical performance remain unqualified. Every performance number is a target or a prior.

## Background result publication

The **Keep going after you leave Gallery** setting is carried by `IndexPolicy.backgroundEnabled`
(wire13) and persisted in the ML process. Turning it off leaves interactive AI available and
pauses hidden bulk admission/model loading. An explicit **Finish now** window overrides this
visibility choice; revoked understanding consent and the native user Pause remain stronger gates.
The runtime reports the visibility pause as `Paused` without changing the persisted user Pause.
Hidden foreground-only work cancels its WorkManager chains/watchdog and keeper; returning to
Gallery re-arms permitted work without clearing an explicit Pause. Power and thermal gates remain
in force.

When leaving during a gesture, the keeper reserves its legal foreground-service start even while
the transient In-use gate is present. The watchdog checks each required drain chain separately:
a charging request parked on its constraint cannot hide a missing battery chain. Its own
constraints follow first-pass/charging-only versus battery-permitted policy, and policy updates
replace its constraints without resetting the periodic schedule.

Active WorkManager indexing windows permit bounded delivery of image vectors, text, objects and
faces to the catalog while Gallery is hidden. The process-local gate suspends the collectors
between windows and wakes them when a new window opens or Gallery returns. Hidden result delivery
limits pages per cycle. A visible media count change does not reset the image paging cursor.
Completion samples restart after an incompatible running state or a device-in-use interruption.

Image replay skips writes when the vectors and active space are unchanged. Document scoring
receives a bounded, coalesced request after the vector transaction commits. It runs while the
app is visible and understanding consent remains granted. A large pending set or an interrupted
pass uses the existing catch-up scan. Hidden publication can complete without opening a text
query model for Document scoring.

Lower-priority OCR and Objects accrue a lane wait independently when a deep intermediate lane
would otherwise block them. After the wait floor they can take a short slice. Manually opened
viewer operations and the existing People majority and image floor keep their scheduler roles.

## Unattended indexing corrections (21 November 2026)

The owner reports Finding faces with a stationary photo counter; opening People refreshes the
catalog counts. Delivery alone does not establish fresh inference or GPU execution. The later
authorized device/private audit is in the [21 November report](../research/people-indexing-audit-2026-11-21.md).

- Runtime state remains disconnected until its first durable publication. The old connected/idle
  placeholder could prematurely stop the foreground keeper before startup recovery completed.
- ML bindings use ordinary AUTO_CREATE priority inheritance. NOT_FOREGROUND suppressed foreground
  CPU scheduling even when a worker or foreground service hosted inference. This is a scheduling
  correction, not proof that this flag alone caused a cached-process freeze.
- Shade notification permission does not gate the work host. Both the keeper and worker attempt
  the mandatory foreground notification even when POST_NOTIFICATIONS is denied. Ordinary shade
  posts still honor permission. Worker promotion failures now log their cause rather than silently
  falling back; Android service/job quotas still apply. The keeper handles its dataSync timeout.
- Face detection, like face embedding, claims one photo at a time. A later admission checkpoint
  cannot discard the completed prefix of a 16-photo detection batch. Semantic batches are unchanged.
- ONNX sessions disable ORT thread spinning. When XNNPACK is available it owns the configured
  compute threads and ORT uses one intra-op thread; the CPU fallback retains its configured thread
  count. SessionOptions are closed after session creation. No measured speedup is claimed.

People currently uses CPU YuNet and ArcFace R50. Semantic GPU acceleration and cutout GPU residency
share memory with these CPU models; a GPU setting is not a face-recognition accelerator. The
process-lifetime LiteRT environment and semantic-space fences from the prior pass remain intact.
GPU eviction/reopen recovery and sustained throughput still require physical qualification.

Primary references: [Android binding flags](https://developer.android.com/reference/android/content/Context#BIND_NOT_FOREGROUND),
[notification permission](https://developer.android.com/develop/ui/compose/notifications/notification-permission),
[foreground-service time limits](https://developer.android.com/develop/background-work/services/fgs/timeout),
[ONNX XNNPACK guidance](https://onnxruntime.ai/docs/execution-providers/Xnnpack-ExecutionProvider.html).
## Runtime membership, controls and wake ownership

Wire11 exposes ordered asset-ID pages (max512, nullable when unreachable); wire12 adds
`MlTask.EmbedImage`, the query-role example-photo vector used when the index has not learned that
photo yet (or for a region query). Full library planning
reconciles them against catalog-visible IDs with keyset pagination and pacing. Source deletion
notifies analysis after commit; changed invisible IDs are forgotten before consent gating. Forget
requires an ACK and checkpoints active bulk claims, preventing their late ledger publication.
Startup reconciliation healed1894 historical stale/hidden assets; alternate source-hide/reconnect
paths still need qualification. Catalog11 and ML3 schemas are unchanged.

Image-only executors reject videos before model acquisition with `unsupported_media`; startup
reclassifies queued/running/failed historical video work. Opt-in video executors require real frame
processing plus explicit skip re-arming. Image-space coverage excludes these unsupported rows.
Overall searchable percentage still uses visible catalog count including videos (remaining issue).
Faces photo coverage is detector completion; learned-face counts remain separate.

Pause/Resume ACK publishes the fresh phase before returning; service startup cannot consume a
stale Paused snapshot. Standalone Finish-now owns `Gallery:FinishNow`, a non-reference-counted
partial CPU wake lease only while Running, released on waits/finish/destruction and bounded6h.
WorkManager owns worker wake locks. No display wake or global setting change is involved.
RF-DETR shares `ProcessLiteRtEnvironment` rather than creating/closing graph-local environments.

Tests: scheduler ConductorSimulationTest, data RuntimeCatalogReconcilerTest/SourceSyncerTest,
ML IndexingWakeLeaseTest. Device pause/lease transitions and cleanup are proven. Memory admission
churn still blocks durable work; no sustained GPU or screen-off success is claimed.

## Stored-vector People maintenance

MlResultsBridge now coalesces startup/consent/face-count/delivery requests into one People maintenance
consumer. It validates current stored vectors in the app process; it does not acquire an inference
slot, load models, alter the active semantic space or clear scan Pause. Actual inference/resource
sharing remains owned by the native scheduler. See [People](people.md) and the
[22 November report](../development/people-vector-refinement-2026-11-22.md). Physical CPU/memory/latency
impact still needs measurement; this pass does not qualify GPU/NPU execution or recovery.

## Catalog revisions and result delivery

Source sync submits inserted, revised and newly accessible items after the catalog
write commits. It uses the normal consent, scheduling and power policy. New
fingerprints include catalog ID and revision so a repeated byte sample cannot
attach an old commit to a new revision. Previously committed fingerprints remain
usable until the corresponding photo changes. New cross-asset deduplication is
traded for revision isolation.

Face and Things pages use completion order and an asset-ID tie breaker. Search,
OCR, Things, Documents and People require current revision evidence. Search keeps
historical bytes for its vector store but invalidates the visible identity
atomically when the source changes. An edit recipe that has not changed the
source revision does not invalidate the source analysis.

## Automatic semantic acceleration (13 November 2026)

An unset/invalid embedding backend preference now defaults to Auto; explicit CPU preferences remain
respected. The portable 440M bundle supplies GPU/CPU execution. Supported arm64 Tensor G5/G6 phones
on Android 16+ can additionally download the exact official 440M TPU bundle. Vendor, exact SoC,
capabilities and packaged dispatch libraries gate selection. Other phones keep portable GPU/CPU;
this does not claim Qualcomm/MediaTek NPU runtime delivery.

Portable weights always remain available. An accelerator init/invoke/parity failure switches to the
portable file before opening CPU: an AOT accelerator graph is never treated as a CPU model. A failed
accelerator stays rejected across residency churn for the same requested backend until process
restart or a different request. Compiled caches are keyed by verified model hash, prep marker, dtype
and backend pair, so the portable and SoC-targeted files never share kernels.

Accelerator parity is **persisted qualification**, not a per-session CPU comparison. Auto uses an
accelerator only for an exact artifact/backend/modality with a stored parity pass
(`EmbeddingQualificationStore`, cosine >= `QUALIFICATION_MIN_COSINE`); otherwise CPU is the safe
answer. That runtime check is not the product gate: a new backend is accepted on retrieval
agreement, because cosine can pass while the ranking differs
([04-failures §1](../research/embedding-acceleration/04-failures.md)). During indexing, `SpaceGate`
checks the write space after every invoke, so an accelerator that disappears mid-batch pauses the
space instead of appending a CPU vector to an accelerator space. A pure-CPU engine keeps the
model-default activation dtype; every accelerated engine uses the dtype in
[02-config](../research/embedding-acceleration/02-config.md), because fp16 overflows this model's
activation range.

Bulk embedding overlaps the next image's decode with the current invoke (`prefetchEach`): one
future item is prepared, results/WAL writes stay ordered, and a waiting query is a **stop boundary**
before the next item, so preemption never discards an item whose invoke already ran. Decode still
requires scheduler admission. GPU/NPU invokes request only their actual hardware lane and cannot
bypass frame/thermal/duty limits through a CPU alternative.

The stop boundary is announced before Conductor admission. `MlRuntime.run` sets `InteractiveWork`
for a C0 request and wakes the bulk loop; the loop stops claiming, `Governor.bulkWaitReason` reports
`DeviceInUse`, and the executor's `QueryYield` also reads the gate so an item boundary that has not
entered native work yields immediately. The search query therefore waits at most the one in-flight
native invoke (measured ~0.85 s on Pixel 9 GPU), not a 16-item batch. A normal/query-yielding batch
is allowed 2 s; a batch still holding the engine after that (a bulk model load or admission wait) is
cancelled. The loop's cancellation path releases every claimed item to `Queued` with its original
`rank`, so the cancelled remainder keeps its place instead of moving to the tail; completed items
are committed when the batch returned normally. A native invoke is never killed; closing the engine
with a call in flight can kill the process. While a search is active, the producer also takes the
engine only when it is free (within 100 ms); otherwise it yields **before** holding the lane.
Ordinary indexing keeps the established blocking queue-order contract. That closes the
lane/engine inversion observed on the device: a bulk image item sat on the GPU lane while waiting
for the engine, so the C0 query could not even reach the engine. A priority yield is a
`CheckpointRequested`, not a failed item; the batch releases its claims at their original rank and
retries after the query. The `SearchLikely` hint warms the semantic slot to **Prepared**, not Hot:
Prepared is already query-ready (the GPU graph is open and compiled), while the optional Hot
warm-up could hold the GPU lane before the first C0 encode. During `Animating`, ordinary C0 GPU
work still fits the frame gap; an **active search** (`InteractiveWork`) is exempt, because its own
loading sparkle/timer would otherwise keep the UI Animating forever and a ~200 ms encode can never
fit a frame gap. `Gesture` keeps the strict frame-gap rule; no finger waits. The interactive encode
budget is 60 s, not the bulk-item budget: a cold first model load can exceed 8–20 s, and cutting it
off restarted the same load repeatedly. Search's controller still keeps a 65 s hard surface bound.

See the [embedding-acceleration research folder](../research/embedding-acceleration/README.md)
(state, config, measurements, failures, design, reproduce, plus the appendix), the
[face-accuracy research](../research/embedding-acceleration-face-accuracy-2026-11-13.md), and the
[face experiments](../research/face-experiments-2026-11-13.md). The implementation plan remains at
[docs/superpowers/plans/2026-11-13-embedding-acceleration.md](../superpowers/plans/2026-11-13-embedding-acceleration.md).

## 1. What it does
It runs every on-device model (EmbeddingGemma 2, YOLO26n, YuNet, ArcFace, EdgeTAM, BiRefNet_lite, MagicTouch) behind one scheduler in a separate `:ml` process. It sits above the kernel and makes sure inference never costs a frame (I1). Interactive work waits at most one bounded quantum (I2). No work is done twice and none is lost (I3). The gallery works with zero models (I5).

## 2. Entry points
| What | Where |
|---|---|
| `Ml` (â”¬Âº8): `run`, `stream`, `hint`, `enqueueBulk`, `coverage`, `state` | `core/ml-scheduler/.../api/Ml.kt` |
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
features -> MlClient --AIDL/SHM--> | MlBinder -> MlRuntime Î“Ã¶Ã‡Î“Ã¶Ã‡ Conductor (1 thread) Î“Ã¶Ã‡Î“Ã¶Ã‡ grants quanta Î“Ã¶Ã‡Î“Ã¶Ã‡> lane threads
UiSignal (touch, frames, visible)  |               Î“Ã¶Ã©  Governor  ResidencyManager  WorkLedger(Room)    gpu cpu-big cpu-little decode net
IndexWorker / FinishNowService Î“Ã¶Ã‡Î“Ã¶Ã‡Î“Ã¶Ã‡ |  bulk streams (one per DAG node) Î“Ã¶Ã‡Î“Ã¶Ã‡ VectorIndex (mmap) Î“Ã¶Ã‡Î“Ã¶Ã‡ slots (LiteRT-LM, LiteRT, ORT, MediaPipe)
```
- **Classes & lanes (â”¬Âº1.2, â”¬Âº2.4):** `Priority` maps to C0..C4. Strict priority across classes with no aging. Within a class the order is EDF (C0), viewport distance (C1), FIFO (C2/C4), or EEVDF virtual deadline per bulk stream (C3, `StreamFairness`; weights come from `NodeDef.streamWeight` and hints boost them). Each lane has one quantum in flight on its own thread at a fixed nice value (`LaneThreads`).
- **Quanta (â”¬Âº1.4):** every bounded step is `QuantumScope.quantum(spec) { work }`. The work runs `NonCancellable` on the granted lane. If the job was superseded meanwhile, the result is dropped (Abandoned). Non-C0 quanta are admitted only if the predicted p95 (from `CostModel`) fits the mode cap: Gesture 0, Animating 8, Still 30, Background 250, ScreenOff 1000 ms.
- **Supersession / coalescing / inheritance (â”¬Âº1.3):** a new job with the same key cancels the old one, which returns `Unavailable(Superseded)`. Tasks with the same `ResultKey` share one job (`sharedFlight`), and that job is raised to the most urgent waiter's class.
- **Governor (â”¬Âº4):** feed-forward on touch and scroll. Hysteresis is 250 ms after the last frame and 150 ms after touch-up. A foreground duty cycle limits bulk. Thermal headroom above 0.85 means C0 only. AIMD batch sizing and lane bans react to frame overruns. Bulk outside the app only runs inside an open window (WorkManager, Finish now). `BulkPowerPolicy` holds the D2 charger and battery rules.
- **Residency (â”¬Âº2):** levels Absent < OnDisk < Mapped < Prepared < AccelResident < Hot. Admission works from declared bytes. Eviction picks the lowest `P(use) â”œÃ¹ reloadCost / bytes`, where P(use) combines pins, hints, a screen Markov model and queued bulk, and models step down one level at a time. Hints never evict anything worth more than the hinted model. A C0 load that doesn't fit asks bulk lease holders to checkpoint. 4 GB devices run single-heavy-model mode. Drain priority (18 November 2026): a *bulk* climb may not evict - or, in single-heavy mode, step down - a higher-priority model that is pinned or has queued bulk work; it parks with a reason. The lane-share floor (19 November 2026, owner decision: time-share) bounds that protection - see the face-lane share below.
- **Model truth ladder:** *declared* (catalog/pin), *downloaded* (verified `.ok` marker), *loaded* (residency above `OnDisk`), *indexed* (committed result row) and *useful* (a query actually returns it) are separate facts. Coverage and Settings may claim only the level they can prove; `model_absent` skips are deferrals, never "understood".
- **DAG + ledger (â”¬Âº3, â”¬Âº1.6):** `fingerprint` -> `embed.image`, `detect.obj`, `detect.face` -> `face.embed`. `ocr.latin` is defined, but the DAG only includes nodes that have an executor. `node_key = H(node, model@ver, preproc, input digests)`, which gives early cutoff. Gates write `skipped` rows so scheduling can complete; a skip is never counted as "done": `Coverage.understood` is `done` only, while `Coverage.complete` (`done + failed + skipped >= total`) is the scheduling predicate. A skip whose reason is `model_absent` is a deferral: when the slot's pinned files are verified on disk, `MlRuntime.rearmSkippedWork()` returns exactly those rows to `queued` (at start, after a download callback and on policy change). Intentional skips (`not_texty`, `no_faces`, `unreadable`) keep their reason. The ledger (`ml_work_item`, `ml_asset`) is keyed by content fingerprint and uses 60 s leases; at host start every `Running` row returns to `Queued` (one writer process owns the database, so a claim cannot survive its process's death — without that pass a killed runner's rows read as in flight forever). Two crash-attributed failures quarantine an item; three failed attempts mark it failed.
- **Purge recovery (§1.6):** `Done` is a result, and a result whose consumer no longer holds it is a lie. When the catalog purges its face data, `WorkLedger.requeueDone` returns the face root's `Done` rows to `Queued` under their **current** key (evidence cleared; `seed` keeps a same-key `Done` row forever and the result-aware re-seed adopts it, so no plan can repair the state), `WorkLedger.deleteNodeRows` removes the dependent's rows (re-created by the next completion), and `FaceEvidence` also deletes the `face.result`/`detect.face` blobs and tombstones the face vector index. `MlHost.reconcileFaceEvidence` runs it exactly when the catalog's four face tables are empty while the ledger still claims face results — called at the purge, at consent changes, at the face collection start and once per app start, idempotent. Failed and quarantined rows are untouched: they claim no evidence.
- **Vector index (â”¬Âº6, D4):** 256-D int8 with per-dimension scale, plus 256 sign bits, in 16k-row mmap'd segments. Search runs stage A (Hamming, top 2,000), stage B (int8â”¬â•–int8, top 200, emitted as the coarse partial), then stage C (fp32 query â”¬â•– dequantized int8). Hidden and dead rows are masked before scoring. The vectors act as a WAL: append, fsync once per batch, then commit to the ledger. On open, the index truncates to the ledger's highest committed `payload_ref`. Faces use a second 512-D index keyed `assetId << 8 | faceIndex`.
- **IPC (â”¬Âº12):** AIDL carries control messages only. Payloads use the `Wire` binary codec. Anything over 64 KB, such as masks or large scopes, moves through read-only `SharedMemory`. If `:ml` dies, in-flight requests fail with `Unavailable(Restarting)`, the client rebinds with backoff up to 8 s, and replays visibility, policy, pause, windows and hints.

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
| Bulk image embed waits for windows | A ~120-175 ms invoke can't fit the 30 ms Still cap (â”¬Âº1.4) | Running bulk in the foreground at a lower nice value |
| Quiet WorkManager; FGS only on Finish now (D2) | No permanent scanner and no notification spam | Always-on FGS |
| CPU ONNX Runtime for EdgeTAM/BiRefNet/YuNet/ArcFace | Phone-ready exports exist today; the GPU/NPU paths need calibration | Converting everything to LiteRT up front |

**Face-majority sharing, 19 November 2026.** The deep People queue now requests seven-minute
slices, separated by a three-minute embedding floor, while at least 2000 claimable rows
wait in the highest eligible lower-priority lane. Shallow queues retain the 45-second
starvation slice per 15 minutes. The target allocation is 70/30 eligible scheduled lane
time, not a measured ratio of photo counts. Detection and face embedding have priority 1,
semantic indexing priority 2, and other bulk lanes priority 0. A small detector can be
co-admitted beside a protected engine; heavy engines still require real admission.

Interactive C0 requests such as cutout ignore background slice ownership. Background
climbers release pins while parked. Retries use a real two-second delay, because separate
climbers' pin/unpin notifications otherwise wake each other at zero elapsed time. Mapped
caches remain reclaimable under pressure. Lower-ranked queues cannot steal a slice while
a deep People lane waits. Thermal, battery and charging gates remain in force.

Memory recovery is distinct from fairness. A 525MB engine cannot be reloaded under a
392MB allowance. Simulations cover a pressure phase followed by restored capacity, and
verify that both lanes advance when resources permit. No fixed 70/30 wall-clock or item
throughput claim is made under memory/thermal refusal. Device rates remain to be measured.
The two heavy engines pay checkpoint and reload costs, which is why slices last minutes.

Guards are `FaceLaneShareTest` and `ResidencyManagerTest`. The thermal simulation samples
its forecast at ten-second intervals so the fifteen-second freshness expiry cannot
silently reopen the gate during a test. The code was imported from the time-share lane,
then the zero-time retry and cache-reclaim defects were corrected on main.

## 5. Performance contracts
- No caller thread does work. `MlClient` does binder transactions on IO or the ordered `luma-ml-client` thread. Frame activity is coalesced to 10 Hz. `hint()` and `signal()` only enqueue a message.
- State and coverage are published only on change, at most 4 Hz, and only when something marked them dirty, so there is no idle polling.
- The Conductor allocates per quantum, but only in `:ml`. The UI process allocates nothing per frame for ML.
- The GPU is the renderer's while the app is visible. C0 gets frame-gap slots only (`vsync Î“ÃªÃ† lastGpu Î“ÃªÃ† 2 ms`). C1 may use it when Still. C2Î“Ã‡Ã´C4 never use it while visible.
- An in-flight invoke is never interrupted. The worst-case wait for C0 is the remainder of one quantum. `markPreemption()` records it for the B2 benchmark.

## 6. How to extend
- **New model slot:** pin the files in `ModelCatalog` (URL at a fixed revision, sha256, bytes) and add them to a pack. Add a typed interface in `models/ModelSlot.kt` if the role is new. Implement it as a `FileSlot` in `models/Slots.kt`, keeping vendor calls in `backend/Backends.kt`. Register it in `MlHost.slots`.
- **New interactive task:** add an `MlTask` subtype (add members, never change them) and its `Wire` tag (append only; bump `Wire.VERSION`). Then add `Wire.assetsOf`, an `AndroidTaskExecutor.execute` branch (each step a quantum with lanes and a prior in `Priors`), `resultKey` if it should coalesce, and a `FakeTaskExecutor` branch plus a simulation test.
- **New bulk node:** add a `NodeDef` in `AnalysisDag.standard` with inputs, a gate, a space and a weight. Write a `BulkNodeExecutor` that flushes the WAL before it returns, and register it in `MlHost`.
- **Swap a model version and re-index:** change the slot `version` and the pack file. Node keys change only for that node and its dependents. Re-seed by calling `enqueueBulk` again, which reconciles everything. Re-seeding is **result-aware**: a root whose output is already present in the space being written is adopted to the new key, not queued. `embed.image` counts a vector in the write space plus a committed ledger row for the current fingerprint; the other roots keep the key-is-the-result rule. A new embedding space has no vectors, so a migration still seeds every asset, and a resumed migration seeds only the tail it does not hold. The stale-key pass must compare against the DAG's version function (space token included); comparing against the bare model version requeued a tokenised corpus on every launch (§3.4).
- **Recover the 16 November launch reset (debug, one-time):** `adb shell am broadcast -a app.luma.debug.CERTIFY_VECTORS` (package `app.luma.gallery.debug`, `:ml` process alive). It pauses bulk on the conductor, waits out the batch already in flight, and counts a claim as in flight only while its lease lives — an expired lease is reclaimable work, which the run settles back to `Queued` before scanning (`MlHost.start()` has already returned a dead process's claims to `Queued`, so a refusal means a genuinely unsettled batch). It requires the active and write spaces to agree, and certifies only `Queued` `embed.image` rows whose **every** asset sharing the fingerprint has a live row **below the index's fsynced watermark** (`VectorIndex.durableRows`, advanced by `recover` and by `flush` after the segment fsyncs — the live `count` alone is a WAL tail and is never proof). (With v10's per-asset fingerprints — catalog ID and revision included, §Catalog revisions — "every asset sharing the fingerprint" is by construction just the one asset, so the guard's sharing test degenerates to the single row; and the fingerprint change itself re-keys every asset once at upgrade, a one-time full re-fingerprint rather than a per-launch cost.) It writes the newest such seq as `payload_ref` and a digest derived from that exact durable vector, never appends/flushes/tombstones/deletes a vector, and a second run certifies 0. It logs one line: `certify done scanned=… certified=… skipped=… vectorsBefore=… vectorsAfter=…`; a queued-count/vector mismatch logs `certify mismatch` and stops, and an unsettled in-flight claim logs `certify refused reason=inflight`. The catalog is a separate store: certified rows reach `searchable` only when `CoreMlGateway.imageVectorUpdates` replays them (it restarts at the cursor origin on a fresh app process), so relaunch the app and let the replay finish before reading the UI count. Guard: `VectorCertificationTest`.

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
- **OCR word geometry (16 November 2026):** `OcrCtc` now returns each token's timestep and
  probability; `OcrWordBoxes` buckets tokens on the vocabulary space and maps the step span through
  the line quad, giving derived word boxes and a mean per-word probability. It is persisted in the
  durable `OcrResultLines` blob (format marker `-2`; old blobs read with no words) and in
  `media_text.lines` (`OcrLineCodec` v2). Close/line boxes remain the geometry source of truth; a
  low-confidence or degenerate word is omitted, never widened. Research and the ML Kit bar:
  [ocr-2026-11-16.md](../research/models/ocr-2026-11-16.md).
- **OCR coverage is Latin/CJK only.** PP-OCRv6's 50 languages are zh, zh-Hant, en, ja plus 46
  Latin-script languages — **no Devanagari**, despite earlier "multi-script" notes. A
  Devanagari-only page usually yields no usable lines (low-confidence Latin garbage is filtered by
  the viewer's 0.40 word gate), so the viewer offers no text affordance. A second head
  (`devanagari_PP-OCRv5_mobile_rec`, Apache-2.0) is planned as a separate model change; do not claim
  Hindi/Marathi coverage until it is measured.
- The fingerprint uses truncated SHA-256 over the Â§3.3 samples instead of xxh3_128. Switch before the first release, because every fingerprint changes.
- Segmentation and matte inputs are a stretched square resize, not an aspect-preserving letterbox. Masks are normalized to the full image (1024Â² final, 256Â² low-res partial).
- Not built yet: the NPU lane and calibration/parity (Â§4.6, so `CostModel` uses priors), `ExitHistory`-driven delegate disabling, shadow-index migration, the query-vector disk cache (it is in RAM only), materialized chips, Compose signal modifiers, the dev overlay, and a UIDT download notification. Face clustering now exists catalog-side (`OnlineFaceClusterer`), not a full C4 re-cluster.
- `FinishNowService` and `IndexWorker` read the runtime's real policy through the pure `IndexNotice` table (charging-only, battery floor, wait reason, real ledger fraction); the tap target is still the launch intent instead of `gallery://settings/understanding`.
- `bindService(BIND_AUTO_CREATE)` inherits its current work host's importance. B11 must measure CPU scheduling, freezer state and memory pressure; NOT_FOREGROUND never established a lower LMK priority and suppressed useful CPU scheduling.

## 9. Tests
| Where | Covers |
|---|---|
| `core/data/src/test/.../IndexingConsentStatusTest.kt` | Real catalog/status flow: independent understanding and Faces consent, live changes, enabled-space counts, runtime wait reasons and user pause |
| `core/data/src/test/.../ml/CoreMlGatewayUnderstandingTest.kt` | Consent off queues nothing; faces off still accepts Visual/Viewport; unverified pack, disconnected runtime and hidden/missing media refuse; committed identity must match the current revision |
| `core/ml-scheduler/src/test/.../ConductorSimulationTest.kt` | I2 preemption bound, Gesture stops bulk, supersession, coalescing and inheritance, EEVDF weights, duty cycle, charger rule, hint warm-up, kill -9 resume (zero lost, only the in-flight batch redone) |
| `.../GovernorTest.kt`, `ResidencyLedgerDagTest.kt`, `RuntimeRequeueCoverageTest.kt`, `wire/WireTest.kt` | Hysteresis, caps, AIMD and bans, D2 policy; eviction value, pins and revokes, single-heavy; ledger leases and quarantine; DAG gates and early cutoff; skipped-vs-done coverage and re-arm on verified weights; codec round-trips |
| `core/ml-scheduler/src/test/.../notice/IndexNoticeTest.kt` | The notification state table: consent off, model missing, charging-only on/off, live `processing`, the real battery floor and percent, thermal/saver/storage/in-use waits, user pause, completion leaving no notification, no per-run count, and a ledger re-seed that cannot change the sentence |
| `core/model/src/test/.../IndexProgressTest.kt` | The one model: wait-reason mapping, consent/model precedence, clamping, no counts when the total is unknown, and monotonic `searchable` across a ledger re-seed |
| `core/ml/src/test/.../VectorIndexTest.kt`, `models/ModelsTest.kt` | Three-stage recall, exact filters, WAL truncation, masks across restarts; YuNet decode and NMS, Umeyama, pack verification |
| `core/ml/src/test/.../ledger/OrphanedClaimTest.kt` | The quiesce contract at the Room ledger: a live lease is in flight and never reclaimed, an expired lease is reclaimable work, a dead process's claims return to `Queued` on startup without burning attempts, Done rows keep their evidence, and the drain's expired-lease re-claim still works |
| `core/data/src/test/.../FacePurgeReseedTest.kt`, `core/ml-scheduler/src/test/.../LedgerPurgeSemanticsTest.kt` | The purge-to-ledger contract: the real `setConsent` purge returns `detect.face` rows to `Queued` and deletes `face.embed` rows, blobs and face vectors; the re-consent re-detects and the catalog regrows; an already-purged ledger heals at the collection point, once. The InMemory ledger mirrors the Room requeue/delete semantics |

Run: `./gradlew :core:ml-scheduler:test :core:ml:testDebugUnitTest`. All tests use the `fake/` harness (`Burner.Delay` for virtual time, `Burner.Spin` for real load on a device) and run without a phone.

## Integration update (9 October 2026)

App includes ml-scheduler; module service/FGS declarations merge into the manifest. LumaApplication returns before UI setup in :ml. CoreMlGateway uses core.ml.api task types, plural detect kinds and Vector.toFloatArray; runtime phases and pause/resume/finish-now controls now map to real APIs. CatalogAssetRefResolver supplies bounded catalog metadata, omitting inaccessible/hidden rows. Enqueue pages 256 IDs at a time and requires AI consent; no unsupported OCR space is falsely queued. Results streaming, region/garment embeddings, scheduler consent policy and model downloads still need end-to-end wiring.
Consent integration: CoreMlGateway continuously forwards the understanding/face switches and charger/battery/speculation policy. Enabling an analysis space seeds its library work; changing settings cancels that seeding pass. Runtime consent suppresses durable work, cancels revoked stream jobs at their next bounded quantum boundary, and releases leases for later re-consent. Android persists policy before acknowledging changes and loads it before starting recovered work; absent consent fails closed. Wire policy is version 2. Regression tests cover withdrawal with an open window, independent face-stream suppression, and policy round-trip. Device verification remains required.

Validation: source wiring applied; awaiting first full assembleDebug and device checks. No performance targets are claimed as measured.

Compiler fixes: the model catalog KDoc now avoids a nested comment opener; the object-digest sort reads its lambda item; MagicTouch uses MediaPipe 1.1's InteractiveSegmenterLegacy API (the existing model-compatible path, verified against the resolved AAR). Room emitted the ML v1 schema and catalog v2 schema. Vendor-model behavior still requires device verification.


Integration validation fixes (10 October 2026): bulk and fingerprint loops retry after the durable lease horizon when no work is immediately claimable, so crash recovery progresses without a new enqueue. Conductor gives resumed producers one control turn before selecting bulk work, preserving weighted fairness after batch-cap replies. Binder and local consent-policy updates await host initialization before applying the new policy, preventing persisted startup policy from overwriting withdrawal. Scheduler simulations cover lease recovery, weighted streams, and separate face withdrawal/re-consent; face fixtures include the face embedding consumer so detection is actually seeded.

## 11 November 2026 Î“Ã‡Ã¶ first device inference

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
sample cannot veto the rest of the index. `IndexWorker` posts a low-importance `understanding`
notification only while the app is not visible; it is a normal notification, not an FGS, and is
removed on return. Device evidence: `EmbedImage done 819..837` while hidden. The accelerator resolver
is present but the persisted default is CPU because GPU text declared support without real progress.

### Honest notification copy (13 November 2026)

The notification used to say "Continues while you're away" and a fixed "Runs only while charging",
which the worker could not keep: the first pass is charging-only, afterwards `ai.charging_only`
decides whether battery is allowed, and the runtime may also be waiting for battery-not-low,
thermal headroom, Battery Saver, storage or the user. Every surface now resolves the same pure
`indexNotice(state, coverage, policy)` table in `:core:ml-scheduler`:

- `IndexWorker` posts while hidden for every phase, not only `Running` (1 Hz sampling, only on a
  changed notice).
- `IndexingForegroundService` owns the notification while alive and samples the same runtime and
  Visual coverage, so an unplugged charging-only phone reads "Waiting for a charger" instead of
  "Getting your photos ready" for half an hour. **25 November 2026:** each changed notice is
  resolved and posted inside `withContext(Dispatchers.Default)` while the collector waits, so
  resource lookup, number formatting, `PendingIntent` construction and the notify binder call never
  run on the main looper. The collector still serializes posts, so the shade always shows the newest
  notice; the mandatory `startForeground` promotion at start stays synchronous.
- `FinishNowService` uses the same table; it no longer hard-codes 50% or promises a restart after
  its 6 h budget (`stopped`).
- Progress is `done/total` only from the Visual ledger; an unknown total is indeterminate. The
  channel stays low-importance, `setSilent(true)` and `setOnlyAlertOnce(true)`.
- Settings (root status sentence and AI & search header) use the same wait reason and policy, so
  "working when you're not using Gallery" cannot appear while the runtime is waiting for a charger.

### One progress model: vectors, not work done in a run (16 November 2026)

The 13 November table fixed the *words* but not the *number*. The notification counted ledger work
items completed in the current run while the Search footer and Settings counted committed vectors in
the active space, so after a ledger re-seed the shade read `240 of 23562 first pass` beside
`2,825 of 23,560 photo searchable` on the same phone.

There is now one model, `IndexProgress` in `:core:model`, computed once by
`MlIndexingStatusSource` and carried on `IndexingStatus.progress`:

| Field | Meaning |
|---|---|
| `searchable` | assets with a vector in the **active** space (`media_vectors` joined to the active `vector_spaces` row) |
| `total` | visible photos — the same `observeVisibleCount()` the All grid's title shows |
| `processing` | live in-flight assets; null when a surface cannot prove it (never the ledger's counter) |
| `phase` | `Idle` / `Running` / `Paused` / `Complete` |
| `pauseReason` | `Charging` / `Thermal` / `InUse` / `Battery` / `Saver` / `Storage` / `Consent` / `Model` |

`indexProgress(...)` is the only mapping from runtime facts to phase and reason. The ledger's
`done/total` is engineer-only now: it restarts when the ledger is re-seeded and must never reach a
notification, a footer, Settings, onboarding or a widget. `observeActiveImageVectorCount()` also
excludes inactive spaces, so a migration target that is still draining cannot inflate the number.

The background worker and the app-process keeper cannot read the catalog, so the app publishes the
model to `IndexProgressFeed` while it is hidden (`IndexProgressRelay`); the notification resolves the
same `IndexNotice` table from that snapshot. The `:ml`-process `FinishNowService` cannot see the feed
and therefore says what is happening without a number rather than printing the per-run count.

`docs/design/notifications.md` §5.1 carries the exact copy for every state.

### Pause removes the line; a new run clears the shade (19 November 2026)

The owner's device walk caught the shade lying across pause/resume: pausing left a "Paused ·
N of M" status notification that nothing ever cancelled, so a later Resume posted the fresh
progress notification **beside** the stale paused line, and completion left a trophy. The
policy is now one owner, three consequences:

- `IndexNotice.visible` is the single "may this state post a line" predicate. It is false for
  `Off`, `Idle`, `Complete`, `WaitingInUse` and the user's own `Paused` — every driver follows
  it and no driver keeps its own exception list.
- The quiet surfaces remove on pause exactly as the contract always said: `IndexWork`
  (`shouldShow` is now `notice.visible`) and `IndexingForegroundService` stop and cancel when
  the notice stops being visible, so a paused phone has no line to go stale.
- `FinishNowService` ends its run on pause and **posts nothing** — no trophy on completion
  either (§5.1 row 105). Its one lasting status is the quota stop, and a new run cancels
  `STATUS_ID` on start, so no line from a previous run can survive a Resume. `IndexNoticeTest`
  pins `Paused` and `Off` as not visible while keeping their honest copy for in-app surfaces.

### Silent stop: why background indexing froze at a count (11 November 2026, Pixel 9)

The queue did not stall in inference; the **window ended early**. `IndexWorker` waited for
`BulkPhase.Complete | Idle | Paused` and returned `Result.success()`. A just-connected runtime
publishes `Idle` (or `Complete` when its coverage total is still 0) before it claims anything, so
the worker exited in milliseconds, cancelled the `understanding` notification, and WorkManager had
nothing left to run Î“Ã‡Ã¶ with 16,460 images still queued. The ledger proved it: two `IndexWorker`
WorkSpecs `SUCCEEDED`, one `embed.image` row leased and expired, and the catalog frozen at four
vectors while `EmbedImage invoke` kept logging.

Two more issues compounded it:

- `CoreMlGateway` armed WorkManager **after** `enqueueLibraryIndex()`. Planning walks the whole
  library over binder (~90 pages), so a slow or frozen `:ml` process could prevent scheduling
  entirely. Scheduling now happens first and the plan is bounded by a 60 s timeout.
- The battery/fresh windows used default exponential backoff. Every IndexWorker enqueue now uses
  `LINEAR, 30 s`.

`IndexWorker` now ends a window only when `RuntimeState.bulkRemaining == 0` after a 20 s cold-start
grace (plus `Paused`, or `Waiting` for a non-`DeviceInUse` reason, which earns a `retry`). Exhausting
the ~10 min window with work left also returns `retry`, so a charging device keeps making progress
across backoff cycles. `IndexWindowTest` pins the failure: pending work never settles, even when the
phase reads `Complete`. (The retry grammar and the source of the count were both wrong; superseded
16 November 2026, below.)

### Completion lied on a DAG rebuild; gate pauses inherited backoff (16 November 2026, Pixel 9)

One background run showed two separate faults.

**The false completion.** At 02:03:32 the log read
`bulk window end phase=Idle wait=null remaining=0 elapsedMs=195824` while the ledger still held
~20.5k queued `embed.image` rows (coverage 2,403 / 23,552). Three seconds later the bulk loops
restarted (`face.embed`, `ocr.latin`). `bulkRemaining()` summed `ledger.pendingCount` over
`dagState.bulk`, and `refreshModels()` → `rebuildDag()` can publish an **empty** node set for a
while: `residency.refreshDisk` reports a model Absent while a pack is being promoted, so every node
leaves the graph. The worker read that snapshot as zero, and the 20 s grace let one zero through.
WorkManager then reported `SUCCEEDED`, nothing re-armed the drain, and rows were flat for the rest
of the day.

The count has one owner and one source. `MlRuntime.bulkRemaining()` counts unfingerprinted assets
plus the ledger's pending rows for every node the *build declares* (`declaredNodes`, built once from
the registered executors). It never reads the live DAG. Completion additionally needs three samples
at least 5 s apart with the phase at `Complete` (a supported space, i.e. a stream that can claim
work) or `Idle` after the grace — `BulkWindowWatch` in `work/IndexWindow.kt`. When a rebuild loses
nodes while durable rows remain, the runtime logs the disagreement once:
`dag rebuild nodes=0/5 lost=[…] durableRemaining=20528 source=durable-ledger winner=durable (the
window decision ignores this snapshot)`. Rows that wait on a model the graph no longer enables now
publish the existing `WaitReason.Model` ("waiting for a model") instead of reading as `Running`
forever.

**The 44.5-minute gap.** Every non-completion returned `Result.retry()`, and WorkManager's linear
30 s backoff is `30 s × runAttemptCount`: a thermal pause at attempt 89 meant the next window came
44.5 min later, though nothing had failed. A window now ends as an explicit outcome
(`WindowEnd`): `Complete`/`Stopped` → success with no successor; `Gate` (thermal, charger, battery
floor, saver, storage, missing pack) → success plus a *fresh* request appended to the same unique
work 2, 4, then 5 minutes later (`KEY_GATE_STREAK`, capped); `Continue` (the ~9 min limit with work
left) → a fresh request at once, or after 2 min if the phone was in the user's hands; `Unreachable`
(dead `:ml` binder) or an open that threw → `Result.retry()`, the only path that keeps WorkManager's
backoff. A fresh request starts at run attempt 0, so a pause can never multiply. Successors use
`ExistingWorkPolicy.APPEND`, so cancelling a window cancels what it would have scheduled;
`schedule()` still uses `KEEP`, so repeated triggers never add a second worker. Every close logs one
line naming its source and confidence:

```
bulk window end window=charging elapsedMs=611000 remaining=0 source=durable-ledger
  decision=complete phase=Complete confidence=measured samples=3 spanMs=10500 next=none
```

Tests: `IndexWindowTest` (completion claims, sample spacing, gates, plans, the evidence line) in
`:core:ml`; `DurableBulkRemainingTest` (a rebuild that empties the graph cannot zero queued rows;
rows blocked on a missing model publish `WaitReason.Model`) in `:core:ml-scheduler`. Device
verification is still owed: two ledger row samples across a window close.

### The successor was logged but never enqueued (16 November 2026, 09:36, Pixel 9)

The fix above corrected the *decision* and not the *scheduling*. At 09:36:35 a window closed with

```
bulk window end window=fresh elapsedMs=479873 remaining=65969 source=durable-ledger
  decision=gate reason=Thermal confidence=measured next=successor delayMs=120000 streak=1 attempt=0
```

and then nothing ran for 8+ minutes while the thermal forecast fell from 0.81 to 0.77 (gate open).
`no_backup/androidx.work.workdb` held exactly one `WorkSpec`, state 2 (`SUCCEEDED`),
`run_attempt_count=16`, named `luma-index-charging`. The database wins.

**Mechanism.** `IndexScheduler.follow()` began `if (window == IndexWindowKind.Fresh) return`. The
close line is emitted from `WindowEnd.describe()` *before* that branch, so it printed the plan's
promise (`next=successor`) while the enqueue path returned without calling WorkManager at all: no
insert, no dependency row, no `Operation`, nothing to prune. The worker then returned
`Result.success()`, so the unique chain ended `SUCCEEDED` with 65,969 rows queued. It was not
ordering, not a cancelled scope, not `KEEP`/`REPLACE`, not retention, and not a `:ml` gate — the
call was skipped.

`window=fresh` was not a capture pass. The row had been enqueued at **09:21:05** by the build
before the fix, whose `schedule()` put no `KEY_WINDOW` in the input data; the fixed build was
installed at **09:27:02**, its `schedule()` ran with `KEEP`, found that row `ENQUEUED` and kept it,
and at 09:27:17 the new code ran it. `IndexWindowKind.of(null)` mapped "no key" to `Fresh` — the one
kind with no successor — so **the migration itself guaranteed the stall**: every work item that
predates `KEY_WINDOW` was a window that could end the drain for good.

**Fix.** The successor is a property of the close, not of the kind. `IndexWindowKind.successor`
maps `Charging → Charging`, `Battery → Battery`, `Fresh → Charging` (a capture pass is expedited,
unconstrained and `REPLACE`able, so it must not own the drain), and `of(null)` is `Charging`, not
`Fresh`. `WindowPlan.Follow` now names its `target` chain. `IndexScheduler.close()` is the single
close seam: it enqueues with `APPEND`, **awaits the `Operation`** (the database commit, not the
call), then reads the row back by id and returns `Successor(id, window, state)`. The worker logs
`bulk window successor window=… name=… id=… state=ENQUEUED delayMs=… streak=…`, so logcat and the
work database can be reconciled. If the row is not `ENQUEUED`/`BLOCKED`/`RUNNING` — the commit
failed, or the leaf was cancelled/failed, which makes `APPEND` produce a cancelled successor — the
worker returns `Result.retry()` instead of success, so *this* work stays `ENQUEUED`. That is the
invariant: a gate or continue close leaves one runnable successor, or the current work stays
scheduled.

**Watchdog.** `IndexWatchdogWorker` (periodic, 15 min, charging, `KEEP`) is the backstop for the
fourth stall. It binds `:ml` (starts the process, loads no model), reads one published
`RuntimeState` (whose `bulkRemaining` is the durable ledger count) and arms a window only when all
of: app not visible, consent on, not paused, `pending > 0`, and no window row in
`ENQUEUED`/`RUNNING`/`BLOCKED` across every chain. It arms exactly what `schedule()` would — the
charging chain always, the battery chain only when the policy allows — so it never invents a
window. `KEEP` plus that pre-check makes two triggers yield one window. It emits one line per run
(`index watchdog decision=enqueue reason=pending pending=22696 scheduled=0 armed=…`), and
`IndexScheduler.stop()` cancels it with the chains when consent goes off. It does not second-guess
thermal: a gated window is cheap and appends its own successor.

**Second finding, same file.** The battery request has required device idle since it was
introduced, and `OneTimeWorkRequest.Builder` throws `IllegalArgumentException: Cannot set backoff
criteria on an idle mode job`. Building the battery window with `setBackoffCriteria` therefore threw
*before any enqueue*: the battery chain was never created, and the throw escaped `schedule()` inside
the gateway's policy collector. The battery chain now keeps WorkManager's default backoff (it only
reaches it on a dead binder). This affects "Only while charging" turned off; it is not the cause of
the 09:36 stall, which ran the charging chain.

**Tests** (`:core:ml`, `work-testing` + Robolectric): `IndexSuccessorTest` asserts rows after a gate
close, a continue close, a capture-pass gate (successor on `luma-index-charging`, none on
`luma-index-fresh`), an unkeyed legacy row, completion/stop (none), a dead binder (no row),
`APPEND` onto a finished chain, and a cancelled chain (reported not committed);
`IndexSuccessorInWorkerTest` commits from inside a running worker and asserts the successor survives
its parent's success (threaded executor, because a synchronous one would measure the harness);
`IndexWatchdogTest` covers pending-with-nothing-scheduled, a second trigger, an existing window,
every refusing gate, the battery-chain policy, the log line, and consent-off cancellation.

**Device verification (pending — the phone was taken at 09:55 on 16 November 2026):**

1. Install `fix/drain-successor` and arm a keyed window:
   `adb shell am broadcast -n app.luma.gallery.debug/.DebugIndexReceiver -a app.luma.debug.BACKGROUND`
   (the debug receiver now arms through `IndexScheduler.indexFreshCapture`, so the row carries
   `KEY_WINDOW=fresh`; the old unkeyed request is gone).
2. Let it run until it closes on a gate (or `MAX_RUN_MS`), then pull the database:
   `adb exec-out run-as app.luma.gallery.debug cat no_backup/androidx.work.workdb > workdb`
   (`-wal`/`-shm` too) and query `WorkSpec`, `WorkName`, `Dependency`. Expect **two** rows for the
   target chain (or the same row `ENQUEUED` again) with state `0`/`1`/`4`, plus
   `bulk window successor … id=<that row>` in logcat.
3. Wait for the next `bulk loop start embed.image`; the gap from the close line must be **2–5
   minutes** (`delayMs=120000/240000/300000`), not 45.
4. Sample `databases/luma-ml.db` twice, ≥3 min apart:
   `select state, count(*) from ml_work_item where node='embed.image' group by state;` — `state=0`
   must fall.
5. Leave the device draining and record battery/thermal (`dumpsys battery`,
   `dumpsys thermalservice`) at both samples.

**Open, not fixed here.** This install re-seeded ~2.8k already-embedded assets as queued while
2,825 vectors remained. The progress display's lie about that is `fix/progress-truth` (cumulative
vectors); the wasted re-embedding belongs to the ledger seeding logic.

### Android froze the `:ml` process (11 November 2026, Pixel 9)

Two system behaviours explain the remaining stalls, and neither is an inference bug:

- **Cached-app freezer.** With the app hidden, `dumpsys activity processes` showed the `:ml`
  process `isFrozen=true` while an embedding was in flight: 0 % CPU, all 46 threads asleep, and
  the invoke completed only when Gallery was brought to the foreground. A WorkManager job in the
  app process does not unfreeze a separate service process on this build.
- **Binder-traffic kill.** The exit record said
  `EXCESSIVE RESOURCE USAGE / EXCESSIVE CPU USAGE Î“Ã‡Ã¶ excessive binder traffic during cached`.
  Four result streams (vectors, OCR, objects, faces) polled the runtime once a second for the whole
  background session. `AnalysisPaging` now backs off to 15 s when idle and `imageVectorUpdates`
  to 10 s, with 150 ms between drained pages.

Consequence: background indexing needs a foreground service for the duration of a bulk window
(promoting the existing quiet progress notification), or the platform will freeze the work no
matter what WorkManager reports.

**Implemented 12 November 2026.** `IndexingForegroundService` (app process, `dataSync`) is started
from `MainActivity.onPause` Î“Ã‡Ã¶ the last moment the app is still foreground, so an FGS start is legal
on Android 12+ Î“Ã‡Ã¶ and stopped from `onResume` and when the worker returns success. It does no work;
it keeps the UID out of the cached-process freezer so the bound `:ml` service stays runnable.
Device evidence: after the change the `:ml` process reports `prcp` (perceptible) instead of
`cch-empty`, and `EmbedImage invoke` continues while Gallery is hidden. Two related fixes:

- The whole-library plan is sent in 512-item pages with a 150 ms pause (`CoreMlGateway`), because
  Android also killed the app for "excessive binder traffic during cached" when ~92 pages went out
  as one burst.
- A closed engine (`IllegalStateException("not prepared")`) now releases the batch instead of
  failing the rows: a residency step-down or the debug bake-off had permanently marked 200 images
  Failed. Transient engine state is never a bad image.

The expedited-work flag tried first was wrong and crashed the app on launch: WorkManager rejects
any constraint other than network/storage on expedited work, and this window requires charging.

The GPU vision path is now the merged runtime, not a CPU-default experiment. Accelerator adoption is
persisted qualification on an exact artifact/backend/modality; the portable bundle remains the
fallback and nothing is mixed. Read
[01-state](../research/embedding-acceleration/01-state.md) for what runs and
[02-config](../research/embedding-acceleration/02-config.md) for the budgets; no speedup claim is
valid until the labelled retrieval gate passes. The 11 November bake-off remains historical evidence
in [gpu-embedding-2026-11-11.md](../development/gpu-embedding-2026-11-11.md).

## AI results on device (late 11 November 2026)

The runtime half of OCR, objects, people and model management is committed (`e1ad1f2`) and the
catalog/UI half in `d1bf179` / `6d1a227`. All four packs were downloaded and verified on the Pixel;
RF-DETR opened its documented split tensors (`A [1,3,384,384] Î“Ã¥Ã† [1,576,91]/[1,576,4]/[1,576,256]`,
`B [1,576,256]+[1,300,4] Î“Ã¥Ã† [1,300,4]/[1,300,91]`). Same-session catalog evidence:

- `media_vectors` 1,831 â”¬â•– `media_text` 49 â”¬â•– `media_objects` 1,099 rows over 726 photos â”¬â•–
  `faces` 212 â”¬â•– `persons` 10 â”¬â•– `face_clusters` 135.
- Ledger: `embed.image` 1,828 done, `detect.obj` 726, `detect.face` 454, `face.embed` 58,
  `ocr.latin` 110. Skips (`no_faces`, `not_texty`) are separate and never results.
- Face identities: a catalog transport bug decoded little-endian float32 as big-endian, so every
  identity was near-orthogonal (max cosine 0.16). After the explicit little-endian read, max cosine
  is 0.785 and median 0.569; the shipped clustering produced 10 unnamed people.

`refreshModels()` now rebuilds the DAG and always reconciles missing dependent rows, and face
clustering is catalog-side with a stable 0.57 cosine threshold. Still unqualified at that date: the
full 13.7k index, labelled identity/relevance quality, GPU/NPU parity and speed (CPU only then), an
unlocked UI walk, and full tests/lint/benchmarks. The 16 November GPU run supersedes the GPU half;
identity quality and the retrieval gate remain open.

## 15-16 November 2026 - one pinned space, one engine shape

> Design and invariants are owned by
> [`05-design.md`](../research/embedding-acceleration/05-design.md); budgets and identity by
> [`02-config.md`](../research/embedding-acceleration/02-config.md). This section is the feature
> summary.

`EmbeddingGemmaSlot` opens **one engine shape for both roles**. `Index` and `Query` are intent, not
two engine shapes: a text query encodes on the corpus producer's live engine, so the old
`vision=Cpu`/`text=Cpu` split no longer causes a close+reopen on the first query of every search.
A role decides which *space* a vector belongs to and which modality a call exercises. The
`abandoned`/`releasePending` machinery still prevents closing an engine with a native invoke in
flight, `EmbeddingRoleSwitchTest` asserts two engines are never open, and `EmbeddingPriority` lets a
waiting query preempt the bulk item loop at an item boundary inside a bounded wait.

Identity: `app.luma.core.ml.space` (pure JVM, in `:core:ml-scheduler`) records
`producer|backend|model|prep|dims`; the record is persisted at
`<noBackupFilesDir>/space/space.txt` (atomic temp+fsync+rename) and the mmap index carries the same
identity in `space.marker`. An append in any other space is rejected (`MixedSpaceException`), and an
unreadable/unknown space returns `Rebuilding`. The budgets, dtype tag and marker are owned by
[02-config](../research/embedding-acceleration/02-config.md); a budget or dtype change changes the
space and the node key together.

Accelerator loss pauses instead of degrading: the slot reports the role, `MlHost` persists `Paused`,
`EmbedImageExecutor` backs off for 30 s and claims no rows, and resume requires a fresh probe of the
same backend. Nothing reopens on CPU inside an accelerated space.

Merged into `main` and device-exercised on 16 November (GPU drain, query preemption); focused suites
are green. The full 23k index and the labelled retrieval gate remain open. See
`docs/architecture/ml-runtime.md` section 6.4 for the migration/debug commands.

### Multi-model acquisition preemption (19 November)

A bulk job may hold one model while acquiring its next dependency. Revocation must be
checked during acquisition retries and governor/lane-share waits, as well as before
quanta. Otherwise OCR can hold its detector forever while its recognizer waits for
memory, leaving interactive cutout with no evictable victim. The scheduler regression
reproduces a two-model wait and requires the interactive request to finish within five
seconds of virtual time. Pins are released by the job's existing checkpoint cleanup.

### Residency and People bootstrap repair (19 November follow-up)

Memory samples include measured private resident ML-process pages. The total model budget
credits at most the smaller of those pages and declared current residency, then adds signed
remaining system headroom. Virtual/swapped arenas are not credit; negative headroom still
forces reclamation. The existing device tier cap, UI reserve, margin and LMK penalty remain.
A sampled budget log reports declared/resident/available/threshold bytes in coarse buckets.
This replaces comparing all resident bytes to an additional-headroom-only allowance.

YuNet and ArcFace share the `people` scheduling group. A stage with actual pending work
inherits the maximum backlog depth of that group for majority-slice eligibility; an empty
stage earns no slice. Thus a few hundred face crops can run while the upstream detector
still has tens of thousands of images. Other groups retain independent accounting.
Transient pinned/lane-shared waits do not consume the permanent admission-deferral budget;
the former inverted flag parked ArcFace immediately after its slice was granted.

Background C3 model loading requires a real work window and a thermal pacing slot.
It cannot repeatedly compile/reload models while the worker is hard-paused for heat. C0 still loads outside background windows. OCR remembers
a rejected GPU artifact for the current process and uses its CPU path on subsequent reloads;
a changed artifact or new process can retry. This does not change the semantic corpus backend.

Memory exhaustion checkpoints/releases the batch with a 30-second retry instead of failing
individual photos. Other per-item failures remain isolated; batch logs aggregate bounded
exception/reason codes without source URIs. Existing terminal failures are not blindly reset.

Asynchronous loads now retain an admission reservation until native load completion or
failure, preventing two climbers spending the same headroom. Mapped protected holders
participate in the slice clock. Governor and lane-share waits hold no speculative pins;
queued bulk quanta poll revocation before native admission, without interrupting invokes.
Exceptions outside per-item isolation release/retry the batch and never fail all its photos.

LiteRT CompiledModels share a process-lifetime explicit Environment, also retained before
creating a LiteRT-LM engine. Model eviction closes tensor/model resources without destroying
the plugin-registration anchor. Either semantic role losing its accelerator pauses the
pinned space. Text/image query paths validate the post-invoke executing plan rather than
rechecking only the promised space. The isolated ML process can restart once per ten minutes
after accelerator loss; the journal remains paused and existing startup recovery re-probes
before resuming. No UI process/app-data reset occurs. Native lifecycle qualification is
recorded in the verification ledger rather than inferred from a configured backend.

### Moderate-heat liveness and indexing controls

At moderate measured status, a forecast between0.85 and1.0 paces heavy C3 lanes using
measured occupied time (10-30 percent duty near that boundary), including model loads.
A timer re-admits the next quantum after its cooling interval; individual native calls
are not interrupted. Measured SEVERE or forecast>=1.0 still refuses bulk work. This replaces
zero progress plus repeated five-minute gate successors at moderate heat. Frame/interaction,
consent, battery, saver, charging and memory gates remain. Cold-load cooling is bounded at60s.

Pause/resume is global across the ML queues. A tap publishes optimistic phase immediately;
ordered native acknowledgements settle it, and failure restores observed state. Counts stay
throttled to4Hz while phase/wait changes are immediate. Pause is persisted across ML restarts;
its RPC no longer scans skipped work. Resume unpauses durable queues before any library scan.
People Resume is an explicit foreground Finish-now request and restores the same work window;
Sources remains the quiet background resume. Neither shows a spinner or disables the toggle.
People/Sources failures show a short toast. Late replies from superseded taps cannot roll back
the newer intent. Foreground service startup does not overwrite a later Pause command.

The pause regression also exposed a fingerprint-loop checkpoint spin: fingerprinting now
waits on the same master pause signal at claim, asset and retry boundaries. Native Pause
no longer scans skipped roots, and background Resume no longer sets policy/scans the
library before clearing the flag. Pack-health startup only arms background work; it does
not clear user Pause. Acknowledged client pause commands are not replayed over newer
server/notification intent. The server persists pause before acknowledging it.
