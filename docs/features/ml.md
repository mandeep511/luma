# ML runtime (`:core:ml-scheduler`, `:core:ml`)

Design: [architecture/ml-runtime.md](../architecture/ml-runtime.md) (sections cited as §). Contracts: [architecture/contracts.md](../architecture/contracts.md). Models: [research/model-research.md](../research/model-research.md), [segmentation.md](../research/segmentation.md). Wiring checklist: [core/ml/WIRING.md](../../core/ml/WIRING.md). Status: written, not yet compiled, run or benchmarked. Every number is a target or a prior.

## 1. What it does
It runs every on-device model (EmbeddingGemma 2, YOLO26n, YuNet, ArcFace, EdgeTAM, BiRefNet_lite, MagicTouch) behind one scheduler in a separate `:ml` process. It sits above the kernel and makes sure inference never costs a frame (I1). Interactive work waits at most one bounded quantum (I2). No work is done twice and none is lost (I3). The gallery works with zero models (I5).

## 2. Entry points
| What | Where |
|---|---|
| `Ml` (§8): `run`, `stream`, `hint`, `enqueueBulk`, `coverage`, `state` | `core/ml-scheduler/.../api/Ml.kt` |
| `MlTask`, `MlResult`, `Partial`, `Hint`, `SupersessionKey`, value types | `api/Ml.kt`, `api/Types.kt` |
| `MlControl`: UI signals, `forget`, `setHidden`, pause, policy, bulk windows | `api/Control.kt` |
| Runtime (Conductor host, implements both) `MlRuntime` | `ml-scheduler/.../scheduler/MlRuntime.kt` |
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
- **DAG + ledger (§3, §1.6):** `fingerprint` -> `embed.image`, `detect.obj`, `detect.face` -> `face.embed`. `ocr.latin` is defined, but the DAG only includes nodes that have an executor. `node_key = H(node, model@ver, preproc, input digests)`, which gives early cutoff. Gates write `skipped` rows so coverage completes. The ledger (`ml_work_item`, `ml_asset`) is keyed by content fingerprint and uses 60 s leases. Two crash-attributed failures quarantine an item; three failed attempts mark it failed.
- **Vector index (§6, D4):** 256-D int8 with per-dimension scale, plus 256 sign bits, in 16k-row mmap'd segments. Search runs stage A (Hamming, top 2,000), stage B (int8·int8, top 200, emitted as the coarse partial), then stage C (fp32 query · dequantized int8). Hidden and dead rows are masked before scoring. The vectors act as a WAL: append, fsync once per batch, then commit to the ledger. On open, the index truncates to the ledger's highest committed `payload_ref`. Faces use a second 512-D index keyed `assetId << 8 | faceIndex`.
- **IPC (§12):** AIDL carries control messages only. Payloads use the `Wire` binary codec. Anything over 64 KB, such as masks or large scopes, moves through read-only `SharedMemory`. If `:ml` dies, in-flight requests fail with `Unavailable(Restarting)`, the client rebinds with backoff up to 8 s, and replays visibility, policy, pause, windows and hints.

## 4. Decisions & why

- **Indexing consent status:** `MlIndexingStatusSource` observes `SettingKeys.AiUnderstandEnabled` through `SettingsStore` independently of People consent. Visual/Text/Provenance coverage requires understanding; Faces coverage requires granted People consent. Status aggregates only enabled spaces: Faces-only indexing remains active when understanding is off, and declined/unanswered Faces cannot turn understanding off. With no enabled spaces the idle fallback waits for consent; otherwise it keeps the charger fallback. Explicit runtime phase/wait reasons win; enabled-space counts and the distinct, 250 ms throttle stay unchanged. This adapter never clears stored analysis or changes scheduler policy.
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
- `ObjectDetector` (YOLO26n tflite) and `MagicTouch` are not pinned yet (`PackFile.UNPINNED`), so they stay Absent. `ocr.*` and `Generate` return `NotSupported`.
- The fingerprint uses truncated SHA-256 over the §3.3 samples instead of xxh3_128. Switch before the first release, because every fingerprint changes.
- Segmentation and matte inputs are a stretched square resize, not an aspect-preserving letterbox. Masks are normalized to the full image (1024² final, 256² low-res partial).
- Not built yet: the NPU lane and calibration/parity (§4.6, so `CostModel` uses priors), `ExitHistory`-driven delegate disabling, face clustering, shadow-index migration, the query-vector disk cache (it is in RAM only), materialized chips, Compose signal modifiers, the dev overlay, and a UIDT download notification.
- `FinishNowService` hard-codes the 50% threshold text and uses the launch intent instead of `gallery://settings/understanding`.
- `bindService(BIND_NOT_FOREGROUND)` must be checked against B11 so that the LMK kills `:ml` first and the freezer doesn't freeze it.

## 9. Tests
| Where | Covers |
|---|---|
| `core/data/src/test/.../IndexingConsentStatusTest.kt` | Real catalog/status flow: independent understanding and Faces consent, live changes, enabled-space counts, runtime wait reasons and user pause |
| `core/ml-scheduler/src/test/.../ConductorSimulationTest.kt` | I2 preemption bound, Gesture stops bulk, supersession, coalescing and inheritance, EEVDF weights, duty cycle, charger rule, hint warm-up, kill -9 resume (zero lost, only the in-flight batch redone) |
| `.../GovernorTest.kt`, `ResidencyLedgerDagTest.kt`, `wire/WireTest.kt` | Hysteresis, caps, AIMD and bans, D2 policy; eviction value, pins and revokes, single-heavy; ledger leases and quarantine; DAG gates and early cutoff; codec round-trips |
| `core/ml/src/test/.../VectorIndexTest.kt`, `models/ModelsTest.kt` | Three-stage recall, exact filters, WAL truncation, masks across restarts; YuNet decode and NMS, Umeyama, pack verification |

Run: `./gradlew :core:ml-scheduler:test :core:ml:testDebugUnitTest`. All tests use the `fake/` harness (`Burner.Delay` for virtual time, `Burner.Spin` for real load on a device) and run without a phone.
