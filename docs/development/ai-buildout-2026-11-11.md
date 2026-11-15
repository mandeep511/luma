# AI build-out — 11 November 2026

The user asked for object, people and text understanding to become real features, using modern
models, and for the result to be tastefully integrated and built. This is the working contract for
that build-out. It complements [the model decision](model-decision-2026-11-11.md) and the
[10–11 November session record](session-2026-11-11.md).

## Non-negotiables

- **No fake AI.** Declared, downloaded, verified, loaded, indexed and useful are separate states.
  A verified file is not a loaded model; a queued item is not a result.
- **Consent first.** Search/visual and face grouping are separate answers. Withdrawing consent must
  stop new work and hide or remove derived results as already specified.
- **Pinned weights only.** Every download has a URL, byte count, SHA-256 and a `.ok` marker. An
  unpinned artifact is `Unavailable`, never a placeholder result.
- **The gallery works with zero models.** Missing packs skip their nodes and are re-armed when the
  pack verifies; they must never starve Visual or spin 13k rows.
- **No main-thread work.** Decode, inference, hashing, DB and downloads stay off the UI thread.
- **Quiet by default.** Background indexing posts the low-importance `understanding` progress
  notification only while the app is not visible; no sound, no heads-up, no permanent FGS. A
  window-scoped foreground service is the pending BG-01 fix for the platform's cached-app freezer;
  it must stay quiet and be removed on return/pause/end.

## What already exists

| Layer | Visual | Objects | Faces/People | Text/OCR |
|---|---|---|---|---|
| Model slots | EmbeddingGemma 2 (pinned, CPU proven) | `Yolo26Detector` code, **model unpinned/unhosted** | YuNet + ArcFace slots, **pack not installed** | **none** |
| DAG node | `embed.image` | `detect.obj` | `detect.face` → `face.embed` | `ocr.latin` (declared, no executor) |
| Bulk executor | `EmbedImageExecutor` | `DetectObjectsExecutor` | `DetectFacesExecutor`, `EmbedFacesExecutor` | **none** |
| Runtime output | ledger + vector index | ledger + blob (boxes) | ledger + face vector index | **none** |
| Catalog mirror | `media_vectors` via `imageVectorUpdates()` | **missing** | `faces`/`persons` ingestion exists, **stream empty** | `media_text` + `media_fts` ingestion exists, **stream empty** |
| Search | vector rank | **missing** | person filter | FTS `ocr` column ready |
| UI | Search/coverage/Viewer understanding | detector listed as Unavailable | full People screens exist | Documents space lights up from `media_text`; no producer |

The decisive gaps are **producers and transports**, not screens:

1. `MlGateway.ocrUpdates()` and `faceUpdates()` are `emptyFlow()`; `CoreMlGateway` never overrides
   them. The AIDL service exposes only `imageVectorPage`.
2. There is no object result transport or catalog table; `media_fts` has no object column.
3. `MlTask.Ocr` returns `NotSupported`; `AndroidTaskExecutor` has no OCR slot.
4. The People pack is pinned but not installed; face nodes never run without it (correct), so People
   has no data to show.
5. Model management lists only the search pack and has no remove/update/reinstall actions.

## Feature slices

### S1 — Text in photos (OCR)

**Model:** PP-OCRv6 Small LiteRT detection 640 + recognition 320 + `characters.json`
(pins in the model decision). Apache-2.0.

**Work**
- Add an `ocr` pack and `OcrDetector`/`OcrRecognizer` slots with a two-graph LiteRT runner
  (explicit FP32 on GPU, CPU fallback). Verify both files; keep `characters.json` with the pack.
- Implement `BulkOcrExecutor`: square 640 decode → detection probability map → DB post-process →
  perspective crops → recognition → greedy CTC. Write blocks (text, box, confidence) to the `:ml`
  blob store and the combined text to a durable result page.
- Wire the DAG `ocr.latin` node (already gated on `EMBED_IMAGE` + `FACT_TEXTY`) and `MlTask.Ocr` for
  the Viewer/one-photo path.
- Add a page API to the AIDL boundary (`ocrPage(afterCursor)`) with `Wire` encoding and `MlHost`
  read model; implement `MlClient` and `CoreMlGateway.ocrUpdates()`.
- `MlResultsBridge` already writes `media_text` + `media_fts`; verify `length(ocr_text) >= 40`
  Documents threshold and the FTS snippet path.
- Surface: Documents space, text search hits with highlighted snippets, Viewer "Copy text"/blocks,
  and coverage truth ("Text: N photos with text").

**Acceptance:** with the pack verified on device, indexing a screenshot produces non-empty
`media_text`, a text query returns that photo with a real snippet, Documents shows it, and removing
the pack stops the node without corrupting other work.

### S2 — Objects / Things

**Model:** RF-DETR Nano LiteRT graph A+B (Apache-2.0, split graph, host NMS). Replace the unpinned
YOLO entry.

**Work**
- Multi-input/output LiteRT runner; square 384 ImageNet preprocessing (not letterbox); graph A →
  top-k → graph B → sigmoid/threshold/NMS; map COCO-91 ids to contiguous COCO-80.
- `RfDetrNanoDetector : ObjectDetector`; update `ModelCatalog`/`SearchPack` (or a dedicated objects
  pack) and license. Keep the existing YOLO adapter as an optional A/B path only if a real export
  exists.
- Object result page transport (same AIDL/Wire pattern as OCR): boxes, class id, score, labels.
- Catalog: `media_objects` (media_id, label, class_id, count, best_score, version) plus indices, a
  Room migration, and ingestion from the page. Add object labels to search (FTS column or a
  table-backed literal path) and to Viewer evidence.
- Explore: enable **Things** with top object categories, counts and previews. No fake "cleanup"
  space until duplicate detection exists.
- Coverage: Objects is done only for real detections; skips remain skips.

**Acceptance:** a dog/vehicle/document photo gets real labels; "dog" returns it with an object
evidence chip; Things shows the category; missing detector leaves Things absent, not empty-but-on.

### S3 — People

**Models:** keep YuNet + buffalo_s ArcFace-512. No embedder swap.

**Work**
- Make the people pack downloadable/manageable, with a clear consent gate.
- Enable the face DAG nodes only when the pack verifies and face-grouping consent is granted.
- Add a face result page (boxes, landmarks, quality, 512-D embedding, cluster key) and
  `CoreMlGateway.faceUpdates()`.
- Cluster: online/agglomerative clustering over the face vectors with a stable identity across
  relabels; honor must-link/cannot-link constraints. Keep ambiguous faces in review.
- Verify `CatalogPeopleRepository.ingest`, cover selection, naming, merge/split, Undo and the
  review counter on device with a real batch.
- Surface: People space, person detail, review, "This is me", hidden people, delete faces.

**Acceptance:** after the pack and consent, faces appear as unnamed people, naming one persists,
the same person groups across photos, a merge/split survives, and revoking consent hides them.

### S4 — Model management

- One registry of user-facing packs: search/objects, people, text, editing. Search pack includes
  the embedding and detector files; text pack includes detector/recogniser/vocabulary.
- Real actions: download, pause/cancel, remove, update (when a pin/revision changes), reinstall
  after corruption. Show bytes, progress, verified/loaded state and reasons.
- Reachable from the AI readiness card and "Models on this phone"; WorkManager progress is the same
  truth as the rows.
- No fake "Unavailable" for a pack that is merely not installed; reserve it for unpinned artifacts.

### S5 — Progress and notification (in progress)

- Background `IndexWorker` posts a determinate, low-importance `understanding` notification only
  while the app is not visible; removes it on return, pause or end. No permanent FGS. A
  window-scoped foreground service is the pending BG-01 fix for the cached-app freezer.
- Permission is asked in context (enabling understanding or starting Finish now), never at first
  launch; declining still runs work.
- In-app leaf progress on All/Settings remains a follow-up; do not duplicate the notification.

## Sequencing and ownership

Core/ml files (`Slots.kt`, `MlHost.kt`, `BulkExecutors.kt`, `AndroidTaskExecutor.kt`,
`ModelPacks.kt`, AIDL/Wire/`MlService`/`MlClient`) are a single serialized lane: OCR, objects and
faces all edit them. Do not run two builders there at once.

Catalog/search files (`core/database`, `core/data/search`, `CatalogExploreRepository`,
`feature/search`, `feature/viewer`) can proceed in parallel against a documented update contract,
but `MlGateway`/`CoreMlGateway` and `MlResultsBridge` should be owned by one integration step.

Recommended order:

1. Finish and device-verify the background notification; commit it separately.
2. OCR core + transport, then catalog/search UI (Documents, snippets, Viewer text).
3. Objects core + transport, then `media_objects`, Things and evidence.
4. People pack + face transport/clustering + UI verification.
5. Model management over the final pack registry.
6. Full index run, real-query qualification, tests/lint, benchmarks, docs.

## Verification gates (per slice)

- Pack: URL + bytes + SHA-256 verify; remove/reinstall; GPU parity vs CPU on 20 images.
- Index: real committed rows in the catalog; no counts derived from skips; re-run after revocation.
- Search: exact query returns the expected source photo and evidence; an unrelated query does not.
- Restart/rebind: result transport resumes from its cursor without duplicates.
- Memory/thermal: log the chosen backend and reason; CPU fallback is honest, not "AI ready".
- UI: both themes, large text, empty/unavailable/partial states, Back/scroll continuity.

## Implementation outcome (11 November 2026)

Base commit `7985298` (background understanding + notification + CPU-default accelerator probe).
The first AI build-out wave landed in this pass with disjoint ownership, then was integrated and
qualified on the Pixel 11 Pro. What is now real:

- **Text (OCR)**: PP-OCRv6 Small pack (`detector.ocr`, `recognizer.ocr`, vocabulary), DB
  segmentation + perspective crops + greedy CTC, `BulkOcrExecutor` for `ocr.latin`,
  `MlTask.Ocr`, a durable `ml_ocr_result` table (ledger v2), and a paged `ocrPage` transport
  (AIDL + `Wire` v7). The catalog writes `media_text` + `media_fts`; Documents and text search
  consume it. Producer version `ocr.ppocrv6s@3e5c5c6`.
- **Objects**: RF-DETR Nano LiteRT (split graph A/B, 384 square/ImageNet preprocessing, host
  top-k/NMS, COCO-91→80), a multi-tensor runner, a new `objects` pack, `RfDetrObjectsExecutor`,
  and a paged `objectPage`. The catalog persists `media_objects` (schema v3), object search returns
  real labels with `Thing` evidence, Things is a real Explore space, and Viewer shows objects.
  Producer version `objects.coco80@1`.
- **People**: the People pack installs; `detect.face`/`face.embed` write revision-safe
  `face.result` payloads; `facePage` pages committed records; the runtime-to-catalog float32
  identities are converted to int8 **little-endian**; `CatalogPeopleRepository.ingest` clusters a
  whole delivery against shared seeds (threshold 0.57, ambiguity 0.04, band 0.06), honors
  must-link/cannot-link, preserves runtime-supplied keys, and promotes a cluster to an unnamed
  person at 3 faces. Pack/consent/download now work end to end.
- **Model management**: every catalog pack is a row derived from `ModelCatalog.packs`, with real
  states (not downloaded, queued, downloading, verifying, downloaded, loaded, update available,
  failed, unavailable) and download/retry/cancel/remove/verify/reinstall/update actions, shadow
  promotion, and per-pack unique work. The readiness card links to it; the hard-coded model count
  is gone.
- **Runtime**: `MlRuntime` rebuilds its DAG when packs change; `refreshModels()` always reconciles
  missing dependent rows (bounded, idempotent); background indexing and the `understanding`
  progress notification are device-verified.

### Device evidence (Pixel 11 Pro, API 37, 13,779 photos)

- Packs verified on device: search, objects (two graphs), people (YuNet + ArcFace), text (det/rec/
  vocab).
- Catalog after the qualification run: `media_vectors` 1,831; `media_text` 49; `media_objects`
  1,099 rows over **685 distinct photos** (726 is `detect.obj` done; top labels: person 2,455
  instances, chair 146, dining table 54, cell phone 52, bottle 38); `faces` 212; `persons` 10;
  `face_clusters` 135.
- Ledger (same snapshot): `embed.image` 1,828 done; `detect.obj` 726 done; `detect.face` 454 done;
  `face.embed` 58 done; `ocr.latin` 110 done. Skips are recorded separately (`no_faces`,
  `not_texty`), never as results.
- Face identity check: before the endianness fix the catalog vectors were garbage (max cosine
  0.16); after it, max cosine 0.785 and median 0.569, and the shipped catalog grouped 212 faces
  into 10 unnamed people. No identity/naming claim is made.

### Learnings to keep

1. **Byte order is transport.** `FaceResults` writes little-endian float32; reading with the
   `ByteBuffer` default silently produced near-orthogonal “identities”. A regression test now
   pins the contract.
2. **Cluster a whole delivery, not each photo.** Per-photo clustering created one cluster per
   face; a shared batch against bounded seeds is what lets a person form. Preserve supplied keys.
3. **Backfill must be explicit.** Newly enabled nodes have no rows for assets whose upstream node
   already completed. `seedMissingDependents` is required, and it must run even when the node set
   did not change (purge, restore, model-version change).
4. **A cold quantum can poison the cost model.** The 15 s background bulk cap is what keeps one
   slow first invoke from vetoing the rest of the index.
5. **The runtime must be told the app is hidden.** Without `AppVisible`/`ScreenOn`, `Still` caps
   C3 at 30 ms and background work looks “Running” while doing nothing.

### Not yet verified (do not claim)

- Full 13.7k visual/object/text/face index; current numbers are a live partial index.
- UI walking on the device (Things/Documents/People screens) — the device stayed locked, so UI
  behaviour is covered by unit/Compose tests and DB evidence, not by taps.
- Identity correctness, naming, merge/split on real people; the threshold was chosen from this
  library's similarity distribution, not a labelled evaluation set. The BGR→RGB correction has no
  post-change measurement or threshold recalibration.
- Documents v4 on device; the pulled DB is schema v3 and has no `media_documents` table.
- RF-DETR/PP-OCRv6 GPU/NPU parity and latency; both ran on CPU at that date. The PP-OCRv6 GPU
  compile failure is graph-level, not a platform conclusion; no GPU OCR run exists.
- A real notification-permission dialog tap (permission was granted via adb for qualification).
- Full test/lint on every module and benchmarks.
- Any sustained background indexing: Android freezes `:ml` while cached, so a rising notification
  count is not proof of continued work.

## Later pass on `2e02172` (11 November 2026)

The AI wave above is committed. This later pass sits on `HEAD 2e02172` plus a large uncommitted set
(~80 paths at the start of the pass; the shared tree keeps growing) and changes quality and
reliability rather than adding a new model. None of it is device-qualified.

- **Documents v4** (`documents.embeddinggemma2-paper-v4`): two sharp positives (paper page;
  receipt/note/whiteboard/sign), three specific negatives (screens/app UI; portraits/groups; scene,
  food, product), a 0.05 margin and a hard veto when a detected face covers ≥2 % of the frame.
  Rationale: the v3 single negative sentence was a mush, so portraits on pale backgrounds passed the
  margin. Non-photo rows are deleted rather than labelled. Tests only; the device DB is schema v3.
- **ArcFace RGB**: `ImagePrep.alignedFace` now feeds RGB (`swapRB=True`, mean=std=127.5) instead of
  BGR. The producer identity is `faces.yunet-buffalo_s@2023mar-rgb`, so every identity is
  invalidated and must re-embed instead of mixing preprocessing spaces. The 0.57/0.04/0.06
  clustering thresholds were tuned under BGR and are **not recalibrated**; the earlier 34 %
  same-person / 5.7 % different-person separation is the BGR baseline, not a post-RGB result.
- **People merge robustness**: the duplicate-person plan is sequential (a person is never merged
  twice in one pass), a stale `NotFound` target is skipped instead of aborting ingestion, ingest is
  serialized, and the results bridge is isolated. This closes the second crash class; the SQLite
  prepare crash was already fixed in `2e02172`. No device tap after the fix.
- **GPU vision path**: the encoder (5.2 MB, fp16, no constraint) and adapter (11.8 KB, CPU) sections
  are parsed separately, accelerated invokes are watchdog-bounded with CPU fallback, and a debug
  bake-off measures parity. Default stays CPU. No build, no bake-off, no speedup claim.
- **Background reality check**: Android freezes `:ml` while the app is cached (0 % CPU, all threads
  asleep mid-invoke) and killed the app for "excessive binder traffic during cached". Indexing
  therefore still cannot drain in the background. Binder polling backs off; a foreground service is
  the pending fix. Do not read a rising notification count as sustained background progress.

Decisions: keep CPU the default until the parity gate passes; treat a preprocessing-version change
as a re-embed, never a silent relabel; never count a skip as a result; never present a partial index
as full-library understanding.

## Known risks

- `litert-gpu` is still absent from the module, but the probe shows GPU is statically linked into
  `libLiteRt.so`/`liblitertlm_jni.so` over OpenCL. The likelier stall cause is graph partitioning
  around the 224 `STABLEHLO_COMPOSITE` ops, not a missing artifact. Add `litert-gpu` for a supported
  path, but judge GPU only through the bake-off. NPU is AOT-only on Tensor today; do not promise a
  JIT NPU path.
- RF-DETR and PP-OCRv6 ran on CPU with no GPU/NPU parity or latency measurement on either device.
  Start on CPU, probe GPU, and record real numbers. For OCR, the observed GPU compile failure is a
  graph artefact (`TRANSPOSE_CONV` in the DB head), not a prohibition on GPU OCR.
- Face clustering quality is unproven with buffalo_s on this library; keep conservative review and
  never auto-name.
- Object/text results enlarge the catalog and search paths; migrations and FTS changes need
  restart/replay tests, not just a first-run smoke test.
