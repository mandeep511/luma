# Search hang / silence analysis — 21 November 2026

> **Status addendum (same day, later pass).** The two client-side findings are fixed: interactive
> `embedText`/`embedRegion` now bound the runtime await at 8 s and return `RuntimeBusy` instead of
> hanging, and image search encodes an unindexed example photo through `MlTask.EmbedImage` (wire12)
> with a stored-vector fast path. The lexical-timeout split and the scheduler's own terminal
> admission outcome remain open; see the minimal-fixes section.

Scope: why text and image ("find similar") search show nothing on a library with 6,979 of 21,812
photos embedded, and why `app.luma.debug.SEARCH_PROBE` wrote no file and ANR'd at 60 s with no
exception. Read-only; no device commands run.

Labels: **[measured]** = supplied verified device fact; **[documented]** = a code comment or
`docs/features/search.md`; **[inferred]** = read from code; **[hypothesis]** = plausible runtime state
not yet proven on device.

## Top conclusions

1. **[inferred]** The probe's decisive call is unbounded: `mlGateway.embedText` → `MlClient.run`'s
   `result.await()` with **no timeout** (`core/ml/.../client/MlClient.kt:294`; `CoreMlGateway.kt:198-202`
   passes no deadline). If `:ml` never answers, the coroutine never returns, `pending.finish()`
   (`DebugIndexReceiver.kt:356`) is never reached, and the broadcast ANRs with nothing logged.
2. **[inferred]** On a cold `:ml`, requests park on `host.ready`: `MlBinder.submit` does
   `host.ready.await()` (`MlService.kt:129`), completed only at the end of the serial cold-start chain
   in `MlHost.start()` (`MlHost.kt:489-537`), including `requeueStaleKeys` over the ledger (`522-531`).
   Slow or throwing, `ready` never completes; the client bounds only the *bind* (3 s, `MlClient.kt:268`).
3. **[inferred]** The server enforces no deadline: `MlRuntime.run` awaits the submission
   (`MlRuntime.kt:348`), interactive quanta wait with `admissionTimeoutMillis = null` (`813-822`; load
   `946-948`), and the invoke is `NonCancellable` (`836`). The admission watchdog is `Load`-only
   (`785-808`), so a wedged `embed.text` Invoke is silent; `deadlineNanos` is only EDF order
   (`Conductor.kt:227`).
4. **[inferred]** Text can show nothing with 300 FTS rows: the whole `lexicalHits` call (FTS + objects
   + collections + documents + fuzzy) shares one 2 s bound and a timeout **discards all rows**
   (`CatalogSearchRepository.kt:128-137`); `lexicalHits` also drops a whole row when an earlier column's
   marker disagrees with the Kotlin token check (`SearchEngine.kt:626-631`); `plan()` is unbounded
   (`135-170`).
5. **[inferred]** An unavailable encoder must not empty a text result — `hits.isNotEmpty()` wins in
   `SearchController.mode` (`SearchController.kt:208-217`). Emptiness must be pre-coarse (plan/DB) or a
   coarse timeout, compounded by a stale `unavailable` that `finishQuietly` will not overwrite (`646`)
   and a retry that fires only for `Preparing` (`530-534`).
6. **[inferred]** Whole-image search uses the catalog vector (`FlatVectorIndex.vectorOf`), not the
   encoder, so 14,833 photos have no vector; null is mislabeled `IndexNotStarted`
   (`SearchEngine.kt:461-463`) and the "similar" copy hides the reason (`SearchStates.kt:197-199`).
   Region search always fails: `embedRegion` is unimplemented and returns `ModelMissing`
   (`CoreMlGateway.kt:257-263`), and the coarse image phase is skipped for regions
   (`CatalogSearchRepository.kt:139-141`).

## A. Which call can block forever

**A1. Contract hole: a result with no wait bound.** `CoreMlGateway.embedText` calls
`ml.run(MlTask.EmbedText(...), Interactive, supersede)` with no deadline (`CoreMlGateway.kt:196-203`).
`MlClient.run` awaits a `CompletableDeferred` forever (`MlClient.kt:285-299`, await at `294`);
`MlClient`'s only timeout is the 3 s bind (`263-269`). State: service connected, `submit` accepted,
`pending[id]` present, no `onResult`. No log: the gateway logs only `MlResult.Failed`/`Unavailable`
(`246-254`). The probe's `goAsync()` + `onboardingScope.launch` (`LumaApplication.kt:43-46`) means
`onReceive` is not blocked, but an unfinished `PendingResult` ANRs at 60 s, so a suspended call is
indistinguishable from a hang.

**A2. Cold-process blocker: `host.ready`.** `MlBinder.submit` launches
`host.scope.launch { host.ready.await(); … runtime.run(…) }` (`MlService.kt:127-161`). `ready`
completes once at `MlHost.kt:536`, after `releaseOrphanedClaims`, `requeueStaleKeys` over the whole
ledger (`510-531`) and `resumeSpace()` (`534`). On a 21 k-photo ledger after a producer/space bump that
is a large serial pass, and `start()` has no `finally`: a throw in the `SupervisorJob` child leaves
`ready` incomplete forever.

**A3. Synchronous binder call into parked threads.** `MlClient.send` runs `svc.submit(...)`
synchronously (`MlClient.kt:343`); `submit` is not `oneway`, so it needs a free `:ml` binder thread.
Four AIDL methods `runBlocking { host.ready.await() }` on their binder thread: `imageVectorPage`,
`ocrPage`, `objectPage`, `facePage` (`MlService.kt:86-112`), plus `assetIdsAfter`/`forget`/`setHidden`/
`setIndexPolicy` (`203-232`). `MlResultsBridge` keeps four paging collectors alive
(`MlResultsBridge.kt:171-231`). **[hypothesis]** With `ready` stuck these park binder threads; once the
pool is exhausted `svc.submit` itself blocks, and no timeout around `result.await()` helps. This is why
"the probe never reached `embedText`" cannot be excluded from outside.

**A4. Server waits that ignore the client.** `MlRuntime.run` → `sharedFlight` (`687-732`) →
submission await (`348`). `ScopeImpl` uses `admissionTimeoutMillis = null` (`763-764`) and awaits
`req.grant` unconditionally (`822`); the comment concedes it: "an interactive load waits for its grant
as long as it must" (`1026-1027`). The invoke is `withContext(NonCancellable + lanes.dispatcherFor(lane))`
(`836`), so cancelling the client only removes the waiter. `EmbeddingGemmaSlot.computeQuery` bounds
only the fair-mutex wait (1.5 s, `Slots.kt:436`, `1096`), then runs under `synchronized(lock)` (`468`),
which may open the engine or invoke: the accelerator invoke has a watchdog (`674-731`), the **CPU
invoke does not** (`528-531`), and the engine open is not covered. **[inferred]** A cold/wedged open or
CPU invoke pins that lock forever; later queries fail the 1.5 s wait and report `Throttled`
(→ `RuntimeBusy`).

**A5. Earlier probe steps.** The probe runs `engine.plan` (`DebugIndexReceiver.kt:265`),
`engine.textHits` (`272`), then `embedText` (`273`). `plan` is unbounded with `dao.personNamed`
(`SearchEngine.kt:135-160`, `155`); `textHits` is an unbounded FTS read with four `snippet()` calls and
`bm25` (`173-199`). Neither logs. Face calibration completing in seconds shows the catalog is not
globally locked, which lowers but does not remove DB contention. Hence D4.

## B. Why text shows nothing when the lexical SQL returns hits

| Step | Code | Failure |
|---|---|---|
| coverage | `CatalogSearchRepository.kt:120-122` | 1.2 s timeout → `SearchCoverage.Empty` → `total=0` → `partial=false`, so an empty answer reads `NoResults` ("no such photo") instead of `NotReady`. |
| plan | `:123`, `SearchEngine.kt:135-170` | Unbounded `personNamed`; a DB stall means **no emission**. A throw lands `TimedOut` with zero hits (`SearchController.kt:585-592`). |
| lexical | `:128-137` | One 2 s bound around `lexicalHits`; on timeout `lexical=emptyList()`. **All 300 FTS rows discarded** even if the FTS read itself was fast; later phases fuse the empty list, so they can never return. |
| ranker | `SearchEngine.kt:620-707` | Rows survive only with a marker and a successful `columnMatch`. `?: continue` at `626-631` (also `634`, `643`, `650`) skips the **whole row**, not just that column, so a tokenizer disagreement hides a valid OCR/path match. |
| coarse emit | `:142-148` | Only after plan + coverage + lexical. 1.2 s + 2 s + a slow plan can exceed the 4.5 s surface bound; then nothing is emitted. |
| semantic | `:161-184`, `SearchEngine.kt:357-368` | Fuses into the list; can add, never restore. `semanticUpdates` waits up to `PREPARATION_COMPLETION_WAIT_MS = 60_000` (`362`, `1149`), longer than the surface bound. |
| mode | `SearchController.kt:208-217` | `hits` → `Results`; not Final → `Searching`; `partial || unavailableNow != null` → `NotReady`; else `NoResults`. 6,979 < 21,812 makes `partial` true, so empty is almost always `NotReady` — correct. |
| controller | `543-602`, `644-652` | `run` does **not** reset `unavailable`; a new query that times out before any phase keeps the previous reason (`646`). |
| retry | `524-541` | The one retry fires only for `Preparing`; a `TimedOut` from an overrun gets none. |
| UI | `SearchContent.kt:316-344` | `Searching` is an empty spacer, so a pre-coarse stall looks like a blank screen. |

**Correct, not bugs:** lexical hits surviving an unavailable encoder; `NotReady` on a partial index; a
superseded query not going terminal. **Real bugs:** the all-or-nothing lexical timeout, the
`?: continue` row drop, the unbounded `plan`, stale `unavailable`, the retry gap. There is no
`CatalogSearchRepository` test, which is why the discard policy is unobserved.

## C. Why image search fails

**C1. Whole image (`region == null`) — no encoder.** `semanticHitsBody` takes
`index.vectorOf(mediaId)` (`SearchEngine.kt:461-463`) and returns `IndexNotStarted` when null.
`vectorOf` refreshes and requires the slot and an exact `currentImageSequence` match
(`FlatVectorIndex.kt:217-233`). **[measured]** 6,979 vectors exist with matching identities, so those
photos can rank. **[inferred]** The other 14,833 have no vector; calling that "semantic search not
started" is wrong, and the `similar` branch prints generic copy before any reason
(`SearchStates.kt:197-199`). This alone makes find-similar fail on most photos.

**C2. Region (`region != null`) — guaranteed failure.** `embedRegion` returns
`Unavailable(ModelMissing)` and is documented unimplemented (`CoreMlGateway.kt:257-263`). The coarse
phase skips image work for regions (`CatalogSearchRepository.kt:139-141`), so the first emission has
no hits and no reason; the final reports `ModelMissing`. `FindSimilarRoute` passes a region when the
navigation has one (`SearchNavigation.kt:52-58`) and the wardrobe path passes a box
(`ItemDetailController.kt:139`). **[inferred]** Every region query answers "model missing" although
the pack is present.

**C3. Cold stall before the first image emission.** `coarseVisual` calls
`engine.semanticHits(plan, coarse = true).first` with **no timeout**
(`CatalogSearchRepository.kt:138-141`). It bypasses `prepareText` (`SearchEngine.kt:315`) but not
`FlatVectorIndex.search`: `refreshLocked` (paginated `vectorsAfter`, `maxSeq`, a `criticalWrite` at
`FlatVectorIndex.kt:140-144`) and `visibleLocked` (a 21,812-id join, `164-180`, `SearchDao.kt:220-230`),
then the cosine scan and 600-row validation. **[hypothesis]** On a cold process this can exceed 4.5 s;
the flow is cancelled before `emit(Coarse)`, so the query lands `TimedOut` with zero hits and no vector
reason. **C4:** the encoder is not the image culprit; an encoder wedge explains failing text
semantics only.

## D. Minimal, honest fixes

**D1. No interactive call waits forever.** (1) `CoreMlGateway.embedText`:
`withTimeoutOrNull(EMBED_TEXT_BOUND_MS = 3_000)` around `ml.run`; on null log and return
`Unavailable(TimedOut)`. (2) `MlClient.run`: bound `result.await()`; on timeout `pending.remove(id)`,
`svc.cancel(id)`, log, return `Unavailable(Restarting)`. (3) `MlBinder`: every
`runBlocking { host.ready.await() }` becomes `withTimeoutOrNull(READY_BOUND_MS)`; `submit` must
**deliver** `Unavailable(Restarting)` (so the probe writes a file); paging returns null/false.
(4) `MlHost.start`: `try { … } catch (t) { Log.e(…, t) } finally { if (!ready.isCompleted)
ready.complete(Unit) }`, plus `"host ready ms=…"`. (5) `SearchEngine.warmDetached`: bound the detached
encode and map a timeout to `Unavailable(TimedOut)` so `textWarm` cannot pin every later query to
`Preparing`.

**D2. A slow enrichment can never discard text results.** (1) `SearchEngine.plan`:
`withTimeoutOrNull(PLAN_LOOKUP_BOUND_MS = 300) { dao.personNamed(t) }`; on timeout keep `text` and log.
(2) Split `lexicalHits` into `lexicalCore` (FTS rows + snippet groups) and `lexicalExtras` (objects,
collections, documents, fuzzy), each with its own `withTimeoutOrNull`; return core even when extras
time out. (3) Replace `?: continue` with a per-column skip (`columnMatch(...)?.let { add }`).
(4) `CatalogSearchRepository.search`: bound `plan` (300 ms) and emit `Coarse` + `TimedOut` if it fires;
emit `lexicalCore` under its own bound before extras; pass the image-coarse reason into the coarse
emission. (5) `SearchController.run`: clear `unavailable`/`hasVisualResults` at the start of a
non-blank query; `finishQuietly` always sets its reason (or takes `force`). `watchEncoder` retries once
when ready and `(unavailable == Preparing || (unavailable == TimedOut && hits.isEmpty()))`.
(6) Align `PREPARATION_COMPLETION_WAIT_MS` with the ~3 s surface budget.

**D3. Image search tells the truth.** (1) `CoreMlGateway.embedRegion`: return `DeviceUnsupported`
(existing copy) — or add `SearchUnavailable.Unsupported` and handle it in `SearchStatus.kt:192-207`.
(2) `SearchEngine.semanticHitsBody`: an example image with no vector returns a distinct
`ExampleNotIndexed`, never `IndexNotStarted`. (3) `CatalogSearchRepository`: bound `coarseVisual` and
emit its timeout as a reason; log `index.size`/`modelName` **after** refresh (the probe reads them
before, so cold runs print `0`/`null`). (4) `SearchStates.kt:197-199`: prefer the generic "similar"
copy only when `unavailableNow == null`.

**D4. The probe leaves evidence on every path.** Log `probe step=…` around `plan`, `textHits`,
`index.size/model` (before and after refresh), `embedText`, `index.search`, `engine.semanticHits`, and
the write. Wrap each in `withTimeoutOrNull(STEP_BOUND_MS)`; on timeout append `step=<name> timeout` and
write the file. Write the file **before** the first call so a killed receiver still leaves a
`probe-*.txt` with the last completed step, and include `e.toString()`.

**D5. Tests.** `CoreMlGatewayEmbedTextBoundTest`: `FakeMl.run` suspends 30 s → `TimedOut`, elapsed
< 5 s (`GatewayFakes.kt` supports this). `SemanticDeadlineTest`: region plan → `DeviceUnsupported`/no
hits in <1 s; example with no vector → `ExampleNotIndexed`. `LexicalBudgetTest`: >300 FTS matches
returned independently of extras; a rejected marker does not suppress the OCR/path hit on the same row.
`SearchControllerTest` (no hang case today): (a) `Coarse` with hits then never completes → after 4.5 s
`mode == Results`, hits kept, `running == false`; (b) never emits → `NotReady` + `TimedOut`; (c) a
previous `Preparing`/`TimedOut` is cleared on the next query. `SearchEmptyStateTest`: find-similar on
an unembedded photo renders the reason, not generic copy.

## E. Device evidence plan

Never `pm clear`/uninstall; read-only commands only.

1. **ANR record.** `adb logcat -b events -d | grep -E "am_anr|am_crash"`; `adb logcat -d | grep -E
   "SEARCH_PROBE|AndroidRuntime"`; `run-as app.luma.gallery.debug ls files/search-probe` to prove no
   file for the failed run.
2. **One warm UI query.** `adb logcat -c`; `adb logcat -s LumaSearch LumaIndex LumaSpace`; type
   `screenshot`. Read: `ui query start` (`SearchController.kt:565`); `exact … fts=… sources=… hits=…
   ms=…` (`CatalogSearchRepository.kt:143-147`) — `hits>0` means text renders; `sources=0` with
   `rows>0` (after D4) means the ranker dropped rows; no line means the plan/DB stalled;
   `lexical phase exceeded 2000ms` (`131-134`) means 300 rows were discarded; `ui phase=Coarse …`
   (`636-640`); `semantic hits=… unavailable=…` (`SearchEngine.kt:329-333`); `ui query done … mode=…`
   (`597-601`); `ui terminal=timeout` (`644-652`).
3. **Encoder branch.** `embed.text role=Query … ms=…` exists only on success
   (`AndroidTaskExecutor.kt:294-298`). With `RuntimeBusy ms=2500` and no `embed.text`, look for
   `EmbeddingGemma.query waits for the engine open` (`Slots.kt:440-444`), `text encode could not
   preempt indexing` (`AndroidTaskExecutor.kt:287-291`), and `admission pending` (`MlRuntime.kt:806`).
   A stuck **Invoke** prints no admission line; that absence is itself A4 evidence.
4. **Cold start.** After the broadcast look for `startup lease release` (`MlHost.kt:512`), `producer
   bump requeued` (`531`), `load start/committed`. If absent, `ready` has not completed (A2); a second
   probe after opening the app once should be fast.
5. **Image.** `SEARCH_PROBE` exercises text only. Run an image step (or `SEARCH_TIMING`) and read
   `indexSize` after refresh, `spaceModel`, `ui=`. `indexSize>0` + `ui=0` selects a query/visibility
   problem; `indexSize=0` selects space/journal or DB bind; a region query should log
   `unavailable=ModelMissing` today (C2).
6. **Acceptance after D1.** A cold probe always writes `probe-*.txt` with `TimedOut` or `Restarting`
   within ~3 s, and `ui query done` always appears within 4.5 s.

| Observation | Conclusion |
|---|---|
| `exact … hits>0`, `mode=Results` | Text healthy; report is semantic/image only. |
| `exact … hits=0`, no `lexical phase exceeded` | `plan`/DB never answered. |
| `lexical phase exceeded 2000ms`, then 0 hits | The 2 s all-or-nothing discard. |
| No `exact` line, `ui terminal=timeout` | Pre-coarse stall. |
| `RuntimeBusy ms≈2503` with `exact` hits intact | Encoder wedged; exact list is correct. |
| No `embed.text`, no `admission pending` | Silent Invoke wait (A4). |
| Probe writes `Restarting` on a cold run | `ready`/bind bound fired (A2), expected after D1. |
| Probe writes nothing, ANR repeats | Bound not in place, or `svc.submit` parked (A3). |

## Bottom line

Text has 300 exact rows and an engine path that can return them; the repository can discard them (one
budget around FTS + enrichment), the planner can stall before any emission, and the controller can keep
a stale reason. An encoder wedge removes only semantic refinement, never the exact list — today a
timeout in the wrong place does. Image search depends on that one photo's catalog vector (two thirds of
the library have none), region search is unimplemented and mislabeled `ModelMissing`, and the pre-emit
image phase is unbounded on a cold index. The highest-value change is the probe step log plus the
gateway call bound: it turns a silent 60 s ANR into a written, timestamped reason and gives the main
agent the evidence to choose between A2 and A4.
