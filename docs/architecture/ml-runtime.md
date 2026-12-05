# Gallery ML runtime: architecture

Status: the numbered sections retain the 9 October 2026 design; they are not an implementation checklist. Runtime implementation exists. Current behavior and verification are owned by [ML feature](../features/ml.md), [project state](../project-state.md) and the [21 November audit](../research/people-indexing-audit-2026-11-21.md). Latency, size and bandwidth numbers are either publisher figures quoted in `../research/model-research.md` or arithmetic estimates, and each one says which. Android API levels marked *(verify)* must be checked against current reference docs before code depends on them.

Current contract (21 November): catalog11/ML3/wire12. Catalog visibility is authoritative over
bounded runtime ID pages; committed deletions invalidate runtime work. Unsupported videos have
named skips in image-only executors. Faces photo progress measures detection, not face learning.
Pause/Resume ACK publishes fresh phase. Standalone Finish-now owns a partial CPU wake lease only
while Running; WorkManager owns its workers' wake locks. RF-DETR shares the process LiteRT
environment. Measured native memory/admission churn remains unresolved; model opens do not prove
sustained GPU inference. The owner requested a documentation pause; continue via HANDOFF.

Read with: `../brief.md` (ambition), `../spec.md` (features, phases), `../research/android-performance.md` (frame/memory budgets), `../research/model-research.md` + `model-followup.md` + `segmentation.md` (artifacts), `search-people.md`, `wardrobe-research.md`.

**Model slots are model-agnostic.** The runtime schedules *slots* (`detector.object`, `detector.face`, `embedder.face`, `embedder.semantic`, `segmenter.encoder/decoder`, `detector.garment`, `ocr.*`, `generator`), each with a declared backend, signatures, input size, output contract and calibrated cost. Candidates such as Ultralytics YOLO26 (detect/seg/face variants), RF-DETR(-Seg), InsightFace/ArcFace, SFace, EdgeTAM/EdgeSAM/MobileSAM and RMBG-2.0 plug in without touching the scheduler. The project is personal and non-commercial, so AGPL and non-commercial weights are acceptable; license is not a design constraint here.

---

## 0. Thesis

The Linux scheduler is excellent at what it can see: runnable threads, nice values, cgroups, load. It cannot see what makes this app feel instant. It doesn't know that a new keystroke makes the last query embedding worthless, that a finger just touched the grid, that a segmentation encoder costs 3 ms on one phone's NPU and 200 ms on another's GPU, or that the user's next screen is the editor. **We can't beat the kernel at its own job. What we can do is give it less work and better hints.** The runtime is a scheduler that knows the app's semantics, sitting above the OS scheduler. It decides *what work exists*, *when it runs*, *where it runs* (which accelerator) and *what stays in memory*. Then it hands the kernel a small, well-labelled set of threads.

Five invariants. Every mechanism below exists to enforce one of them:

| # | Invariant | Enforced by |
|---|---|---|
| I1 | **Inference never steals a frame.** While the app is visible, no ML work is allowed to compete with the UI or RenderThread for the CPU, the GPU or memory bandwidth in a way that pushes frame time past its deadline. | Frame governor (§4), GPU ownership rule (§2.4), quantum caps (§1.4) |
| I2 | **Interactive work waits at most one bounded quantum.** Any interactive request starts within `Q_mode` of being submitted, whatever background work is running. | Cooperative preemption at quantum boundaries; batch sized to fit `Q_mode` (§1.4, §5) |
| I3 | **No work is done twice, and no work is lost.** | Content-keyed results + DAG early cutoff (§3); idempotent ledger with WAL vectors (§1.6) |
| I4 | **Memory is a budget, not a hope.** | Residency manager with admission control, not reactive OOM handling (§2) |
| I5 | **The gallery is fully usable with zero models.** | All AI is additive; every feature has a non-ML or partial-coverage state (§9) |

---

## 1. Job model

### 1.1 Architecture at a glance

```mermaid
flowchart LR
  subgraph Features
    S[Search] ; V[Viewer / Find similar] ; E[Editor / tap-to-segment] ; P[People] ; W[Wardrobe] ; IX[Indexer]
  end
  Features -- "run / stream / hint / enqueueBulk" --> API[Ml facade]
  API --> CON[Conductor\nsingle-threaded actor]
  SIG[Governor\nframe · thermal · battery · memory · lifecycle] --> CON
  CON <--> RES[Residency manager]
  CON <--> LED[(Room ledger\nml_work_item)]
  CON --> L1[GPU lane\n1 in flight] & L2[NPU lane\n1 in flight] & L3[CPU-big lane] & L4[CPU-little lane] & L5[Decode/IO lane] & L6[Net lane]
  L1 & L2 & L3 & L4 --> BK[Backends: LiteRT CompiledModel · LiteRT-LM · ML Kit · Tesseract/OpenCV JNI · Cloud]
  L5 --> DAG[Per-asset analysis DAG + shared decode]
  BK --> RC[(Result store\ncontent-keyed)]
  RC --> VX[(Vector store\nsegments, mmap)]
  CON -. Perfetto tracks / counters .-> OBS[Tracing + dev overlay]
```

The **Conductor** is a single-threaded actor: one coroutine on a dedicated thread, driven by events. It keeps per-class priority queues and makes every admission decision. Lanes never choose work for themselves. When a lane goes idle it asks the Conductor for its next quantum, so every decision is made in one place with the full picture (frame mode, memory, thermal state, what is resident). Each decision is O(log n) over the queue heaps, and the Conductor never touches tensors.

### 1.2 Priority classes

| Class | Meaning | Examples | Deadline semantics | Allowed lanes (app visible) | Preempts |
|---|---|---|---|---|---|
| **C0 Interactive** | A user is waiting, and the result will be on screen in the next few hundred ms | Query embed per keystroke; SAM decoder on tap; "Find similar" ANN; segmentation encoder when the mask/subject tool opens | Hard-ish deadline, scheduled EDF within the class; may *degrade* (smaller dims, CPU fallback, partial result) to meet it | Any lane, including GPU in a frame-gap slot | Everything below at the next quantum boundary |
| **C1 Visible** | Results for things on screen or one gesture away | Index the photos in the settled viewport; viewer neighbours ±2; face boxes for the open photo; re-rank of visible search results | Soft, ordered by *distance from the viewport* (recomputed when scrolling settles) | NPU, CPU-big, CPU-little; GPU only when Still (§4) | C2–C4 |
| **C2 Speculative** | Predicted, and may be wasted | Segmentation encoder on the dwelt-on photo *only where calibrated cheap* (NPU, ≤ 30 ms; §10); query vectors for likely chips; detector boxes for point-to-find on the current photo | No deadline. Has a **waste budget** (§10) | NPU, CPU-little; never GPU while visible | C3–C4 |
| **C3 Bulk** | Library work the user has asked for | Initial index of 50k+ photos; incremental index of new captures; face embedding; OCR | Throughput-oriented; virtual-time fair across streams | CPU-little/NPU while foreground and Still; any lane in background | C4 |
| **C4 Opportunistic** | Maintenance that only makes sense when it is nearly free | Model-upgrade reindex; full SHA-256 for exact-duplicate candidates; HDBSCAN re-cluster; vector segment compaction; calibration re-runs | Runs only in a *maintenance window*: charging + (screen off or app backgrounded) + thermal headroom < 0.5 | Any lane | none |

Ordering rules:

- **Between classes:** strict priority at admission. Bulk deliberately has no aging: it *should* starve while the user is busy. Starvation is fixed by providing idle windows, not by letting bulk climb in priority. Its progress guarantee comes from §4's duty-cycle windows and from WorkManager runs.
- **Within C0:** earliest deadline first. A C0 job can carry `deadline = now + 120ms`.
- **Within C1:** smallest viewport distance first. A scroll-settle event re-sorts the queue in place without rebuilding it.
- **Within C3:** EEVDF-style fairness across *streams* (embedding, faces, OCR, garments, dedupe). Each stream has a weight `w`. When a quantum finishes, the stream's virtual runtime advances by `measured_cost / w`. The scheduler picks the eligible stream (lag ≥ 0) with the earliest virtual deadline `vruntime + expected_quantum / w`. This stops a 50k-photo embedding backlog from starving the 2k-photo face pass, and weights can change at runtime. Example: when the user opens People and faces is not finished, faces' weight goes ×4. That gives a visible boost with no new class.

### 1.3 Supersession, coalescing, promotion, inheritance

These four rules account for most of the perceived speed:

1. **Supersession.** A job can carry a `SupersessionKey` such as `search.query` or `editor.segment(assetId)`. Submitting a new job with the same key cancels queued older jobs *immediately*. A running older job is marked `abandoned`: its in-flight invoke finishes, because LiteRT can't be interrupted mid-invoke, but its result is dropped and none of its later quanta run. With structured concurrency this happens on its own: `collectLatest` cancels the old coroutine, and that cancellation is the supersession.
2. **Coalescing (singleflight).** Jobs whose *result key* is the same, `(contentFingerprint, node, modelVersion)`, share one execution and many waiters. Viewer, People and Indexer all asking for the face embeddings of asset X cause one computation.
3. **Promotion.** If a C3 job for asset X is already queued and the user opens X, the job moves into C1 or C0 and keeps whatever partial DAG state it has.
4. **Priority inheritance.** This is the kernel's PI-mutex idea applied to the DAG. "Find similar" (C0) on X needs X's image vector, and that vector is sitting in the bulk pipeline. Every node X's vector depends on inherits C0 for the duration. The inversion also covers *resources*. If a bulk model occupies the memory a C0 model needs, the bulk job is parked (or checkpointed), the model is evicted, and the C0 model loads. If a bulk invoke holds the GPU, the cost is bounded by I2's quantum cap.

### 1.4 Quanta and preemption points

LiteRT invokes can't be preempted. The **quantum** is therefore the scheduling atom: one bounded, non-interruptible step.

| Quantum kind | Typical bound | Notes |
|---|---|---|
| `Decode` | 5–40 ms CPU | `ImageDecoder` with a target size; a JPEG decoded with DCT sample size is cheap; HEIF can be slow |
| `Preprocess` | 1–5 ms | libyuv/NEON resize, letterbox, normalize into a pooled buffer |
| `Invoke(model, sig, batch)` | **sized to fit `Q_mode`** | Batch size chosen so that the predicted p95 is ≤ `Q_mode` (§5) |
| `InvokeSegment(model, k)` | ≤ `Q_mode` | Heavy models exported as *k sequential subgraphs* (segmentation encoder on GPU-only phones, where it takes ~110–600 ms; local DiT chunks) so there are preemption points between layer groups. Intermediate activations stay in a pooled buffer while parked |
| `Post` | 1–3 ms | NMS, crop geometry, normalization, quantization |
| `Commit` | 1–5 ms | One Room transaction plus a vector WAL append (§1.6) |

**The preemption-latency SLO:**

```
worst-case start latency of a C0 job ≈ max over in-flight lanes of remaining(quantum) + own load
Q_mode = { Gesture: 0 (no C2–C4 admitted at all), Animating: 8 ms, Still: 30 ms, Background: 250 ms, ScreenOff: 1000 ms }
```

Every quantum carries a *predicted* duration taken from the device profile (§4.6). The Conductor admits a C2–C4 quantum only if `predicted_p95 ≤ Q_mode`. A model that can't produce a quantum that small on any available lane (an unsegmented heavy encoder, say) is simply not run in that mode. Quanta that overrun their prediction are counted. A model whose p99 overrun exceeds 1.5× is re-profiled and its batch is shrunk.

Parking versus checkpointing:

- **Park:** keep coroutine state and pooled buffers in RAM. Resuming is free. This is the default for short interruptions such as a touch.
- **Checkpoint:** persist progress, release the buffers, and let the model become evictable. This happens when the residency manager needs the memory or the interruption lasts more than 10 s. Bulk work is per-asset, so a checkpoint is just "these assets are committed". Only segmented heavy jobs (local generation) checkpoint mid-item, and diffusion latents are small enough to write per step.

### 1.5 Job lifecycle

```mermaid
stateDiagram-v2
  [*] --> Queued
  Queued --> Blocked: model Absent / dependency pending
  Blocked --> Queued: model ready / dep done
  Queued --> Running: admitted quantum
  Running --> Queued: quantum done, more quanta (yield point)
  Running --> Parked: preempted at boundary
  Parked --> Running: re-admitted
  Parked --> Checkpointed: memory reclaim / long pause
  Checkpointed --> Queued
  Running --> Done
  Queued --> Cancelled: superseded / scope cancelled
  Running --> Abandoned: superseded mid-invoke (result discarded)
  Running --> Failed: error (retry policy)
  Failed --> Queued: attempts < N
  Failed --> Quarantined: attempts >= N or crash-attributed
```

### 1.6 Durable progress (Room)

Only bulk and opportunistic work is durable. Interactive and speculative jobs live in memory only, because they mean nothing after process death.

```sql
-- One row per (asset, DAG node). This is the work ledger AND the result index.
CREATE TABLE ml_work_item (
  asset_fp      BLOB    NOT NULL,   -- content fingerprint (§3.3)
  node          TEXT    NOT NULL,   -- 'detect.obj', 'embed.image', 'face.embed', 'ocr.latin', ...
  node_key      BLOB    NOT NULL,   -- hash(model_id@ver, preproc_ver, input node_keys) — §3.4
  state         INTEGER NOT NULL,   -- queued/running/done/failed/quarantined/skipped
  skip_reason   TEXT,               -- 'model_absent', 'no_faces', 'not_texty', 'too_small', ...
  attempts      INTEGER NOT NULL DEFAULT 0,
  lease_until   INTEGER,            -- ms; a crashed runner's lease expires
  payload_ref   INTEGER,            -- vector seq#, blob id, or NULL
  updated_at    INTEGER NOT NULL,
  PRIMARY KEY (asset_fp, node)
);
CREATE INDEX ml_ready ON ml_work_item(state, node) WHERE state = 0;
```

- **Idempotence:** a result is identified by `node_key`. Running the same item again overwrites the same row with an identical payload.
- **Vectors are a WAL, Room is the commit point.** The vector bytes are appended to the segment file (fsync batched once per quantum, never per item). The Room transaction then sets `payload_ref = seq` and `state = done`. On recovery, any segment tail beyond the highest committed seq is truncated. A crash can therefore never produce a vector that Room doesn't know about, or a row that points at missing bytes.
- **Leases:** a runner sets `lease_until = now + 60s` when it claims an item. Once a lease expires, the item can be claimed again (after process death, a WorkManager restart, and so on).
- **Skip semantics (truthful coverage):** `skipped` is not `done`. A gate skip (`not_texty`, `no_faces`) or an unreadable asset is *resolved* for scheduling, but only a `done` row is evidence that a photo was understood. `model_absent` is a deferral, not a resolution: when that slot's pinned files are verified on disk again, `MlRuntime.rearmSkippedWork()` moves exactly those rows back to `queued` and keeps every other reason intact. Re-arming runs at runtime start, after a pack download callback (`refreshModels`) and on policy changes. The ledger exposes the same rule through `requeueSkipped(node, reasons)`.
- **Crash attribution (poison pills):** before each `Invoke`/`Decode`, the runner writes the asset fp and backend id into a 4 KB mmap'd *flight recorder* file. A dirty mmap page survives a native SIGSEGV that kills the process. At startup, `ApplicationExitInfo` (API 30) separates LMK, crash and ANR exits. An item that was in flight during a native crash gets `attempts++`. After 2 crash-attributed attempts it becomes `quarantined`. If the same *delegate* crashes on 3 different assets, that delegate is disabled for that model and the model falls back to CPU (§9).

---

## 2. Residency manager

### 2.1 States

```mermaid
stateDiagram-v2
  direction LR
  Absent --> OnDisk: download+verify (Net lane)
  OnDisk --> Mapped: mmap flatbuffer (≈0 ms, file-backed clean pages)
  Mapped --> Prepared: create CompiledModel / interpreter; XNNPACK packing (CPU) — ms..s
  Prepared --> AccelResident: GPU/NPU buffer upload, program/compile cache load
  AccelResident --> Hot: warm-up invoke; arenas allocated
  Hot --> AccelResident: drop arenas (cheap)
  AccelResident --> Prepared: free accelerator memory
  Prepared --> Mapped: destroy instance
  Mapped --> OnDisk: munmap
```

The *cost* of moving up the ladder is measured per device at calibration (§4.6). The *size* of each state is measured as PSS plus accelerator memory. Two LiteRT features make the lower states very cheap and need to be designed in:

- **Mapped weights are reclaimable.** A model loaded from a file via mmap sits in clean, file-backed pages. Under pressure the kernel drops those pages without killing us and pages them back in on use. "Mapped" therefore costs almost nothing, and we keep every downloaded model Mapped while it is in use.
- **Persistent compile caches.** Use the XNNPACK weight-cache file, so packed CPU weights are file-backed and mmap'd and not private dirty. Use the GPU delegate's serialized program cache and NPU AOT-compiled model caches. Together these turn Prepared → AccelResident from seconds into tens of milliseconds on a warm cache *(verify per backend version)*. The caches are keyed by `(model hash, runtime version, Build.FINGERPRINT)` and invalidated on OS update.

### 2.2 Budget

`getMemoryClass()` measures the Java heap, and it is the wrong number. Model weights and activations are native and GPU memory. The budget is derived as follows:

```
tierCap        = table by ActivityManager.MemoryInfo.totalMem:  ≤4GB: 320 MB  | 6GB: 700 MB | 8GB: 1.1 GB | ≥12GB: 1.8 GB   (initial, tune)
dynamicCap     = availMem − threshold − uiReserve(150–250 MB) − safety(10% availMem)
mlBudget       = min(tierCap, dynamicCap) × lmkPenalty
lmkPenalty     = 0.7 for 24 h after an ApplicationExitInfo REASON_LOW_MEMORY while ML was resident, else 1.0
```

- **Pressure sensing.** From API 34, the `onTrimMemory` levels `RUNNING_*` are deprecated *(verify exact delivery)*. Only `UI_HIDDEN` and `BACKGROUND` are dependable, so we don't wait for warnings. We sample `getMemoryInfo()` (a binder call) at ≤1 Hz while ML is active, plus once before every Prepared+ transition. We also read `/proc/pressure/memory` (PSI) where SELinux allows it, best-effort.
- **Accounting.** Each model state records measured bytes: `Debug.getPss`, native heap delta, and GPU memory from the `dumpsys meminfo` graphics/GL categories during calibration. Admission works from *declared* sizes, not hopes.
- **Activation and buffer pools** belong to the budget too: preprocess buffers, batch input tensors and decoded variants. They are fixed-size slab pools (§3.2), so their total is known.

### 2.3 Eviction: cost-aware, predictive

Before loading a model, the manager checks whether the budget allows it. If not, it evicts by lowest *retention value*:

```
value(m) = P(use of m within horizon H | current screen, hints)  ×  reloadCost(m, fromState → Hot)  /  bytes(m, state)
```

This is GreedyDual-Size-Frequency with a predictive probability. `P(use)` combines:

1. **Pinned leases.** A feature holding `ml.hint(...)` or an active job pins the model with P = 1 while the lease lasts.
2. **Screen-transition Markov model.** A local count matrix over screens (All → Viewer → Editor ...), plus "which model was needed within 5 s of entering screen S". The user's own habits produce the probabilities. It lives on-device and costs a few KB.
3. **Bulk plan.** Bulk work that is queued and admissible in the current mode adds P(use) for its model.

Eviction steps down one state at a time. First drop arenas (Hot → AccelResident). Then accelerator memory, then the instance. The weights stay Mapped as long as possible, because getting them back is nearly free.

**Exclusive leases.** Local image generation, and the segmentation encoder on 4 GB GPU-only devices, take an *exclusive lease*. Everything else steps down to Mapped, C2–C4 are paused, and the lease holder gets the whole budget. When the lease is released, residency is restored lazily as demand returns, not eagerly.

**A climb never holds the model lock while it waits.** `acquire()` serialises per model so two jobs cannot open the same engine twice, but the lock protects the *transition*, not the wait. Three waits happen outside it, because each can last longer than the budget allows a user-visible encode to wait:

- **Admission.** Bulk (C2+) loads are refused while the phone is visible with no bulk window, and by the thermal gate. A refused bulk climb parks before taking the lock (polling the governor's own `loadRefusal` predicate), so the C0/C1 load a query needs can still climb. Without this, one `embed.image` batch parked inside the lock starved the text encoder for a whole session: the encoder stayed at Mapped, `EmbeddingGemma.open` never ran, and every query reported *Preparing*.
- **Memory.** `NoRoom` waits for a `residency.changed` event outside the lock, for the same reason: another job may need only a lower level of the same model.
- **Level target.** A text query acquires `Prepared` (the engine is open), not `Hot` (warm-up paid). On a tight budget the last 87 MB of Hot can be refused indefinitely while another pinned model holds the budget; requiring it turned a working encoder into a permanent *Preparing*.

A frame-overrun lane ban is a 10 s penalty (`GovernorConfig.laneBanNanos`), not a latch: the documented Still→Gesture→Still release needs a scroll, and a user who stops touching the screen never provides one.

### 2.4 Accelerator contention

| Accelerator | Owner while app is visible | ML usage rule |
|---|---|---|
| **GPU** | **The renderer (HWUI/RenderThread, Compose).** Mobile GPUs give no dependable fine-grained preemption between our compute and our own frames. | C0 only, and only as *frame-gap slotting*. Submit right after RenderThread has queued the frame, provided the predicted GPU time ≤ `vsyncPeriod − lastFrameGpuDuration − 2ms` (from `FrameMetrics.GPU_DURATION`). Otherwise use CPU/NPU. C1 is allowed on GPU when the app is Still. C2–C4 never while visible. |
| **NPU** | No UI contention | The preferred bulk lane where calibration shows it is correct and fast. One in flight. Shared with other apps through the vendor driver, so contention shows up as measured latency variance. |
| **CPU-big** | UI thread, RenderThread and thumbnail decode | C0 and C1 only. XNNPACK at 2 threads for C0. |
| **CPU-little** | Mostly free | C1–C4 bulk at nice +10, 1–2 threads. ADPF hint session with `setPreferPowerEfficiency(true)` (API 35, *verify*) to steer it toward efficient cores. `sched_setaffinity` via JNI is an experiment, not something to depend on. |

Thread-priority detail: in Linux the nice value is per thread, and new threads inherit their creator's. XNNPACK/pthreadpool workers therefore get the priority of the thread that *creates the instance*. So bulk instances are created on the bulk lane thread, and C0 instances on the C0 lane thread. When the same model serves both, it is one instance with two thread pools or two signatures (§5), and that is decided per model at calibration *(verify that pool inheritance behaves this way on our LiteRT version)*.

The C0 lane runs at `THREAD_PRIORITY_FOREGROUND`, never at display priority, and has its own ADPF hint session with a target duration equal to the job's quantum. That lets the governor ramp the clock for the 15 ms query embed without boosting the whole app.

### 2.5 Predictive preloading

These are the hints features emit, and what each one warms:

| Signal (emitted by UI) | Warms | Typical lead time gained |
|---|---|---|
| Finger **down** on the Search FAB (not up) | Text encoder → Hot; recent-query vectors | ~80–150 ms (press duration) + transition |
| Search sheet open animation starts | Filter bitmaps for the default scope; int8 shard pages touched | Transition (~250 ms) |
| Viewer opened, dwell > 400 ms | C2: detector boxes for point-to-find; prefetch ANN neighbours for "Find similar"; segmentation encoder **only if** its calibrated lane is NPU-cheap (≤ 30 ms) and P(edit) is high | The user's whole thinking time |
| Viewer long-press, or Edit pressed-down | Segmentation encoder → Prepared/Hot; image pre-downscaled to encoder input (EdgeTAM 1024²) on the decode lane | Press + editor transition |
| Mask/subject tool opened (`segmentation.md` trigger) | Encoder runs as C0 on its calibrated lane; on GPU-only phones it runs as segmented subgraphs, starting *after* the tool transition settles | Tool transition |
| Explore → People | Face-stream weight ×4; cluster view materialized | — |
| Wardrobe builder open | Garment-embedding search warm; cutout textures prefetched | — |

The API is `ml.hint(Hint.X)`, which returns an `AutoCloseable` lease with a TTL (default 3 s, renewable). A hint only ever *raises* P(use). It never forces a load that would break the budget.

**Load admission (15 November 2026).** Model loads are infrastructure, not user-visible quanta, so
the governor admits them whenever a bulk window is open or the app is hidden — *and* whenever the
job needing them is interactive (C0), visible (C1) or started by a hint. Gating every load on a bulk
window deadlocked Search: a foreground query opens no window, so the text encoder could never climb
past `OnDisk`, the query waited until its deadline, and cancel/retype repeated forever. Bulk loads
still wait for a window. Keep this asymmetry: a load that a visible request is waiting on must be
admissible on its own, or the feature simply never runs.

**Compiled engine prep (15 November 2026; merged 16 November).** `EmbeddingGemmaSlot` opens
LiteRT-LM with the budgets, activation dtype and prep marker owned by
[`02-config.md`](../research/embedding-acceleration/02-config.md). `null` resolves to FLOAT16 on GPU,
which the model card forbids: the activation range overflows fp16 and returns NaN or silently
degraded embeddings. The compiled-artifact cache is keyed by the verified model hash, the prep
marker, the dtype tag, the runtime version and the backend pair, so a targeted artifact, a budget
change or a dtype change never reuses the wrong kernels; `EmbeddingPrep.marker()` is the single
source of the budget string. If a reopen after the old engine was closed fails (CPU fallback,
watchdog recovery), a `needsRecovery`/`needsPortableRecovery` flag makes the next item retry the
reopen instead of failing `not prepared` for the rest of the session.
`EmbeddingRole`/`pinnedTo` name the index and query intent, but both roles resolve to **one engine
shape** and share the live engine; a query is served at a fair turn and bounded wait rather than
parking the corpus producer.

---

## 3. Per-asset analysis DAG

### 3.1 The graph

One decode feeds every model. The DAG for each asset is static per app version and is instantiated lazily: a node runs only when some consumer needs it and its gate passes.

```mermaid
flowchart TD
  FP[fingerprint\nsize+head/mid/tail xxh3] --> D[decode once @ max needed size\nImageDecoder target size, DCT downscale]
  TH[(existing grid thumbnail\n≥ 512px disk cache)] -. "reuse if ≥ needed size" .-> V
  D --> V[variants from one buffer\nlibyuv: 64px · 224/S_e · 640 letterbox]
  V --> H[dHash/pHash 64px\n≈free]
  V --> Q[quality: sharpness/exposure\nfixed-scale, no NN]
  V --> E[embed.image\nEmbeddingGemma vision]
  V --> O[detect.obj\nslot: YOLO26n / RF-DETR]
  V --> F[detect.face\nface+landmarks]
  E --> T{texty?\nscreenshot flag OR text-probe cosine OR OCR-hint class}
  T -- yes --> R[ocr.*\nBitmapRegionDecoder tiles @ native res]
  F -- "faces ≥ min px, quality gate" --> A[align 112px crops]
  A --> FE[face.embed\nslot: ArcFace / SFace]
  FE --> CL[cluster.assign\nonline, constraint-aware]
  O -- "person box & asset in wardrobe scope" --> GD[detect.garment\nslot: fashion detector]
  CL -- "wearer = user cluster" --> GD
  GD -- "garment + person boxes as prompts" --> SE[seg.encode\n1 per image\nEdgeTAM/MobileSAM]
  SE --> SD[seg.decode × N\nbox-prompted, multimask]
  SD --> GM[garment.mask\n∩ wearer person mask\npersisted as RLE/alpha]
  GM --> GE[garment.embed\nmasked crop → Gemma vision]
  O -- "≤ k salient boxes (lazy)" --> RE[region.embed]
```

Rules:

- **Box-prompted masks, never "segment everything".** Background garment and subject masks are produced as detector box → segmentation decoder prompt. That is 1 encoder call plus N decoder calls (~2–60 ms each) per image, with the detector class attached. Garment masks are intersected with the wearer's person mask to cut wrong-owner pollution. Layered clothes keep the multimask outputs for the review tray. On NPU phones this is cheap. On GPU-only phones (encoder ~110–600 ms) the node is gated to charging/idle windows and to photos containing the selected person. The encoder embedding is **never persisted** (≈8–12 MB fp16 per image); only the resulting masks are.
- **Cascade gating.** Cheap nodes decide whether expensive ones run. OCR runs only on "texty" assets. Face embedding runs only when faces ≥ minimum size pass the quality gate. Garment segmentation runs only for photos with the user's cluster *and* inside the wardrobe scope. A gate that decides "no" writes `state = skipped, skip_reason = ...`, so the asset is never re-evaluated until a gate input changes.
- **The cheapest decode is the one the grid already did.** If the disk thumbnail cache holds a variant ≥ the needed input size (Gemma's vision input `S_e` is model-declared, a few hundred px), use it. There is no ML decode at all for the embed/detect/hash path. Only OCR and garment masks need native resolution, and they decode *regions* (`BitmapRegionDecoder`) and never the whole frame.
- **Decode lifetime.** The decoded buffer for an asset lives only until the last scheduled consumer *in this pass* has run. If the next consumer's model isn't resident (bulk on a low-RAM device), we **do not** hold the bitmap waiting for it. The node runs in a later pass from the thumbnail or a re-decode (re-decode costs about 10–40 ms; a held bitmap costs memory nobody budgeted). This is the `model-followup.md` rule ("do not load every model simultaneously to save one decode") stated precisely.
- **Pass planning for bulk.** The bulk planner groups assets by *which models they need next* and runs a *model-major* sweep. With the detector resident, it runs detect over the next 256 assets. Then embed. Then faces. That turns model swaps from O(assets × models) into O(models) per window. With every model co-resident (≥8 GB), it runs *asset-major* with a shared decode. The planner picks whichever has the lower predicted cost (swaps × reloadCost vs. decodes × decodeCost).

### 3.2 Buffers

There is one slab pool per variant size: 64², 256², 640², `S_e`², and the face crop size. Buffers are direct `ByteBuffer`s or `AHardwareBuffer`s (the latter so GPU input needs no copy where the delegate supports it). Pools are sized by `maxBatch × lanes`. There are no `Bitmap` allocations per asset on the ML path, which means no GC churn that could pause the UI thread.

### 3.3 Content fingerprint

SHA-256 over 50k photos at ~4 MB means reading ~200 GB, which is not acceptable for a cache key. Instead:

- **`fp` =** `xxh3_128(fileSize ‖ first 64 KB ‖ 3 × 16 KB at 25/50/75% ‖ last 64 KB)`. That is ~176 KB of I/O per asset. It is stable across moves, renames, MediaStore re-IDs and SAF aliases, so the same bytes reached by two paths share results (the Fossify #440 class of bug).
- A **full SHA-256** is computed only in C4 for assets that share a `(size, fp)` with another asset, which is the exact-duplicate pipeline.
- The asset → fp map is cached by `(source id, item id, revision/generation, size, mtime)`, so the fingerprint is recomputed only when the item revision changes.

### 3.4 Versioned keys and model upgrades

`node_key = H(node_id, model_id@version, preproc_version, node_key(inputs…))`. This is a build-system action key: Bazel/Shake semantics for a photo library.

- **Model upgrade = key change.** Only nodes downstream of the changed model become stale. Upgrading the face detector doesn't touch Gemma image vectors.
- **Early cutoff** (from Shake). If an upgraded upstream node produces *equivalent* output for an asset, downstream keys are recomputed from the *output digest* and not the version. Equivalent means: same boxes within IoU ≥ 0.95, same class set. In that case face embeddings, crops and clusters are reused. A detector point release then usually re-runs only the detector.
- **Incompatible vector spaces** (a new embedding model, backend or prep budget): exactly one space is active. A migration binds the target's own index directory, re-seeds the ledger under the new node key and reports `Rebuilding`; the old space keeps serving until publication, and rollback keeps its files. A query is only ever ranked inside the published space (`SpaceGate`); two spaces are never compared or merged. Raw scores across spaces are not comparable. The migration progress is visible ("Improving search: 31,200 / 52,000").
- **People survive upgrades.** Clusters are re-derived for the new face space, and user constraints (named IDs, must-link, cannot-link and manual tags from `search-people.md`) are *migrated as constraints*, not as vectors. They are then applied to the new clustering before it becomes visible.

---

## 4. Frame- and system-aware governor

### 4.1 Signals

| Signal | Source | Rate | Used for |
|---|---|---|---|
| Interaction mode | Compose: `isScrollInProgress`, touch-down/up from a root `pointerInput` observer, rail scrub, pinch, editor drag | Event-driven | `Gesture` mode: **immediately** stops admission of C2–C4, *before* any frame drops (feed-forward) |
| Frame activity | `MlFrameFeedback`: the UI's single `FrameCollector` (`Window.OnFrameMetricsAvailableListener`) → `UiSignal.FrameActivity`, ≤10 Hz | Per frame while frames are produced | `Animating` vs `Still` (no frame produced for 250 ms) |
| Frame health | The same callback → `UiSignal.FrameOverrun(now − total, now)`, ≤5 Hz | Per overrunning frame (rate-limited) | Feedback: frame overrun while ML ran → shrink `Q_mode`, halve bulk batch (AIMD), blame the lane |
| Thermal | `PowerManager.getThermalHeadroom(10)` (API 30; ≤1 call/s or it returns NaN); `addThermalStatusListener`; `getThermalHeadroomThresholds` (API 35, *verify*) | ≤1 Hz while ML is active; 0 otherwise | Bulk duty cycle; lane choice; pausing |
| CPU/GPU headroom | `SystemHealthManager` CPU/GPU headroom (API 36, *verify*) | ≤1 Hz | Optional refinement of lane admission on Android 16 |
| Power | `BatteryManager` (charging, level), `isPowerSaveMode`, `isDeviceIdleMode`, standby bucket | Broadcast | Window eligibility |
| Memory | §2.2 | ≤1 Hz | Admission |
| Lifecycle | `ProcessLifecycleOwner`, screen on/off | Event | Execution context |

The UI-side half of frame activity and frame health is one callback: the app's `FrameCollector` (already the single `OnFrameMetricsAvailableListener` per window) forwards every produced frame to `UiSignal.FrameActivity` (≤10 Hz) and every missed deadline to `UiSignal.FrameOverrun` (≤5 Hz) through `MlFrameFeedback`. The listeners run regardless of the telemetry level, because they are scheduler input rather than recording; without them `mode()` never leaves `Still`, which is the most permissive mode (C3 duty-cycled, C2 speculation on).

### 4.2 Modes and admission

```
Gesture    : C0 only. C1 queued (runs on settle). Bulk lanes parked at the next boundary.
Animating  : C0; C1 on NPU/CPU-little with Q=8ms; no GPU except C0 frame-gap slots.
Still      : C0, C1, C2 (if waste budget allows), C3 at duty cycle d; Q=30ms.
Background : (app not visible, process alive) C3/C4 any lane, Q=250ms — only inside a WorkManager/FGS execution context (§4.4).
ScreenOff  : as Background, Q=1000ms, larger batches.
```

There is **hysteresis**: return to Still only after 250 ms with no frames *and* 150 ms after the last touch-up. Fling deceleration counts as Gesture until it rests. When the user scrolls in bursts, bulk work doesn't flap between paused and running.

**Bulk duty cycle in the foreground:** `d = clamp(1 − (headroom − 0.5)/0.35, 0, 1) × (charging ? 1 : 0.5) × (powerSave ? 0 : 1)`. Within each 1 s window, bulk runs for at most `d × 1 s` of lane time. This keeps the phone cool even during long still periods, such as the user reading a photo. For an open C3 work window, forecasts between 0.85 and 1.0 pace heavy lanes by measured occupied time, with a timer-based cooling interval (capped at 60 seconds after a cold load). This avoids permanent starvation at measured MODERATE status. Measured SEVERE or forecast at/above 1.0 stops C3. C1/C2 retain the conservative 0.85 forecast gate; C0 admission is unchanged.

### 4.3 Reactive feedback

Feed-forward handles the predictable cases (touch, scroll). Feedback catches the rest. If a frame overruns while any non-C0 quantum overlapped it, the governor:

1. records `(lane, model, batch)` as the suspect,
2. halves that stream's batch (multiplicative decrease) and drops `Q_mode` for the lane by 25% for 30 s,
3. after 3 suspect overruns in 10 s, bans that lane for non-C0 work until the next Still → Gesture → Still cycle.

When a bulk quantum overlaps no overrun, batch grows by +1 (additive increase) up to the largest compiled batch shape. This is TCP congestion control applied to frame time.

### 4.4 Execution contexts on Android 14–16

| Context | When | What runs | Constraints |
|---|---|---|---|
| **In-process, app visible** | Normal use | Everything, per mode | Visible app; no quota |
| **In-process, recently backgrounded** | First ~5 s after leaving | Finish in-flight quanta, checkpoint, park | Cached-app freezer (Android 14+ on most devices) will freeze us; never rely on bg CPU without a job |
| **WorkManager `IndexWorker`** | Default bulk path; runs quietly, and posts a low-importance determinate `understanding` notification only while the app is not visible and work is actually running | C3/C4 batches until `onStopped`; `getStopReason()` logged | Allowed windows: the **first full index** requires charging (`requiresCharging`); after it completes, top-up and incremental indexing also runs on battery at or above the user threshold (default 50%; `batteryNotLow` plus a level check), with battery saver off, thermal ≤ moderate and the device idle; runtime ~10 min per execution; standby bucket and Android 16 job-quota rules apply (quota is consumed even when an FGS is held). Each execution claims leases, runs, commits, exits cleanly |
| **Expedited work** | "Index photo just captured so I can search it" when app is closing | ≤ few assets | Expedited quota; falls back to normal |
| **`mediaProcessing` FGS** (API 35) | *Explicit, user-initiated only*: the user taps "Finish now" (or starts an equivalent explicit long run). During the first full index it runs only while charging; afterwards while charging or at or above the battery threshold | C3 bulk | Must be started while the app is in the foreground; 6 h per 24 h timeout; the progress notification with Pause specified in `docs/design/notifications.md` §5.1. It is never started by default and never a silent permanent scanner (spec, D2) |
| **Generation job** | User-initiated local generation | Segmented DiT quanta | In-app; if user leaves: pause+checkpoint latents, or `mediaProcessing` FGS under same rules |

The Conductor is the same in all contexts. The worker *hosts* it: `IndexWorker.doWork()` = `conductor.drainBulk(until = stopSignal)`. There is no second scheduler.

### 4.5 Doze, power saver, low battery

- Doze / device idle: we run only inside WorkManager maintenance windows.
- Power saver, or battery < 20% and not charging: C2 and C3 off. C0 stays on, and C1 is limited to visible items.
- The index status explains the pause only where the user looks for it (Search coverage line, Explore → Index). Background indexing is silent while the app is visible; when the user leaves the app during an active WorkManager window it posts the quiet determinate `understanding` notification and removes it on return, pause or completion. That notification is not an FGS and never interrupts. There are no other indexing notifications.

### 4.6 Calibration benchmark

A calibration runs on first model use and again after a model, runtime or OS fingerprint change. It runs C4 (charging + idle) where possible. Otherwise it runs lazily per model, with the C0 path using CPU while the GPU/NPU candidate is calibrated in the background.

For each `(model, signature, lane, batch ∈ compiled shapes)` it measures:

1. Init cost for each residency transition (cold and warm cache).
2. Invoke p50/p95/p99 over 20 runs after 3 warm-ups, at the current thermal state (recorded).
3. Peak PSS and accelerator memory delta.
4. **Numerical parity** against a CPU reference on 8 bundled golden inputs. Embeddings need cosine ≥ 0.995 and detection needs box IoU ≥ 0.9. *A delegate that is fast but wrong is disabled.* This guards against the documented delegate correctness gaps.
5. Energy proxy, where `PowerMetric`-class hardware counters exist (often they don't, so this is optional).

The output is a `DeviceProfile` row keyed by `(Build.FINGERPRINT, model sha, runtime version)`. Lane preference per model = argmin over correct lanes of `p95 latency` for C0, and of `energy-or-latency × contention penalty` for bulk. Total budget is about 30–60 s, chunked into quanta like any other job. It is pre-emptible and resumable.

---

## 5. Batching

| Path | Batch | Why |
|---|---|---|
| C0 query/text embed | 1 | Latency only |
| C0 segmentation decoder (tap) | 1, re-runs per tap with the cached encoder output | ~ms; prompt points can be added in the same call |
| C1 visible indexing | 1–4 | Small; latency matters for "results arrive while I look" |
| C3 bulk embed/detect/face | **Dynamic, from compiled shapes {1, 4, 8, 16}** | Chosen per quantum: largest `b` with `predicted_p95(b) ≤ Q_mode` and `buffers(b) ≤ free budget`, then AIMD-adjusted (§4.3) |

Mechanics:

- **Static shapes.** GPU and NPU delegates prefer static shapes, and resizing tensors re-allocates. We export **multi-signature models** (`embed_b1`, `embed_b8`, ...) that *share one weight set*. Changing batch size then means changing signature, with no reload and no duplicated weights. The CPU path can resize, but it also uses fixed shapes to keep arenas stable.
- **Continuous refill (vLLM-style).** Each bulk quantum refills its batch from the head of the stream queue. Items with different gates don't block one another.
- **Piggyback.** A C0 request for model M arrives just as a bulk batch for M is about to launch on the same lane. If `predicted(b) ≤ C0 deadline`, the C0 item takes slot 0 of that batch. That avoids a second instance and a context switch. Otherwise, normal preemption applies. This matters most on 4 GB devices, where M can't have two instances.
- **No padding waste.** Partial batches use the largest compiled shape ≤ queue length, not padding.
- **Text vs. vision** are separate signatures and separate queues. Query text is never batched with captions.

Throughput intuition (arithmetic only): if 440M vision takes ~100–175 ms per image on a flagship (publisher figures are for text+vision short signatures), then a 50k-photo initial index is about 1.5–2.5 h of pure single-image invoke time. Batching, NPU and model-major passes should cut this, and decode and DB work add to it. That is why first-run indexing is a *charging/overnight* activity, with priority ordering (recent → favourites → viewed → rest) so it is useful within minutes.

---

## 6. Vector index

### 6.1 Sizing

| Corpus | Count (target) | Space |
|---|---|---|
| Image vectors | ≤ 250k assets (+ video keyframes) | Gemma 768D native, Matryoshka 128/256/512 |
| Region vectors | ≤ 3 per asset, lazily → ≤ 750k worst case, typically ≪ | Gemma |
| Garment vectors | ≤ 50k | Gemma (masked crop) |
| Face vectors | ≤ 200k faces | Separate face space (ArcFace-class 512D or SFace 128D, per slot) |

### 6.2 Decision: tiered flat scan, not a graph index

At these sizes, brute-force scans of quantized vectors that fit in RAM beat HNSW/IVF. The deciding factors are exact filtering and simplicity.

```
Stage A  binary  : sign(256D Matryoshka) → 32 B/vector. 250k → 8 MB resident. Hamming via NEON vcnt.  → top 2,000
Stage B  int8    : 256D symmetric int8, per-vector scale → 256 B/vector. 250k → 64 MB, mmap. SDOT.   → top 200
Stage C  rerank  : 768D (or 512D) fp16 from disk, mmap, 200 random reads ≈ 300 KB.                    → final order
```

Arithmetic estimate: stage A streams 8 MB and stage B touches ~0.5 MB, so this is single-digit ms on a big core at the ~10 GB/s order of streaming bandwidth. Even a *full* int8 scan without stage A is 64 MB, about 5–10 ms with 2 threads. **Search-as-you-type is therefore bounded by query embedding (~tens of ms), not by the index.**

Why not the alternatives:

| Option | Memory overhead | Filters (person/date/folder/locked) | Insert/delete | Verdict |
|---|---|---|---|---|
| **Tiered flat (chosen)** | 0 beyond vectors | **Exact.** The SQL predicate becomes a Roaring bitmap that is ANDed into the scan | Append / tombstone bit | Fits ≤ ~2M vectors; predictable; privacy-correct |
| HNSW | ~M×2×4 B/vector graph (M=16 → ~128 B) + random access | Post-filter degrades recall badly with selective filters | Deletes are painful | Escape hatch for >2M region vectors only |
| IVF-PQ | Small | Per-list filtering, recall drop | Needs training, retrain on model change | Same escape hatch |
| sqlite-vec | Vectors in SQLite pages | Good | Good | Viable fallback; slower scans than raw mmap'd columns. Benchmark it as the "boring" baseline |
| ObjectBox HNSW | — | — | — | Avoid: a second database and native dependency for a problem flat scan already solves |

**Exact filtering is a privacy requirement.** Locked, excluded and permission-revoked assets must never appear, not even as a ranking side-effect. With flat scans, the visibility bitmap is ANDed into Stage A, so those vectors are never scored at all.

### 6.3 Storage layout

- **Segments:** append-only `vec/<space>/<model@ver>/seg-NNNN.{bin,i8,f16}` with a column per stage, fixed row stride and `rowid → asset_fp` in Room. Each segment holds ~16k rows. A **tombstone bitmap** handles deletes and revocations, and C4 compaction rewrites segments that are more than 20% dead.
- **Resident set:** stage A bits are resident for all spaces in use. Stage B is mmap'd and lets the kernel page it in. The search-sheet hint (§2.5) touches the pages. Stage C is cold.
- **Disk budget:** at 250k assets, binary 8 MB + int8 64 MB + fp16 768D 384 MB, or fp16 512D 256 MB. Stage C dimension is **user decision D4** (default: 512D fp16, chosen once recall@10 has been measured against fp32).
- **Hybrid retrieval (from `search-people.md`):** ANN candidates are fused with OCR FTS5 and metadata hits by RRF, and every hit keeps a *reason* ("Text contains...", "Visually similar").
- **Progressive results:** the API streams stage A → B → C results as successive `Partial` emissions. A preview grid can paint from stage B within one frame and then settle quietly. Following the spec, tiles under the finger are never reordered after interaction has started.
- **Faces:** a separate space with an online nearest-centroid assignment (C1/C3) that honours cannot-link constraints. A full constrained re-cluster (HDBSCAN / Chinese-whispers class) runs in C4 and is shown as a *staged* proposal, never a silent reshuffle.

### 6.4 Space identity, roles and migration (15 November 2026)

A vector is only meaningful with its producer. `VectorSpace` (`core/ml-scheduler/.../space/VectorSpace.kt`)
records `producer | backend | model | prep | dims`; the same map with a different backend or prep
budget is a different space. On device, CPU↔GPU is deterministic drift (zero sign flips, L2 norm
exactly 1.000000) and **mixing spaces moves top-k boundary results at rank 6–7 without an error**.
The gate for a backend is retrieval agreement, not cosine: cosine can pass while the ranking differs
([04-failures](../research/embedding-acceleration/04-failures.md)).

Wiring:

| Concern | Where |
|---|---|
| Identity type, record, transitions, guard, journal | `app.luma.core.ml.space` (`VectorSpace.kt`, `SpaceGate.kt`, `SpaceJournal.kt`, `VectorSpaceStore.kt`) |
| Durable record | `<noBackupFilesDir>/space/space.txt`, atomic temp+fsync+rename, read by **both** processes |
| Index header | `<index dir>/space.marker`, written before the first row; a mismatched append throws `MixedSpaceException` |
| Executors | `EmbedImageExecutor` (index role, vision stage) and `AndroidTaskExecutor` (query role, text stage); both share the live engine |
| Catalog | `media_vectors.model` is the space's store id; the adopted CPU space keeps the legacy id `embeddinggemma2-e301f74d-256`, every other space is `…@<marker>` |

**Roles are intent, not shapes (15 November 2026).** Index and Query resolve to the same engine shape
(`text=<accel>, vision=<accel>`, or both CPU), so a text query encodes on the corpus producer's live
engine: no park, no 4.9 s close+reopen on the search path, no second ~0.5 GiB model. A role decides
only which *space* a vector belongs to and which modality a call exercises. The bulk item loop yields
at item boundaries when a query is waiting (`EmbeddingPriority`), and a query is served inside a
bounded wait instead of waiting for the whole batch; an invoke already in flight is never cancelled.
A genuine engine-shape change (a debug override, or a CPU corpus whose query must stay CPU) still
reopens only when no native invoke is in flight, and two engines never exist at once.

**Refusals.** Semantic ranking is allowed only when the record is `Active` *and* the active space
equals the space the query vector belongs to. A CPU text vector under a GPU corpus, a region query
whose vision is pinned to CPU, or a `Rebuilding`/`Paused` record all return
`UnavailableReason.Rebuilding`, which the catalog maps to `SearchUnavailable.Rebuilding` — the UI
says "rebuilding", never "no results". Lexical, file-name and OCR search ignore this record.

**Migration.** `SPACE_MIGRATE` (debug) persists `Rebuilding` + target *before* the index header is
re-tagged, then bumps the semantic node key (the space marker is part of `versionOf`) so the ledger
re-seeds every asset under the new key. The re-seed is the ledger's own (`WorkLedger.reseedRoots`,
asset-ordered, bounded pages), so the drain starts even if no app-issued plan arrives. Batches drain in
ledger order; the migration cursor advances only after the batch's vectors and ledger row are durable
(`MlRuntime.onBulkCommitted`), so a crash replays one batch instead of skipping it and a re-embedded
asset tombstones its previous row instead of duplicating. Rows are written to the catalog tagged with
the target store id but **inactive**, so the old space stays complete and searchable-on-rollback;
`SPACE_COMPLETE` flips the active store id in one write and the catalog activates it. `SPACE_UNDO`
returns to the old space; `SPACE_DROP_OLD` (`FlatVectorIndex.deleteInactive()`) is the separate,
explicit drop of the old rows.

One honest cost: the image node's output digest changes with its vectors, so downstream nodes keyed on
it (OCR, objects) are re-seeded too. Their work is idempotent and unchanged in content, but it is
recomputed once per space migration and must be counted in the drain estimate.

**Crash and undo.** `SPACE_UNDO` (and startup recovery for a migration that crashed before its first
durable batch) restores the old active space, re-tags the index header and re-seeds the old node key,
so no queued target row can ever be produced in the old space. Undoing writes no vectors and deletes
no rows: the old catalog rows are the corpus throughout, and search is available again immediately.
Only `SPACE_DROP_OLD` deletes anything, and only when the owner has validated the new space. A
fresh install adopts an empty CPU space; migrating that empty corpus costs one GPU pass and nothing
else, but indexing done on CPU *before* the switch is wasted work (not a second GPU drain) — so the
rollout should choose the index backend before the first large drain.

**Three invariants the device runs added (15 November, revised 16 November).**

1. *The node key qualifies the version only for a space that is not the adopted CPU corpus.* The
   plain v8 upgrade keeps the old key, so the completed rows stay done; a migration changes the key
   and re-seeds. Qualifying unconditionally re-embedded the whole library on CPU at ~17 s/photo
   (`embed.image` dropped from 1,034 done to 21 and queued 23,088 on device) — the exact waste this
   design exists to avoid. Guard: `spaceVersionToken` / `SpaceVersionTokenTest`.
2. *The per-asset identity marker (`ml.image.identity:<id>`) moves only at publication.* It is the
   marker the readers join on, so re-pointing it while draining would hide the old corpus from
   rollback. Ingestion writes it only for a published store; `FlatVectorIndex.publish` re-points it
   for that store in the same transaction as the activation, and only for assets that have a row in
   it.
3. *A stale-key comparison uses the key the DAG is producing.* `requeueStaleKeys` must be given the
   same `versionOf` as the runtime DAG (`spaceVersionOf`), not the slot's bare version. On a
   tokenised (GPU/NPU) active space the bare version never equals a committed row's key, so every
   launch requeued the whole `embed.image` corpus; the following migration resume re-keyed it to the
   token, leaving every row `Queued` under the correct key. Measured across relaunches: done
   2,789 → 16 → 9 while every row kept one unchanged token key and 2,825 vectors stayed in the
   active space. A re-seed is result-aware: a vector present in the write space with a committed
   ledger row for the current fingerprint is adopted, never re-embedded. Guards:
   `RoomLedgerStaleKeyTest`, `LedgerReseedTest`.

**Accelerator loss.** If the index backend disappears (invoke watchdog, init failure, fallback), the
slot reports the role that owned it, the host persists `Paused`, and indexing stops: no CPU reopen
appends to the same space. Resume happens only after a fresh probe shows the same backend available.

**Prep budgets are part of the identity.** The values, dtype and marker are owned by
[`02-config.md`](../research/embedding-acceleration/02-config.md); changing either budget changes the
marker, the node key and the space - never a silent reuse of old kernels or old vectors.

*Device status: merged and device-exercised on 16 November; the full-corpus retrieval gate is open.
See [`01-state.md`](../research/embedding-acceleration/01-state.md).*

---

## 7. Observability

**Perfetto.** Every quantum gets an `androidx.tracing` async section on a named track per lane (`ml/gpu`, `ml/npu`, `ml/cpu-big`, `ml/cpu-little`, `ml/decode`), named `class:node:model@b{batch}`. Counters (`Trace.setCounter`) record queue depth per class, resident bytes per model, `Q_mode`, governor mode, thermal headroom, bulk batch and duty cycle. A Perfetto capture of a fling then shows frames and ML lanes on one timeline, which makes I1 something we can check rather than assert.

**Dev overlay** (debug builds plus a hidden Labs toggle):

```
┌ ML ─ mode STILL  Q 30ms  therm 0.41↑  batt 78% ⚡  budget 612/700 MB ┐
│ gpu   ▕██░░░░░░░░▏ C0 embed.text b1 14ms                           │
│ npu   ▕████████░░▏ C3 embed.image b8 27ms   (d=0.8)                 │
│ cpu-L ▕███░░░░░░░▏ C3 face.embed b4                                 │
│ queue C0:0 C1:12 C2:3 C3:41,233 C4:paused                            │
│ res   gemma-tv Hot 431M · det Prep 18M · face Map · seg Map          │
│ last preempt 6.1ms p99 11ms · overruns 0/1k · waste C2 14%          │
└──────────────────────────────────────────────────────────────────────┘
```

**Metrics (local only, exportable as a debug bundle with no media paths or face data):**

| Metric | Why |
|---|---|
| Preemption latency (touch-down → last non-C0 quantum ends) p50/p99 | Proves I2 |
| Frame overrun with and without overlapping ML, per lane | Proves I1, tunes `Q_mode` |
| C0 end-to-end latency per task (submit → first `Partial`, → final) | User-felt speed |
| Model loads per hour by transition; reload cost paid | Thrash detection for the eviction policy |
| Speculative hit rate; wasted ms (C2 + abandoned C0) | Tunes speculation |
| Bulk throughput (assets/min), energy proxy per 1k, thermal integral | Background cost |
| Quarantined items, delegate fallbacks, LMK exits with ML resident | Robustness |

---

## 8. Kotlin API

```kotlin
/** The one entry point features use. UI-process singleton (Metro, `@SingleIn(AppScope::class)`); a client of the Conductor in the `:ml` process (§12). */
interface Ml {
    /** One result. Cancelling the caller's coroutine cancels/abandons the job (structured concurrency). */
    suspend fun <R> run(
        task: MlTask<R>,
        priority: Priority = Priority.Interactive,
        deadline: Duration? = null,            // EDF within class; drives degrade policy
        supersede: SupersessionKey? = null,    // newer job with same key cancels older
    ): MlResult<R>

    /** Progressive results (e.g. ANN stage A→B→C, OCR tiles, generation previews). */
    fun <R> stream(task: MlTask<R>, priority: Priority = Priority.Interactive,
                   supersede: SupersessionKey? = null): Flow<Partial<R>>

    /** Declare intent: "I'm about to need X". Raises P(use); never forces over budget. */
    fun hint(hint: Hint, ttl: Duration = 3.seconds): HintLease   // AutoCloseable, renewable

    /** Durable, resumable library work. Idempotent: re-enqueue is a no-op for done items. */
    suspend fun enqueueBulk(plan: BulkPlan)

    fun coverage(space: IndexSpace): StateFlow<Coverage>      // "Search ready for 8,240 of 12,300"
    val state: StateFlow<RuntimeState>                         // for overlay & settings
}
```

`Coverage` separates `done` (real inference output), `failed`, `skipped`, `pending`, and the
verified `model` presence. `understood` is `done` only; `complete` is the scheduling predicate
(`done + failed + skipped >= total`) and must never be shown as "every photo is understood".

```kotlin
enum class Priority { Interactive, Visible, Speculative, Bulk, Opportunistic }

sealed interface MlTask<R> {
    data class EmbedText(val text: String, val dims: Int = 256) : MlTask<Vector>
    data class Search(val query: Query, val scope: Scope, val k: Int = 200) : MlTask<RankedHits>
    data class Similar(val asset: AssetId, val region: NormRect? = null, val scope: Scope) : MlTask<RankedHits>
    data class Detect(val asset: AssetId, val kind: DetectKind) : MlTask<List<Detection>>
    data class SegmentPrepare(val asset: AssetId) : MlTask<SegSession>       // runs/reuses encoder
    data class SegmentPoint(val session: SegSession, val prompts: List<Prompt>) : MlTask<Mask>
    data class Ocr(val asset: AssetId, val scripts: Set<Script>) : MlTask<TextLayout>
    data class Generate(val request: GenRequest, val target: GenTarget) : MlTask<GenResult> // local|cloud
}

sealed interface MlResult<out R> {
    data class Ok<R>(val value: R, val degraded: Degradation? = null) : MlResult<R>
    data class Unavailable(val reason: UnavailableReason) : MlResult<Nothing> // model absent, scope, device
    data class Failed(val error: MlError) : MlResult<Nothing>
}

sealed interface Hint {
    data object SearchLikely : Hint
    data class ViewerDwell(val asset: AssetId) : Hint
    data class EditorLikely(val asset: AssetId) : Hint
    data object PeopleOpen : Hint
    data object WardrobeBuilder : Hint
}
```

Compose usage. The UI layer emits signals, and features stay declarative:

```kotlin
// Root: feed interaction mode to the governor (touch-down is feed-forward, before any frame).
Modifier.mlInteractionSignals(governor)                    // pointerInput observer, no consumption
LazyVerticalGrid(state = gridState, modifier = Modifier.mlScrollSignal(gridState)) { … }

// Search: per-keystroke embedding with supersession. collectLatest == supersession.
LaunchedEffect(Unit) {
    snapshotFlow { query.committedText }                   // ignore IME composing spans
        .distinctUntilChanged()
        .collectLatest { q ->
            ml.stream(MlTask.Search(Query.Text(q), scope), supersede = SearchQuery)
              .collect { partial -> results = partial.merge(results, anchorUnderFinger) }
        }
}

// Search FAB: warm on press-down, not on click.
Modifier.pointerInput(Unit) { awaitEachGesture { awaitFirstDown(); ml.hint(Hint.SearchLikely) } }

// Viewer: dwell → speculative encoder so tap-to-segment in editor is instant.
LaunchedEffect(assetId) { delay(400); ml.hint(Hint.ViewerDwell(assetId)).use { awaitCancellation() } }
```

Contract for feature authors:

1. Never call a backend directly. All inference goes through `Ml`.
2. Pass IDs and regions, never `Bitmap`s. The runtime owns decode and buffers.
3. Choose the *lowest* priority that is still correct, and always set `supersede` for anything driven by user input.
4. Handle `Unavailable` and `degraded` in UI states (spec state checklist).

---

## 9. Failure and edge handling

| Failure | Detection | Response |
|---|---|---|
| Native OOM / LMK risk | Admission check fails; `availMem` below threshold; `onTrimMemory(UI_HIDDEN/BACKGROUND)` | Never "try and catch": refuse admission and step residency down (§2.3). On `UI_HIDDEN`: drop C2, all arenas and accelerator memory of idle models. On `BACKGROUND`: everything to Mapped. Java `OutOfMemoryError` in preprocessing → release pools, retry once at a smaller batch |
| LMK kill while ML was resident | `ApplicationExitInfo.REASON_LOW_MEMORY` on next start | `lmkPenalty` 0.7 for 24 h; 2 such exits in a week → device switches to *single-heavy-model mode* |
| Process death mid-bulk | Expired leases; WAL tail beyond the committed seq | Truncate WAL tail, re-claim leases, continue. Nothing is redone that was committed, and nothing is lost that wasn't |
| Native crash on a specific asset or delegate | Flight recorder + `REASON_CRASH_NATIVE` | Quarantine the asset after 2 crashes. 3 distinct assets crashing on one delegate → that delegate is disabled for that model on this fingerprint, and the CPU fallback is re-calibrated |
| Model not downloaded / partial / corrupt | Residency `Absent`; SHA mismatch | Jobs go `Blocked`, they don't fail. Features show their non-ML state (metadata and OCR search still work). Download on the Net lane with HTTP range resume, verify, then atomic rename. Never block browsing (I5) |
| GPU delegate unsupported or wrong | Calibration init failure or parity failure | Use NPU if it passes parity, else CPU XNNPACK. On CPU-only low-end devices, C3 runs only in charging windows |
| NPU vendor driver variance | p99/p50 > 3 during calibration or in the field | Demote NPU for C0 (keep it for bulk), re-calibrate after an OS update |
| 4 GB device | `totalMem` tier | *Single-heavy-model mode*: ≤ 1 model above Mapped besides small ones (<30 MB). Queries use the **text-only 165 MB package** (shared vector space with the 440M vision package; *verify cross-package cosine ≥ 0.99 on our query set before relying on it*). "Find similar" for indexed photos needs **no model at all** (stored vector → ANN). Segmentation uses the low-end slot (MediaPipe Interactive Segmenter, CPU) unless the main encoder calibrates acceptably. No local generation |
| Thermal emergency | Status ≥ `SEVERE` | C0 only, on the lowest-power correct lane. Interactive tasks use degraded variants (fewer dims, smaller input) and report `degraded` |
| Permission revoked / SD removed | Source catalog events | Tombstone the affected rows in the visibility bitmap *immediately* (privacy). Keep the vectors for reconnect per spec policy. Cancel queued jobs for those assets |
| Storage full | Write failure / `StorageManager` free-space checks | Stop C3/C4 writes, keep results already committed, show the index-status state. Shrink stage C first |
| Superseded work storm (fast typing) | Wasted-ms metric | Supersession already bounds it. Additionally, IME composing text never triggers embeds, and a C0 queue depth of at most 1 per key is enforced |
| Cloud generation failure / offline | Net errors | Exact collage and cutouts remain (spec). The module self-heals where it can (retry, queued resume) and otherwise asks before switching provider (`generation-providers.md` §4.2). Uploads only after the one-time disclosure |

### 9.1 One copy and one download per pinned version

Weights are large enough that duplicate handling is a correctness issue, not housekeeping. The
runtime has exactly one live pack root (`filesDir/models`; `models-next` exists only during a
verified update) and one download per pack: `ModelDownloadWorker.enqueue` uses unique work
`luma-model-<pack>` with `ExistingWorkPolicy.KEEP`. A retry resumes the same `.part`; a file with a
matching `.ok` marker is never fetched again; a marker from another revision invalidates the old
bytes so the new revision replaces them instead of being appended to. Diagnostics, Settings and the
workers all open the same root, so a second manager cannot create a second copy.

Host tooling follows the same rule. `ml/scripts/download_models.py` fetches each Hugging Face file
once into `ml/.model-cache/` (keyed by repo + resolved commit + path) and hard-links it into
`ml/models/<name>/`; a changed `--out` or a wiped `ml/models` reuses the cache. Tests do not size
fixtures from `ModelCatalog` and never write to the machine temp root: the convention plugins point
`java.io.tmpdir` at `build/test-tmp`, and model tests use kilobyte artifacts through the injected
constructor seams. Historical leaks are reclaimed with `pwsh tools/clean-test-temp.ps1 -Apply`.

---

## 10. Making AI feel instant

1. **Zero-inference interactions wherever possible.** "Find similar" for an indexed photo is a vector lookup (~ms). Point-to-find on a detected box uses its stored region vector if one exists. The only C0 inference left is the one that is truly new: the query text, or a newly drawn region.
2. **Per-keystroke query embedding with supersession.** Embed on every *committed* word or pause ≥ 120 ms, not on IME composing text. Metadata and OCR FTS hits paint on the same frame. Semantic hits follow progressively (A → B → C).
3. **Query-vector cache.** A disk LRU (~5k entries × 512 B) of normalized query vectors. Recent queries, People names, saved collections and the suggestion chips ("screenshots", "receipts", "food", "documents", "pets") are vectors already. Re-typing a query runs no inference.
4. **Materialized "likely queries".** For the suggestion chips and saved live collections, keep top-k result lists that are updated *incrementally*: each newly indexed vector is scored against ~50 standing query vectors (50 dot products per asset, negligible). Tapping a chip is then a lookup.
5. **Speculative viewer analysis.** After 400 ms of dwell, run in C2: detector boxes for point-to-find and the ANN neighbours for "Find similar". The segmentation encoder runs speculatively **only** where calibration puts it on an NPU at ≤ 30 ms (EdgeTAM on recent Snapdragon NPUs is published at ~3–9 ms) *and* the user's transition model says editing is likely. Everywhere else it stays lazy, as `segmentation.md` recommends: it starts on mask-tool entry or long-press, and never on photo open or during scroll. The embedding is held in RAM for the current image only (~8–12 MB), so opening the editor and tapping an object needs only the decoder.
6. **Viewport-first indexing.** When the user scrolls into an unindexed region and settles, those assets jump to C1. The coverage line under Search counts up in place, so the user sees the gallery learning where they are looking.
7. **Fresh-capture indexing.** A `ContentObserver` sees a new camera photo. While the app is foreground it is indexed at C1, otherwise as expedited work. "Search for the photo I just took" works.
8. **Idle maintenance windows (C4).** Charging + screen off + cool: compaction, re-clustering proposals, duplicate hashing, model migration, calibration. In the morning, People shows "12 suggested merges to review", not a spinner.
9. **Speculation has a waste budget.** C2 may spend at most 15% of the ML lane time used by C0+C1 over the last 10 minutes, and it is auto-disabled per hint type when the hit rate falls below 20%. Speculation therefore can't silently cost battery.
10. **Anytime results everywhere.** Every C0 task can emit a useful `Partial` before it finishes. Search shows the stage-B order, segmentation shows the low-res mask upsampled, OCR shows the first tile's text, and generation shows step previews. Perceived latency becomes time-to-first-useful-pixel.

---

## 11. Heavy models

**Segmentation** (slots per `../research/segmentation.md`). Primary: **EdgeTAM** image mode (1024² input; Qualcomm-published NPU encoder ~3–9 ms, community LiteRT GPU on Pixel 8a ~110–220 ms; decoder ~2–60 ms). Fallback: MobileSAM. Low-end slot: MediaPipe Interactive Segmenter (CPU, ~130–210 ms whole pipeline, stateful `setImage`/segment). EdgeSAM is a further candidate for the same slot.

- **Encoder.** It runs lazily when the mask/subject tool opens (C0) or after a long-press, with the speculative exception in §10. On NPU it is a single small quantum. On GPU-only phones it is exported as segmented subgraphs and runs after the tool transition settles. Its output is kept in RAM for the **current image only**, keyed by `(asset_fp, revision, source size)`, and dropped on editor exit or `UI_HIDDEN`. It is never written to disk.
- **Decoder.** C0, batch 1, one call per tap, box or stroke. Prompt coordinates are mapped back through the editor's non-destructive transform stack. Its lane is chosen by calibration: the research notes that MobileSAM's decoder cross-attention fails on the GPU delegate, so a CPU decoder is a normal outcome. Once the encoder output exists, a tap should show a mask in about one frame.
- **Background masks.** These follow §3.1: detector box → decoder prompt. Masks are persisted as RLE/alpha with the item, never as embeddings.
- **Calibration caveats from the research.** NPU failures in LiteRT can silently fall back to CPU, so calibration asserts on *measured* latency and the reported accelerator, not on the requested one. Timings must include output readback, because async `run()` timing understates latency. Per-op numeric issues (NaN in large reductions, rank-3 attention on GPU) are exactly what the §4.6 parity check catches.
- **Reference device.** The primary test phone is a Google Pixel 9 (Tensor G4, 12 GB RAM), so Qualcomm NPU figures above do not apply to it. Validate the LiteRT GPU delegate and Google's Tensor NPU path first; keep the Qualcomm numbers as a second-vendor comparison only.
- **4 GB devices.** If the main encoder can't run within an exclusive lease at acceptable latency, use the low-end slot.

**Local image generation** (experimental, device-gated). This uses the chunked-graph approach from the Z-Image LiteRT conversion: sequential residency of DiT chunks from mmap, one chunk equals one quantum, and an exclusive lease. Between chunks the job checks the governor. If the user scrolls the grid, it parks. Latents are checkpointed to disk per step, so process death costs one step. It never runs concurrently with face or bulk indexing on <12 GB devices. It is only offered where calibration predicts a finish time the user accepts (shown before starting).

**Cloud generation.** This runs on the Net lane: no compute contention, but the same supersession, cancel, consent-preview and provenance rules apply. Providers, fallback and offline behaviour are in `generation-providers.md`. The job record stores the uploaded crop hashes and settings for reproducibility (from `wardrobe-research.md`).

**Opaque backends** (ML Kit OCR, Tesseract). We route their executors through our lanes where the API allows it (ML Kit recognizer options accept an `Executor`). We treat each call as one coarse quantum with a measured duration, and admit these backends only in modes whose `Q_mode` covers their p95. OCR tiles bound the duration.

---

## 12. Process topology

ML and AI work runs in a separate OS process, `:ml`, from the start (decision D1). In plain terms: it is still the same app. Android can run part of one app in a second OS process with its own memory, invisible to the user, so a model crash or out-of-memory kill cannot take down the UI.

| Aspect | Design |
|---|---|
| Split | The **UI process** hosts features, the grid, the viewer and the `Ml` client facade. The **`:ml` process** hosts the Conductor, lanes, backends (LiteRT, ML Kit, Tesseract), the residency manager, calibration and the flight recorder. Governor inputs that only the UI process can see (interaction mode, frame health, screen, thermal and battery readings) are sent to `:ml` as small events. |
| Boundary | `Ml` is the only interface. Requests are small serializable value types (asset ids, regions, task kind, priority, supersession key). Results are small value types or handles. |
| Transport | A bound service in `:ml` using AIDL (typed, versioned) for requests, cancellation and result callbacks; `Messenger` is not used because ordering and cancel need a typed contract. Binder carries only control messages (sub-ms for small payloads). |
| Image handoff | Pixels and tensors never cross Binder. `:ml` reads the file or the disk thumbnail cache itself, or receives a `SharedMemory` region / `HardwareBuffer` for decoded variants the UI already holds. Masks and vectors return as shared-memory or file handles. |
| Priority | The service uses ordinary AUTO_CREATE binding so an active UI, JobService or foreground-service host can propagate scheduling importance. NOT_FOREGROUND suppresses foreground CPU scheduling; it does not establish lower memory priority. Scheduler admission and memory budgets protect interaction. The separate heap/process isolates ML allocation and native crashes; actual LMK/freezer behavior requires device qualification. |
| Restart and resume | The UI process observes the binder death. It rebinds with backoff and the Conductor starts clean. Durable jobs resume from the Room ledger and WAL (§1.6: leases expire, the WAL tail is truncated, nothing committed is redone). In-memory C0–C2 requests that were in flight fail with `Unavailable(restarting)` and the feature re-issues them if the user is still on that screen. The flight recorder (§1.6) attributes the exit to the asset in flight and feeds quarantine. Repeated `:ml` deaths trigger *single-heavy-model mode* (§9). |
| Cost | A second runtime (~tens of MB baseline), Binder IPC and a more complex lifecycle. B11 (§14) measures this cost against the benefit. |
| Single-process fallback | The same `Ml` interface can run in-process. It is a debug and fallback switch (for benchmarks, tests and any device where the second process misbehaves), not the shipped default. |

Because the boundary was designed for it, the in-process implementation is the same code behind a different binder.

---

## 13. Phased build plan

| Milestone | Ships with (spec phase) | Scope | Exit gate |
|---|---|---|---|
| **M0: Measurement harness** | Phase 0 | `:ml` service skeleton with the AIDL boundary and the single-process switch; Perfetto track conventions; Macrobenchmark journeys (fling, scrub, viewer); a fake "ML load" module that burns configurable CPU/GPU/NPU time in quanta, so the governor can be built and proven *before* real models | Baseline frame metrics on 3 device tiers with the fake load on and off |
| **M1: MVP scheduler** | Phase 2 start | Conductor actor; classes C0/C1/C3 only; quanta + supersession + coalescing; lanes CPU-big, CPU-little, GPU (C0 only); governor modes Gesture/Still from Compose signals; Room ledger + vector WAL; EmbeddingGemma text+vision; **flat int8 index** (stage B only) with bitmap filters; `IndexWorker`; static per-tier budget; Perfetto sections | Fling with bulk running: frame-overrun p99 delta ≤ 0.5 ms vs no-AI; preemption p99 ≤ 30 ms; kill -9 test shows zero duplicate or lost items |
| **M2: Residency + DAG** | Phase 2 | Residency state machine, dynamic budget, cost-aware eviction; calibration + parity; shared-decode DAG with gates, thumbnail reuse, model-major passes; object detector + face detect + face embed slots; OCR as a coarse backend; thermal/battery governor + duty cycle; flight recorder + quarantine; coverage flows | Scripted journey (search → viewer → editor → people) ≤ 1 cold load per model; 4 GB device survives a 20-min loop with zero LMK; delegate fallback verified on a device without GPU support |
| **M3: Intelligence layer** | Phase 2–3 | C2 speculative + hints + Markov predictor + waste budget; AIMD batching + multi-signature shapes + piggyback; stage A binary + stage C rerank; progressive `Partial`s; query-vector cache + materialized chips; shadow-index migration with RRF; dev overlay; `:ml` process tuning against B11 | Keystroke → first semantic results p95 ≤ 120 ms warm on midrange *(target to ratify)*; speculative hit rate ≥ 40%; ablation shows each mechanism's gain (§14) |
| **M4: Heavy models** | Phase 3 / experimental | EdgeTAM encoder/decoder (segmented on GPU-only devices) + MediaPipe low-end slot; box-prompted garment/subject mask pipeline; C4 maintenance windows; explicit "Finish now" `mediaProcessing` FGS (D2); cloud generation lane; local generation with exclusive lease + latent checkpoints; NPU AOT paths | Tap-to-segment ≤ 1 frame after encoder ready; generation pausable within one chunk; no frame overrun regression |

**Deferred deliberately:** HNSW/IVF (only if region vectors exceed ~2M); PSI-based sensing; core affinity via JNI; Android 16 CPU/GPU headroom API (refinement only); community device-profile sharing (D3); audio and video embedding streams (they plug into the DAG as new nodes); local LLM anything.

---

## 14. Benchmark plan

All runs use release/R8 builds with Baseline Profiles on physical devices: a 4 GB entry phone, a 6–8 GB midrange, and a 12 GB+ flagship, covering at least two SoC vendors. The primary device is a Google Pixel 9 (Tensor G4, 12 GB): calibration and delegate validation start with the LiteRT GPU delegate and the Tensor NPU path, and Qualcomm NPU results need a separate Snapdragon device. Refresh rate is fixed at 60/120 Hz, brightness is fixed, and thermal state is controlled (start each run below a set battery temperature). Libraries are 10k, 50k and 250k synthetic-plus-real fixtures. Report p50/p95/p99.

| # | Claim | Method | Pass criterion (initial, ratify after first data) |
|---|---|---|---|
| B1 | I1: inference never steals frames | Macrobenchmark `FrameTimingMetric` fling + rail scrub, in 3 arms: no AI / naive bulk (WorkManager worker running inference continuously at default priority) / Gallery runtime with bulk active | Gallery vs no-AI: `frameOverrunMs` p95 Δ ≤ 0.2 ms, p99 Δ ≤ 0.5 ms, missed-frame Δ ≤ 0.2 pp. Naive arm reported to show the gap |
| B2 | I2: bounded preemption | Inject touch-down via UiAutomator during bulk; measure touch → last non-C0 quantum end from trace | p99 ≤ `Q_mode` + 2 ms in every mode |
| B3 | Interactive latency under load | Keystroke → first semantic `Partial` / final, idle vs bulk-active; "Find similar" tap → results; tap → mask | Bulk-active p95 ≤ idle p95 + `Q_Still` |
| B4 | Residency policy | Scripted 10-min multi-feature journey × 20; count loads per transition; compare LRU-only vs cost-aware+predictive | ≥ 50% fewer cold loads than LRU; zero LMK on 4 GB |
| B5 | Memory truth | `dumpsys meminfo` (incl. Graphics/GL) sampled every 5 s; memory-hog companion app; `am send-trim-memory` | Peak within `mlBudget` + 10%; recovers to Mapped within 1 s of `UI_HIDDEN` |
| B6 | Bulk efficiency | Index 10k fixtures: assets/min, PowerMetric energy where supported, thermal integral; ablations: no thumbnail reuse, asset-major vs model-major, fixed b=1 vs AIMD, NPU vs CPU | Report each mechanism's contribution; keep only those that win |
| B7 | Durability | kill -9 at random quanta × 200; native crash injection on chosen assets; delegate crash injection | 0 lost, 0 duplicated, 0 orphan vectors; quarantine after 2; delegate fallback after 3 |
| B8 | Index quality and speed | Recall@10/@100 of A→B→C vs exact fp32 over authorized eval queries; latency at 50k/250k/1M; filter selectivity 0.1%–100% | Recall@10 ≥ 0.97 of fp32 *(threshold to set from data)*; p95 search ≤ 15 ms at 250k |
| B9 | Speculation | Hit rate per hint type, wasted ms, energy delta, from field-like scripted sessions | Hit ≥ 40% or auto-disabled; waste ≤ 15% budget honoured |
| B10 | Migration | Swap the embedding model version with 50k indexed; measure search availability and quality during the shadow build | Search never unavailable; RRF quality ≥ old-only quality throughout |
| B11 | `:ml` process (D1) | B1/B3/B5/B7 single- vs dual-process; kill `:ml` during a fling and a search | Dual-process must not regress B3 by more than 5 ms and must keep the UI alive and responsive when `:ml` dies; otherwise the cost is tuned (payload sizes, binding) before release |

The headline comparison for the "more efficient than the kernel" ambition is **B1 + B3 + B6 against the naive arm**: the same models and phone, with only the scheduling changed. That isolates exactly the claim being made.

---

## 15. Resolved decisions (9 Oct 2026)

| ID | Decision |
|---|---|
| D1 | ML/AI runs in a separate OS process (`:ml`) from the start (AIDL control channel, shared-memory/file image handoff, restart and job resume per §12). A single-process mode stays as a debug/fallback switch. |
| D2 | Background indexing runs quietly through WorkManager in allowed windows; when the app is not visible during an active window it posts a low-importance determinate `understanding` progress notification, and removes it on return, pause or completion. It never promotes itself to an FGS. The first full index waits for a charger. After it completes, top-up and incremental indexing may also run on battery at or above a user-set threshold (default 50%) with battery saver off and thermal status ≤ moderate. Only when the user taps "Finish now" (or starts an equivalent explicit long run) does indexing run as a `mediaProcessing` foreground service, with the progress notification in `docs/design/notifications.md` §5.1. |
| D3 | Telemetry is on everywhere, local-first, compact and cheap; design in `docs/architecture/telemetry.md`. Calibration results feed it. |
| D4 | Vector storage is minimal (see table): **256-D int8 (256 B) + 256-D sign bits (32 B) = 288 B per embedded item**. No fp16 rerank tier; stage C reranks the int8 vectors. 50k photos ≈ 14 MB, 250k ≈ 72 MB. Recall vs 768-D fp32 must stay ≥ 97% @ top-20 on the desktop eval; if it doesn't, raise to 512-D int8 (544 B/item) behind a "Search precision" setting. |
| D5 | Predictive preloading/speculation on by default, energy-capped (15% of interactive lane time, auto-off below 20% hit rate); "Anticipate actions" toggle in settings. |
| D6 | Local generation only on ≥ 12 GB devices with passing calibration; otherwise remote providers (`docs/architecture/generation-providers.md`). Speculative segmentation encode only where calibrated ≤ 30 ms. |

### Embedding storage math (EmbeddingGemma 2, Matryoshka-truncated, re-normalised)

| Representation | Bytes / item | 50k photos | 250k photos |
|---|---|---|---|
| 768-D fp32 (native) | 3,072 | 154 MB | 768 MB |
| 768-D fp16 | 1,536 | 77 MB | 384 MB |
| 512-D fp16 | 1,024 | 51 MB | 256 MB |
| 256-D fp16 | 512 | 26 MB | 128 MB |
| 512-D int8 | 512 | 26 MB | 128 MB |
| **256-D int8 (chosen)** | **256** | **12.8 MB** | **64 MB** |
| 128-D int8 | 128 | 6.4 MB | 32 MB |
| 256-D 1-bit (prefilter, chosen) | 32 | 1.6 MB | 8 MB |

Google reports 256-D keeps ~95% of multimodal retrieval quality and 128-D ~75%; int8 scalar quantization typically costs < 1% recall. Face-identity vectors (512-D ArcFace) are stored int8 per face: 512 B/face.

### Measured results (embedding-storage eval, 9 Oct 2026)

Script: `ml/scripts/eval_embedding_storage.py` (raw output in `ml/out/embedding-storage-2026-10-09.json`, git-ignored). Dataset: COCO val2017 captions, first 1,000 images and all 5,000 captions (`lmms-lab-encoder/COCO-Caption2017`, split `val`, revision `3bdd5827`; annotations CC BY 4.0, images under the per-image Flickr licences). Text to image: each caption is a query and its source image is the single relevant item. EmbeddingGemma 2 HF reference model, float32, CPU, 70 image tokens, `SearchQuery` prefix for queries and no prefix for images; vectors are truncated then re-normalised. Queries stay fp32 against stored docs unless noted; per-dim scale is the corpus max |x| / 127.

| Representation | B/item | R@1 | R@5 | R@10 | R@20 | MRR | R@20 vs fp32 |
|---|---|---|---|---|---|---|---|
| 768-D fp32 (baseline) | 3,072 | 0.646 | 0.863 | 0.921 | 0.961 | 0.743 | 100% |
| 512-D int8 per-dim | 512 | 0.638 | 0.861 | 0.918 | 0.960 | 0.738 | 99.9% |
| 512-D int8 per-vector | 516 | 0.637 | 0.861 | 0.916 | 0.960 | 0.737 | 100% |
| 256-D fp16 | 512 | 0.618 | 0.850 | 0.911 | 0.955 | 0.721 | 99.4% |
| **256-D int8 per-dim** | 256 | 0.616 | 0.850 | 0.913 | 0.954 | 0.721 | **99.3%** |
| 256-D int8 per-vector | 260 | 0.616 | 0.850 | 0.911 | 0.955 | 0.720 | 99.4% |
| 256-D int8 per-dim, int8 query | 256 | 0.617 | 0.850 | 0.912 | 0.954 | 0.721 | 99.3% |
| 128-D int8 per-dim | 128 | 0.534 | 0.777 | 0.852 | 0.918 | 0.645 | 95.6% (below target) |
| 256-D 1-bit only (Hamming) | 32 | 0.443 | 0.711 | 0.807 | 0.884 | 0.566 | 92.0% (below target) |
| 1-bit prefilter K=200 + 256-D int8 rerank | 288 | 0.616 | 0.850 | 0.912 | 0.952 | 0.720 | 99.1% (candidate recall 0.994) |
| 1-bit prefilter K=500 + 256-D int8 rerank | 288 | 0.616 | 0.850 | 0.913 | 0.954 | 0.721 | 99.3% (candidate recall 0.999) |
| 1-bit prefilter K=1000 + 256-D int8 rerank | 288 | 0.616 | 0.850 | 0.913 | 0.954 | 0.721 | 99.3% (candidate recall 1.000) |

- int8 adds no measurable loss at any dimension (each int8 row is within 0.2 pt of its fp32 row); per-dim and per-vector scaling are equivalent, so per-dim (no per-item scale byte) stays. The loss comes from Matryoshka truncation: 256-D loses 4.6 pt R@1 and 0.7% of R@20 against 768-D.
- Image to image near-duplicates (60 source images, resized/JPEG q40, 90% crop, brightness/contrast variants, searched among all 1,000 originals): recall@1 0.983 (768-D fp32), 0.983 (256-D int8), 0.989 (512-D int8), 0.983 (128-D int8); recall@5 is 1.000 for all. Top-10 neighbour overlap with 768-D fp32 is 0.87 (256-D int8), 0.93 (512-D int8), 0.67 (128-D int8).
- CPU encode latency on the shared 4-core desktop VM (noisy, not phone numbers): text p50 230 ms, image p50 4.1 s at 70 tokens (bf16 was 5-8x slower, 280 tokens roughly 4x slower). Phone latency comes from the LiteRT-LM benchmarks (§14).
- Caveat: the corpus is 1,000 images, about 50x smaller than a 50k library, so absolute recall is optimistic and the K=200/500/1000 prefilter is a larger share of the corpus than on a real library. Larger-corpus recall is expected to fall for every representation; the ratio to fp32 is the quantity this test validates. Re-run with a larger `--limit` before changing D4's thresholds.

**Verdict:** keep D4 (256-D int8 + 256-D sign bits, 288 B/item). 256-D int8 holds 99.3% of 768-D fp32 recall@20 (target 97%), 128-D (95.6%) and 1-bit alone (92.0%) do not meet the target, and the 1-bit prefilter with K >= 200 loses at most 0.2 pt of recall@20 (K=500 matches the full scan). The "Search precision" setting (512-D int8) remains available as a fallback; it adds 0.6 pt R@20 and 2 pt R@1 for 2x storage.

## 19 November control/residency corrections

Admission accounts for in-flight upward reservations until commit/cancellation. Total
residency allowance credits only min(declared current models, measured private resident
ML-process pages), then adds signed free headroom and applies the existing tier/LMK caps.
Do not credit swap or an estimated future allocation. A revoked bulk holder waits longer
than the claimant's two-second retry, avoiding pin-reacquisition livelock. Queued admission
checks revocation before native work begins; active native work remains non-cancellable.
The process retains a shared LiteRT Environment across model evictions to preserve GPU
plugin registration. Backend loss in either semantic role pauses the space and permits
bounded isolated-process recovery; query validation uses the post-invoke plan.

Pause/resume is an immediate optimistic command, followed by ordered acknowledged native
state and error rollback. Coarse numeric progress is throttled independently of phase
changes. Pause persists across ML-process restarts and includes fingerprinting; automatic
startup scheduling preserves it. The People Resume action explicitly opens a foreground
work window; background resume only clears pause and re-arms the scheduler. Neither path
waits for a whole-library scan. See the ML feature doc and verification ledger for evidence.
