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
  notification only while the app is not visible; no sound, no heads-up, no permanent FGS.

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
  while the app is not visible; removes it on return, pause or end. No FGS promotion.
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

## Known risks

- The missing `litert-gpu` artifact may be the root cause of the earlier GPU stall; add it before
  judging GPU performance. NPU is AOT-only on Tensor today; do not promise a JIT NPU path.
- RF-DETR and PP-OCRv6 are unvalidated on this Pixel 11 Pro (PowerVR). Start on CPU, probe GPU,
  and record real numbers.
- Face clustering quality is unproven with buffalo_s on this library; keep conservative review and
  never auto-name.
- Object/text results enlarge the catalog and search paths; migrations and FTS changes need
  restart/replay tests, not just a first-run smoke test.
