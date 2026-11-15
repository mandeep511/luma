# 05 — Runtime design and invariants

Read this before changing the pipeline. It states shape and rules, not numbers: model, backend,
dtype, width, prefixes and token budgets all belong to [02-config.md](02-config.md). Numbers tagged
`MEASURED` here are latency/throughput evidence only; history is in [04-failures.md](04-failures.md).

## 1. Pipeline

```
asset ──claim──▶ decode ──▶ embed ──▶ persist ──────────▶ commit ──▶ cursor
             (thumb / 512 px JPEG)  (one invoke per image)  (WAL append      (ledger row  (migration
                                                            + tombstone)      per asset)   progress)
publish   one atomic journal write replaces the active space, only after every batch is durable
delivery  index rows join *committed* ledger rows; an uncommitted vector is never published
query     text ──▶ encode (same engine, preempts the producer) ──▶ ANN (3-stage) ──▶ fuse with
                   lexical/OCR/metadata ──▶ UI
```

## 2. Spaces

Identity: `VectorSpace(producer, backend, model, prep, dims)` → `marker()` =
`producer|backend|model|prep|dims`. `prep` carries the token/vision budgets and, for accelerated
spaces, the activation dtype; a debug engine shape adds a tag. **Any** field differing is a different
space — a shared width is not evidence of a shared space. (`core/ml-scheduler/src/main/kotlin/app/
luma/core/ml/space/VectorSpace.kt`)

Record: `SpaceRecord(active, target?, state, migrationId?, completedBatches, totalBatches)` in
`<noBackupFilesDir>/space/space.txt` (`FileSpaceJournal`), written atomically (temp + fsync + rename).
The catalog reads that same file, so there is one publication boundary. (`SpaceGate.kt`)

| state | read (semantic) | write (append) | notes |
|---|---|---|---|
| `Active` | only `active` | only `active` | complete corpus |
| `Rebuilding` | only `active` — the old corpus, untouched | only `target` | the target is never rankable, even when every batch of it is durable |
| `Paused` | `active` **iff** its backend is CPU | nothing | accelerator loss; the stream never continues on another backend |

Mismatch is rejected three times, independently: by the writer (`SpaceGuard.requireAppend`, with the
space recomputed *after* the invoke so a mid-batch fallback is caught), by the query
(`SpaceGuard.requireSemantic` on the vector's space), and by the index files
(`VectorIndex.declareSpace`/`requireSpace` compare the persisted header).

A mixed corpus is structurally impossible: each space owns its own directory and header
(`<root>/<backend>-<hash>`, the adopted legacy CPU space keeps the root), the ledger's node key
carries the space token so queued work is per-space, and publication is one atomic write. The worst
an aborted migration leaves is an unreferenced target directory.

## 3. Roles

`EmbeddingRole { Index, Query }` still decides **which stage** a call exercises and **which space**
its vector belongs to (`BackendPlan.spaceFor`): a query's text stage follows the active corpus's
backend (`QuerySpaceBackend`), so a CPU corpus is queried with a CPU encoder while a GPU corpus
drains.

**In the current GPU configuration `pinnedTo(role)` is the identity.** Both roles resolve to one
engine shape, one engine serves both, and a query neither parks, reopens nor builds anything.
(`core/ml/src/main/kotlin/app/luma/core/ml/models/EmbeddingRoles.kt`)

A reopen happens only on a genuine shape change: the query's text stage following an active space on
another backend, a debug engine-shape override, or a fallback that moved the plan. Guarantee:
`EmbeddingGemmaSlot.ensureShape` closes the live handle *before* opening the replacement, never with
an invoke in flight, so two engines are never alive (`maxLive == 1` is asserted by
`EmbeddingRoleSwitchTest`).

## 4. Preemption

A search during a drain must answer from the engine the producer is already using. `MEASURED` on
Pixel 9: query answer 0.3–1.0 s, invoke ≈1.0 s, drain ≈32 images/min in the same session.

| element | mechanism | file |
|---|---|---|
| yield point | the bulk **item boundary**: `QueryYield.stopBeforeItem` polled before each item's decode/invoke, `awaitClear` before a batch starts | `core/ml/.../pipeline/QueryYield.kt` |
| mutex | one fair `ReentrantLock`; a query announces (`preemptRequested`), then takes a fair turn | `core/ml/.../models/EmbeddingPriority.kt` |
| query bound | `QUERY_ENGINE_WAIT_MILLIS` (1.5 s), then `EmbeddingQueryBusy` → `UnavailableReason.Throttled` → answer from what is already embedded | `core/ml/.../models/Slots.kt` |
| bulk bound | the producer waits for a query at most `QueryYield.yieldNanos` (8 s), then proceeds | `QueryYield.kt` |
| in-flight invoke | never cancelled: it finishes, its vector is persisted and its outcome kept | `Slots.kt` |
| unstarted item | never decoded further, never appended, absent from the outcome list → the runtime releases it | `core/ml/.../pipeline/BulkExecutors.kt` |
| clearing | the query's counter is decremented in `finally`; an aborted query cannot latch the flag | `EmbeddingPriority.kt` |

A native invoke is never cancelled because closing an engine with a call in flight can kill the
process (`INFERRED`: established in-tree by the watchdog design, not re-measured this pass). The
price is bounded: the worst wait is *one* invoke. The stop check also precedes the next decode, so a
yield never pays for an extra decode.

Residency warm-up runs on the bulk side of the mutex, so a query winning the engine for ~200 ms
cannot turn a healthy climb into a "not prepared" checkpoint. The old `synchronized(model)` wrappers
are gone: they queued queries behind an invoke on an unfair JVM monitor.

## 5. Durability

Ordering rule, every batch: `append` (WAL; tombstones the asset's previous rows) → `flush` (fsync
segments + dead bitset + the row watermark) → ledger commit → cursor
(`MigrationProgress.onBatchCommitted`, monotonic, `Rebuilding` only). **Nothing advances before the
flush.**

Watermark: `rows.count` is written by `flush`. `VectorIndex.recover(ledgerHint)` keeps
`max(ledgerHint, durable)` and drops the unflushed tail; the ledger hint is a lower bound only (a
re-keyed migration reports 0). (`core/ml/.../vector/VectorIndex.kt`)

| crash / abort point | corpus state | recovery |
|---|---|---|
| before decode, after decode | nothing appended | row released, re-claimed |
| during invoke | nothing appended | process dies with the call; row re-claimed |
| after append, before flush | unflushed tail | dropped by `recover` |
| after flush, before ledger commit | durable but uncommitted row | never delivered (delivery joins committed rows); re-claimed and replaced |
| after commit, before cursor | committed row | batch replayed; re-claim replaces the row |

Idempotent re-claim: `append` is keyed by asset id and tombstones older rows of the same asset, so a
re-embed leaves exactly one live row per `(media_id, model)`. Repeating a batch cannot duplicate.

## 6. Terminal states

Every query ends as results, a calm empty/not-ready panel, or an honest `TimedOut`. No phase may leave
an open spinner.

| phase | bound | on expiry |
|---|---|---|
| coverage snapshot (cosmetic) | 1.2 s | empty coverage; the answer proceeds |
| lexical / metadata | 2 s | reported as `TimedOut`, never as "no match" |
| semantic | 2.5 s | lexical kept, `RuntimeBusy` (a note, not a wall) |
| whole query | 4.5 s | `TimedOut`; whatever arrived stays on screen |
| failed collector | — | terminal state, then resubscribe after 250 ms |

(`core/data/.../search/CatalogSearchRepository.kt`, `feature/search/.../state/SearchController.kt`)

- A superseded query is cancelled by `collectLatest` and rethrows without writing state: the newer
  query owns the surface.
- `Preparing` expires as soon as `observeEncoderReady()` reports ready, and the same query is retried
  once (edge-triggered, one per query).
- Copy: results under a partial index → "Searched N of M · indexing continues"; timeout → "Search took
  too long"; genuine unavailability keeps its own language. The coverage ring is determinate
  (`indexed / total`), so it reads as progress and cannot animate forever.

## 7. Invariants

Each is falsifiable; the test that pins it is named.

1. **One engine alive.** At most one handle exists at any instant, across mixed index/query load.
   `EmbeddingRoleSwitchTest`, `QueryPreemptionTest`.
2. **Never rank across spaces.** A query vector is ranked only when its space equals `active`, and the
   index header must match it. `SpaceGateTest`, `VectorIndexSpaceTest`.
3. **Never advance a cursor before a durable commit.** Killing the process between append and flush
   loses rows and leaves the cursor unchanged. `PreemptedBatchTest.aCrashBetweenInvokeAndCursor…`,
   `SpaceGateTest.recordProgressIsMonotonicAndDurable`.
4. **Never cancel a native invoke.** No interrupt, no close while an invoke is unsettled; a timeout
   records a fallback and waits. `QueryPreemptionTest.aQueryGivesUp…`.
5. **A search never waits unbounded.** Every query reaches a terminal state inside the total bound;
   the encoder wait never exceeds `QUERY_ENGINE_WAIT_MILLIS`. `QueryPreemptionTest`,
   `SearchControllerTest`.
6. **A published space is complete or explicitly partial.** `complete()` is only legal from
   `Rebuilding`, and the UI states coverage whenever the active space is partial.
   `SpaceGateTest.publishingIsTheOnlyWayToRankTheNewSpace`.
7. **An unstarted item is never persisted.** No outcome means released and re-claimed, not a
   half-written row. `PreemptedBatchTest.preemptionAtEveryBoundary…`.
8. **Re-claim replaces, never duplicates.** One live row per asset after any number of aborts.
   `PreemptedBatchTest.anAbortedItemIsReclaimed…`.
9. **A query burst cannot stall the drain.** The yield wait is bounded and the flag is cleared in
   `finally`. `QueryPreemptionTest.repeatedQueriesCoalesce…`,
   `PreemptedBatchTest.awaitingAQueryIsBounded…`.
10. **The query path never writes the journal.** `state`/`active` change only through
    migrate / complete / cancel / pause. `PreemptedBatchTest.aYieldNeverTouchesTheSpaceRecord…`.
11. **A shape change never overlaps itself.** A reopen closes before it opens, and an unsettled
    invoke blocks it. `EmbeddingRoleSwitchTest`.

## 8. Where it lives

| responsibility | file |
|---|---|
| space identity, record, guards, transitions | `core/ml-scheduler/src/main/kotlin/app/luma/core/ml/space/VectorSpace.kt` |
| journal + gate + migration progress | `core/ml-scheduler/.../space/SpaceGate.kt` |
| corpus directory per space | `core/ml/src/main/kotlin/app/luma/core/ml/vector/VectorSpaceIndex.kt` |
| WAL rows, watermark, recovery, scan | `core/ml/.../vector/VectorIndex.kt` |
| role policy, space of a vector | `core/ml/.../models/EmbeddingRoles.kt` |
| engine lifecycle, shape, query bound, watchdog | `core/ml/.../models/Slots.kt` |
| invoke mutex + query priority | `core/ml/.../models/EmbeddingPriority.kt` |
| bulk yield point | `core/ml/.../pipeline/QueryYield.kt` |
| batch loop, append order | `core/ml/.../pipeline/BulkExecutors.kt` |
| query task, space guard on encode | `core/ml/.../pipeline/AndroidTaskExecutor.kt` |
| publication, migration, auto-adoption | `core/ml/.../service/MlHost.kt` |
| phase bounds, fusion, semantic deadline | `core/data/.../search/CatalogSearchRepository.kt`, `SearchEngine.kt` |
| terminal states, own bounds, retry | `feature/search/.../state/SearchController.kt` |
| copy and the progress ring | `feature/search/.../ui/SearchStatus.kt`, `SearchStates.kt` |
