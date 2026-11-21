# People and indexing audit — 21 November 2026

## Scope and authorization

The owner explicitly authorized in-place installation, app testing, and private local catalog,
vector and source-image inspection, superseding the earlier device pause. Fresh installation
confirmation was obtained after automatic review rejected commands using the older instruction.
No private data was uploaded, original media removed, identities guessed, or global phone settings
changed. Raw snapshots, vectors, images and labels remain in ignored `validation/` only.
This document records aggregates and a confirmed failure class, not a labelled accuracy benchmark.

## Delivered candidate

Work resumed on clean main `073fc41`; prior fixes are committed at `7d270db`.
The commit containing this report adds:

- synchronous runtime publication before Pause/Resume acknowledgement, preventing a newly started
  Finish-now service from observing stale Paused and immediately ending;
- clearing the current v3 regroup marker during face purge, alongside v1/v2;
- shared process-lifetime LiteRT environment for RF-DETR's multi-tensor graphs;
- Faces photo coverage from `detect.face`, retaining missing-face-embedder model truth;
- bounded keyset reconciliation between catalog visibility and runtime asset membership;
- committed source deletions notifying analysis, acknowledged forget, cancellation of in-flight
  bulk claims before removal, and startup cleanup of historical missing/hidden assets;
- named `unsupported_media` skips for video in image-only executors, including queued/running/failed
  historical rows. Future actual video executors opt into video support and explicitly re-arm work;
- a partial CPU wake lease for the standalone user-started Finish-now service. It is held only
  while Running, released on waits/pause/finish/destruction, and capped at six hours. It does not
  keep the screen awake. WorkManager already owns a wake lock for its own workers.

Catalog schema stays **11**, ML schema **3**; Binder wire advances **10 → 11** for bounded runtime
ID enumeration. This is a normal `app.luma.gallery.debug` upgrade, with app data retained.

Final installed artifact: `dist/app-debug-indexing-final-2026-11-21.apk`, **211,793,595 bytes**.
SHA-256 **338d81ec6dd4f3b6f1dbc8611ba52c93e8b4f17af9eda80ef1247c3721098ea4**.
`adb install -r` succeeded; `pm path` plus device `sha256sum` independently matched this hash.
Build includes another lane's uncommitted launcher assets. Those assets are preserved separately;
the artifact hash identifies the tested APK, not a claim of byte reproduction from our commit alone.

## Host verification

Scoped formatting completed before gates; one Gradle invocation at a time.
Scheduler174 + data390 + ML251 + People56 = **871 tests, zero failures/errors/skips**.
Reconciliation gates built successfully in 2m36s; subsequent wake-lease ML tests and APK assembly
built successfully in 1m1s. The Python audit fixture also passes (one test).
Red-before-green regressions include stale Resume phase, purge v3 marker, detector coverage, and
post-commit deletion notification. Host tests are not physical throughput or recognition accuracy.
No full lint, benchmark-build performance run, all-app UI walk or full-corpus completion was done.

## Private snapshot and vector evidence

WAL-aware copies of both app databases passed `PRAGMA quick_check`; each was backed up to a
consistent SQLite snapshot. The two databases are not captured as one cross-database transaction.
The initial audited snapshot contains:

| Observation | Result |
|---|---:|
| Face vectors | 1,796; all 512-byte signed int8, same current producer |
| Eligible compatible observations | 1,795; one excluded assignment |
| Producer | `faces.yunet-arcface_r50@d0971591-rgb` |
| Quantized L2 norm | min126.04, median127.17, max128.00; zero zero-vectors |
| Assigned groups | 72 |
| Confirmed/manual-vector faces and explicit constraints | 0 and 0 |
| Named identities | 1; a name does not confirm every member |
| Within-group pair cosine | min.0564, p05.3366, median.5409, p95.7541 |
| Faces with another group's nearest face stronger by >.04 | 51 |
| Cross-group pairs with nearest quality-top8 similarity ≥.60 | 13 |
| Pairs at ≥.66; all blocked by shared-photo veto | 9; all nine share photos |
| Stored crop widths <40px / <56px | 210 / 417 |
| Detector confidences <.8 | 306 |

These are candidate inconsistencies, not identity labels. Broad same-person variation can produce
low pairwise similarity. Calibration has no eligible labels; it is not failing from a producer
mismatch. Signed-vector normalization and producer tags were checked before blaming the model.

Three authorized originals were inspected locally: a four-panel portrait collage, statues/altar,
and a crowded altar image containing printed faces. The owner explicitly confirmed that **all four
faces in the portrait collage belong to one People group**. Thus blanket distinct-face-in-one-photo
exclusion is a confirmed fragmentation cause. Non-overlapping boxes do not make this a duplicate
box issue. The other images establish that the detector also indexes statues and printed artwork;
they do not establish which depicted identities should be associated.

A pending-quality fix must distinguish explicit owner must-links, ordinary distinct people,
collages/reflections and non-photographic faces. Simply removing co-occurrence exclusions or
lowering thresholds would risk merging real relatives or unrelated people in group photos.
The confirmed collage label is saved privately, without changing the live catalog.

Current matcher weaknesses still present: greedy automatic assignments feed later seeds;
`OnlineFaceClusterer` retains its first24 exemplars; repository seeds are quality-top8 rather than
pose/event-diverse; global1600px decoding can undersample crowd faces; default frontal/sharp/
occlusion flags are not measurements. No new recognizer, quality estimator, graph solver or
multi-mode refinement was shipped in this pass. See [convergence design](../architecture/people-convergence.md).

## Queue repair measured on the Pixel 9

Serial `51031VDAQ0008S`, app UID10665. Always target the serial; other devices may be attached.
Before repair:23,706 runtime assets, **1,893 absent from catalog +1 hidden**.
After startup repair:21,812 runtime assets, **0 missing, 0 inaccessible, 0 hidden**.
Startup log: `catalog reconcile checked=23706 forgotten=1894 complete=true`.
Video work was reclassified explicitly; post-repair snapshot has1,790 `unsupported_media` rows per
image root (`detect.face`, `detect.obj`, `embed.image`). Counts are fingerprint work rows, not
necessarily distinct catalog videos. Startup initially reclassified5,466 rows before stale cleanup.

| Failed work rows | Before | After |
|---|---:|---:|
| detect.face | 756 | 2 |
| detect.obj | 849 | 2 |
| embed.image | 2,154 | 3 |
| ocr.latin | 1 | 0 |

Some Done counts decrease when stale rows disappear. Neither a larger vector-file row count nor
catalog imports prove new native inference. Before/after snapshots are from different times.
Post-repair durable Done: detection4,237, object4,777, semantic6,982, face embedding1,656, OCR697.
Those **did not advance** between the post-repair and handoff snapshots (~17:08–17:12 IST), while
catalog faces rose2,154→2,928 from bridge delivery. This is a remaining admission/performance issue,
not proof that inference ran during that interval.

Pause persisted `bulk_paused=true` and released `Gallery:FinishNow`; acknowledged Resume persisted
false and reacquired it. The common pause controls all queues. Finish-now returned Success while
Gallery remained foreground. Two early attempts failed (startup readiness / leaving foreground
before asynchronous completion); the generic UI error does not distinguish these causes. A fresh
foreground retry succeeded. This does not certify every rapid-tap UI scenario.

Screen was set Dozing at17:10:58 with the partial lock held. At17:12:25 it was already Awake before
our read. Therefore **no uninterrupted screen-off or unplugged/wall-charger qualification** is
claimed. The partial-lock lifetime is proven; independent progress is still unproven.

## GPU and admission: still open, next priority

Native logs show EmbeddingGemma Index opening with text=Gpu/vision=Gpu at16:51:41 and17:07:37.
The active semantic space is GPU. These establish requested/open backend evidence, not sustained
successful GPU inference, CPU/GPU parity or an executed-backend tag on every historical vector.
Standalone LiteRT CPU-registration warnings are not proof that LiteRT-LM lost its GPU: the APK
also logs statically linked GPU registration. OCR GPU compilation failed and fell back to CPU;
this must not be misreported as semantic GPU loss. No NPU execution is certified.

A production search request returned Preparing at~1.8s under memory pressure. A subsequent
`bicycle` request was issued, but no completed result was observed before handoff. There was no
parallel bake-off. Do not claim a successful query latency from these probes.

The live remaining fault is severe model residency/admission churn: declared~87–235MB while the
ML process's private resident usage is~1.7–2.4GB; dynamic budgets~166–479MB refuse the semantic
Prepared delta437MB and face embedder delta300MB. Even the small detector repeatedly reloads.
Face-majority handover itself was observed (semantic/OCR/object parked for~416s). It does not
explain every stall. The semantic floor is intended to remain nonzero.

Investigate `MemoryBudget.compute`, `MlRuntime.updateMemory`, `Residency.reserve/trim`,
`ModelSlot.stepUp/stepDown`, `ProcessPieces.sampleMemory`, and model/ONNX release behavior.
Hypotheses, not proven causes: model-construction allocations are missing from declared credit;
external pressure vs retained native arenas vs an opening model being evicted by its own transient
allocation. Measure construction/release RSS/PSS and reservation lifetime. Do not bypass thermal
or memory safeguards, raise limits blindly, or repeatedly restart the process to hide the issue.

Also check SourceSyncer hide/delete-source notifications and reconnect reconciliation: normal
source deletions plus startup full planning heal stale entries now, but every alternate removal
path and reconnect replay has not been proven. Overall searchable denominator still includes
catalog videos while image-root coverage excludes unsupported videos; avoid promising video search.

## Reproduce and continue

Reusable read-only audit: `tools/people/audit_vectors.py <catalog.db.snapshot> --output <ignored.json>`;
`python -m unittest discover -s tools/people -p 'test_*.py'` (numpy required).
Local private evidence is under `validation/device-2026-11-21-indexing/`: `snapshot.py`,
`after-soak/`, `post-repair/`, `handoff/`, `vector-audit.json`, `owner-labels.json`, `images/`,
and `live-runtime.log`. It is optional evidence, not required to understand the portable state.
Take a fresh snapshot rather than treating these counts as current. Do not commit these files.

First fix memory admission with a bounded, measured test and native proof. Then implement the
convergence proposal against confirmed labels, including this collage, ordinary group photos,
lookalikes, low-quality bridges, arrival-order changes and interruption. Report false merges,
fragments, coverage and runtime separately. Resetting groups alone will reproduce the defect.

Primary runtime references: [partial wake locks](https://developer.android.com/develop/background-work/background-tasks/awake),
[Android wake-lock ownership](https://developer.android.com/blog/posts/battery-technical-quality-enforcement-is-here-how-to-optimize-common-wake-lock-use-cases),
[LiteRT environment ownership](https://github.com/google-ai-edge/LiteRT/blob/main/litert/kotlin/src/main/kotlin/com/google/ai/edge/litert/Model.kt).
