# AI search and indexing reliability — 3 December 2026

Follow-up, 4 December: queue ownership/recovery and resident search admission are covered by
[the queue recovery report](queue-recovery-2026-12-04.md). Use the
[verification ledger](verification-ledger.md) for the latest installed artifact. The measurements
below remain the 3 December baseline; this follow-up does not claim a new sustained GPU speedup.

## Delivery verification

The resumed pass is complete and installed on Pixel 9. The affected suites cover **1,064 tests
with no failures** (data 519, Search UI 107, ML 259, scheduler 179). App debug lint passed with
0 errors, 180 warnings and 8 hints; debug APK assembly passed. Source remains in the shared
uncommitted working tree. The installed APK hash matches the delivered artifact.

Actual Search displayed 145 `shirt` matches; a busy `bench` semantic phase retained 73 lexical
matches, retried once automatically and delivered 200 final results. Hidden indexing advanced
18,179 -> 18,244 searchable photos with a silent foreground-service notification. Keep-going
off paused the drain and removed its keeper; restoring it resumed work. See
[the delivery handoff](handoff-2026-12-03-ai-search-indexing.md#resumed-validation-and-delivery)
for the complete changes, commands, artifact identity and qualification limits.

A later short active embedding window on the installed build recorded **40 images in 34,925 ms
(~68/min), batch=16**. Invoke p50/p95 was 917/948 ms; actual decode 225/242 ms; preparation wait
17/18 ms; vector append 3/3 ms. The diagnostic split is now device-exercised. This is a debug
sample under that window's resource conditions, not a sustained benchmark or a measured speedup
against the earlier mixed-analysis baseline below.

## GPU throughput and batching

This is a **MEASURED debug-build baseline on Pixel 9 / Tensor G4**, not a benchmark-build speed
qualification. Source inspection and the captured local phone diagnostics establish the following:

| Stage / outcome | Observation | Interpretation |
|---|---|---|
| Image embedding invoke | 13 samples: p50 902 ms, p95 1,026 ms | The GPU is doing substantial work per photo; the p50 implies an approximate 66 images/min invoke-only ceiling, not a sustained rate guarantee. |
| Vector append | Same window: p50 2 ms, p95 6 ms | Appending the vector is a small part of the measured per-photo cost. |
| Embedding preparation quantum | 12 samples: p50 179 ms, p95 929 ms; a later sample 30,628 ms | The existing `embed.image.decode` timer includes conductor admission and dispatcher waits, so the long sample does not establish a 30-second decoder operation. |
| Searchable photos while Gallery was away | 18,061 at 04:43:21 to 18,178 at 04:47:02 | 117 additional searchable photos in about 221 seconds, approximately 32/min across this short mixed-analysis interval. Faces, object detection and OCR were also running. |

The `perf bulk node=... batch=...` header belongs to the node emitting the log. Its stage rows are
the process-wide `CpuStages` summary; a `detect.face batch=1` header does **not** establish that
image embeddings ran in one-photo claims. In the captured window `bulk.embed.image.run` lasted
14,610 ms while the stage summary contained 13 image invokes.

The current embedding engine is already GPU-backed for both stages, with the pinned FLOAT32
configuration. The backend, precision, token budget and vector space are unchanged by this pass.
FLOAT16 is forbidden by the model contract; Tensor G4 has no qualified NPU artifact in this app.
See [the configuration authority](../research/embedding-acceleration/02-config.md).

Increasing a scheduler claim does not create parallel GPU inference. The pinned LiteRT-LM 0.19.1
[native batch implementation](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.19.1/runtime/core/embedding_engine_impl.cc#L1583-L1620)
iterates requests and calls the single-request computation for each. Passing several photos in
one ordinary `computeEmbedding` request combines them into one embedding. That would corrupt the
meaning of per-photo retrieval. The current boundary accepts one input by construction
(`EmbeddingEngines.kt`); `EmbedImageExecutor` overlaps one upcoming decode with the active invoke
and flushes vector writes once per claimed batch already.

Background claims are bounded by a 15-second predicted-work cap and sizes 1/4/8/16. Each photo still
passes its own governor admission and query-preemption boundary. Other analysis streams share
decode lanes and memory; the existing residency policy can deliberately give a deep People backlog
a majority time slice. The captured data does not isolate a fairness defect or prove a particular
time slice caused the observed rate. No fairness weights, model settings or parallel engine count
were changed speculatively.

This pass adds two local diagnostic stages using the existing `CpuStages` mechanism:

- `embed.image.decode.work`: time inside `ImageSource.encodedForEmbedding`.
- `embed.image.decode.wait`: total preparation quantum time minus actual preparation work; this
  includes admission, dispatch and return overhead.

The existing total `embed.image.decode` remains available for comparison. The later run above
exercises the new split; it does not reproduce or explain the earlier 30-second sample. Sustained throughput,
thermal behavior, memory peaks and any future optimization gain still need a controlled,
benchmark-build physical-device comparison; this pass makes no speedup claim.
