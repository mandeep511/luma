# Semantic basis integration — proposed, not implemented

**Status, 15 November 2026:** this is a continuation design only. No API, wire, data, model,
ledger or `MlHost` changes described here have been implemented by this analysis. Production
remains CPU. The [vector-forensics report](embedding-vector-forensics-2026-11-15.md) is complete;
its ten-image evidence does not qualify a GPU default or mixed-space retrieval.

## Required invariant

Every published image and query vector must carry the same canonical producer identity before
being compared. That identity must follow the actual successful encoder configuration, not a
user preference, requested delegate, static model name or mutable resolver plan. Failure must not
return a CPU vector stamped as GPU. Changing configuration may discard/rebuild the old index;
lexical/OCR search remains available while semantic work prepares or rebuilds.

Pin one semantic configuration per ML-process lifetime. Resolve it before creating the slot,
residency descriptors, DAG and semantic WAL. Configuration changes require process restart in
the minimal design. Live role changes stay within that pinned configuration and hold one native
handle at a time. Keep Index as **text GPU + vision GPU**. Query may use **text GPU + vision NONE**
only after bitwise text equivalence is independently measured for that exact artifact, runtime,
dtype, token budgets and preprocessing. Old GPU/CPU role results do not establish that condition.

## Minimal implementation map

Use existing model identity columns and stale-work reconciliation; no Room schema change or new
migration framework is needed.

| Owned seam / path | Required change |
|---|---|
| `core/ml-scheduler/.../api/SemanticBasis.kt` (new) | Pure immutable descriptor with a compact deterministic marker. Include full model SHA, runtime, backend pair, dtype, text/image budgets, preprocessing, dimensions and canonical Index role. Proposed experimental budgets are text 256/image 140; these are configuration choices, not measured speed claims. Keep marker within the current image-page wire limit, or deliberately increase that bounded limit. |
| `core/ml/.../models/ModelSlot.kt`, `Slots.kt` | Add semantic `basis`; pass the pinned marker through `FileSlot.version` and thus `ModelDescriptor.version`. Strict GPU initialization/invoke/recovery must fail closed. Remove CPU-reference return as a GPU success from per-input `qualify()`. Persisted qualification must use ranking evidence keyed to the complete configuration. |
| `core/ml/.../service/MlHost.kt` | Resolve/pin the basis before constructing objects. Store semantic WAL in `vec/semantic-256/<basis>`, or use an atomic checked manifest. Publish the marker in image pages and runtime state. Requeue stale ledger keys **before** semantic recovery. Debug dumps must stamp the same actual producer. |
| `core/ml-scheduler/.../api/Types.kt`, `wire/Wire.kt`, `scheduler/MlRuntime.kt` | Carry optional basis on `Vector`, preserving it through truncation/copies and binary serialization. Add current semantic basis to runtime state; bump the wire protocol version. Non-semantic vectors can remain untagged. |
| `core/ml/.../pipeline/AndroidTaskExecutor.kt` | Tag semantic results immediately after successful inference. Include basis in query-vector LRU, coalescing/result and speculative keys; untagged cache hits cannot serve a tagged query. |
| `core/ml/.../pipeline/BulkExecutors.kt` | Pin/tag the image batch and text probe to the same basis. Key the cached `textProbe` by basis; compute it under Index role to avoid a gratuitous role switch before the first image. |
| `core/data/.../ml/CoreMlGateway.kt`, `MlResultsBridge.kt` | Replace `MODEL_TEXT`/`ImageVectorPage.MODEL` checks with the actual runtime target and returned vector marker. Reject delayed old-process pages. Ingest a homogeneous batch through existing `index.put(batch.model, ...)`. Update per-photo indexed/readiness checks to the current producer. |
| `core/data/.../search/FlatVectorIndex.kt`, `SearchEngine.kt` | Retain tagged embeddings in caches. Verify query basis against refreshed active space **inside the index mutex**, including attribute queries/refinement. Atomically deactivate old catalog space when the target changes, before serving old vectors; reject mismatches calmly. Reset resident vectors when no space is active. |
| `core/data/.../search/DocumentClassifier.kt` | Key probe cache and document-label provenance to the basis; reject mismatched probes and invalidate stale document evidence. Stored-image queries and `vectorsFor` must not mix snapshots across a transition. |

## Traps found in actual main source

- `MlHost.start()` currently calls `semanticIndex.recover(ledger.maxPayloadRef(EMBED_IMAGE)+1)`
  **before** `requeueStaleKeys()`. `maxPayloadRef` is node-wide, not basis-scoped. Using it on a
  fresh basis directory would create/read nonexistent rows at the old high-water mark. Existing
  `MlDatabase.requeueStale` clears payload references, digests, attempts and leases; reorder first,
  or add a current-node-key-filtered high-water query. Keep face recovery independent.
- `FileSlot.version` and `descriptor.version` are final constructor snapshots. Updating only an
  override getter or resolver preference leaves stale DAG/coverage keys. Constructor pinning
  avoids that disagreement.
- `FlatVectorIndex.put` already deletes other-model vectors and activates the new model in one
  transaction. But it acts only when nonempty updates arrive: without a separate target-change
  invalidation, old CPU coverage/results remain visible until the first GPU page.
- `CoreMlGateway` currently skips pages whose cursor does not advance before considering model
  identity. An empty new-basis page therefore cannot establish a transition on its own. Runtime
  target state must be processed independently of image cursor progress.
- `SearchEngine` discards `Embedding.Ok.model`; both its cache and the executor cache hold bare
  values keyed by query text. Equality at ingestion alone cannot stop an old cached CPU query from
  scoring a new GPU index.
- Every GPU→CPU fallback path matters: initialization, invocation, watchdog recovery, OOM and
  per-input qualification. Returning a reference/fallback tensor as success defeats every later
  marker check if it is stamped with the requested configuration.

## Gates before enabling a GPU candidate

Host regressions must exercise wire/tag round trips; marker changes for every producer field;
wrong-space rejection after index refresh; stale page/cache/probe races across process/config
changes; basis transition before the first new image; crash/resume WAL high-water recovery; and
strict-GPU failures that publish no vector or completion row. Preserve existing consent, revision,
privacy, coverage and lifecycle tests. One Gradle invocation at a time; scope formatting to changed
Kotlin files.

Device gates remain **UNMEASURED by this design**: independently pinned CPU/GPU repeats; Query
GPU/NONE equivalence; larger-than-50-image retrieval with labelled positives/distractors and the
registered ranking gates; text/token/dtype memory sweeps; repeated role switches with stage-labelled
external PSS; warm semantic results inside the existing deadline; and sustained indexing/thermals.
With ten images, top-10/top-50 set agreement is vacuous. Record build hash, installed APK hash,
thermal/battery state and actual backend for every device experiment. No GPU default, CPU/GPU mix,
memory-budget increase or one-way schema change is authorized by the existing smoke numbers.
