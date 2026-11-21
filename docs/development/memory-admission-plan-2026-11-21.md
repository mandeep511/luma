# Memory admission plan — 21 November 2026

> **Status addendum (same day, later pass).** The interactive symptom got a truthful backstop:
> `CoreMlGateway.embedText/embedRegion` bound `MlClient.run` at 8 s. The admission/residency
> defects in this plan remain the primary runtime lane; no budget formula or release path was
> changed in the pass that added the bound.

Status: analysis and plan; no device measurement in this pass. Follows the
[21 November audit](../research/people-indexing-audit-2026-11-21.md) P0 row and W14/W15 in
[open-work](open-work.md). Evidence labels: **M** measured in the audit · **D** documented in
code/spec · **I** inferred by tracing code · **H** hypothesis the measurement plan must decide.
Non-goals: no blind budget increase, no disabling thermal/memory gates, no restart used to hide
the fault, no change to the pinned space or launcher artwork.

## 1. Admission/residency state machine

**Budget.** `MlHost.initialMemory` (`MlHost.kt:367-377`) seeds a `MemoryReading`; `SystemMonitor`
samples `availMem`, `threshold` and process private resident at 1 Hz (`ProcessPieces.kt:347-355`,
`resident = (privateDirty + privateClean) × 1024`). `MlRuntime.updateMemory`
(`MlRuntime.kt:472-485`) calls `MemoryBudget.compute` (`Residency.kt:90-103`):
`credit = min(declaredUsed, processResident)`; `dynamic = credit + avail − threshold − 200 MB −
10 % avail`; `budget = min(tierCap, dynamic) × lmkPenalty`. `tierCap` is 320 MB ≤4.5 GB, 700 MB
≤6.5 GB, 1.1 GB ≤10 GB, else 1.8 GB (`82-88`). Units are consistently bytes/binary MiB (the log's
"Mb" is cosmetic); **no unit or double-count defect was found in the formula (I)** — the credit
term only adds bounded resident bytes back and can never lower the budget.

**Declared sizes are synthetic.** `FileSlot` builds `bytesAt = [0, 0, h/8, 3h/4, 7h/8, h]`
(`ModelSlot.kt:190-200`) from a hand-picked `hotBytes`. Semantic `h = 700 MB` for both CPU and GPU
(`Slots.kt:95`); ArcFace 480 MB (`1175`); YuNet 8 MB (`1120-1127`). Thus semantic Mapped = 87.5 MB,
Prepared = 525 MB, Mapped→Prepared delta = 437.5 MB — exactly the audit's numbers (I). The
all-Mapped floor of the nine registered slots is ≈272 MB (I), which brackets "declared 87–235 MB":
the audit saw the process with its heavy engines closed. Nothing is mapped at `Mapped`: `stepUp`
only verifies files there and calls `open()` at `Mapped → Prepared` (`ModelSlot.kt:218-223`), so
the 87.5 MB "Mapped" credit is not a measured resident set (I).

**Reservation.** `ScopeImpl.acquire` pins (`MlRuntime.kt:888`), then climbs one level at a time
via `reserve(model, next, now, interactive, hintOnly)` (`895-1017`). `reserve`
(`Residency.kt:425-556`) replaces the model's `reservedUp`, applies the single-heavy rule, and
evicts the lowest-retention unpinned victim one level at a time until
`occupiedBytes + delta ≤ budget`. `occupied = Σ bytes(max(level, reservedUp))` (`303-307`);
`used = Σ bytes(level)` (`297-301`); `pending = occupied − used` (`309`). `commitUp` blindly raises
the level (`729-736`); `cancelReservation` is the only rollback and runs on a Load failure
(`MlRuntime.kt:952-955`). `NoRoom.neededBytes` is a **delta**, not total demand (`187-195`), so
"need < budget" is not a contradiction; compare `occupied + delta` (W14, D).

**Step-down and release.** `stepDown` calls `host.stepDown`, lowers the level, bumps
(`721-727`). `FileSlot.stepDown` calls `release()` **only when `from == Prepared`**
(`ModelSlot.kt:229-235`): `Hot → AccelResident` and `AccelResident → Prepared` are no-ops yet both
lower declared bytes. `EmbeddingGemmaSlot.release` defers when a bake-off or abandoned native
invoke still owns the engine (`Slots.kt:365-382`) and returns normally; residency cannot tell and
records Mapped. The deferred close is retried only on a later compute (`recoverIfSettled`,
`651-672`). `trim` skips pinned models (`Residency.kt:742-748`); UI_HIDDEN caps at Prepared,
BACKGROUND at Mapped (`MlRuntime.kt:458-468`), so UI_HIDDEN frees no FileSlot engine.

**Interactive vs bulk.** `EmbedText` is C0 and acquires `Prepared` (`AndroidTaskExecutor.kt:259-262`);
`EmbedImage` is C3, acquires `Prepared`, and holds the lease for the whole batch
(`BulkExecutors.kt:135-136`), yielding at item boundaries on `queryWaiting()` (`127-128`, `165`).
Face streams are priority 1, semantic priority 2 (`Slots.kt:102,1131,1180`). The lane-share
handover (`Residency.kt:568-600`) makes a parked holder a plain victim for the slice (`485`,
`516-521`): that is how faces park semantic/OCR/objects, and why the heavy engines swap every
3–7 minutes (D policy, I effect). It is the churn amplifier, not a bug by itself.

## 2. Findings

**F1 — Interactive admission has no terminal outcome, so `embedText` can wait forever.** In the
`LoadReservationDeferred` handler (`MlRuntime.kt:1050-1076`) a C0 job drops its pin, waits at most
2 s (`BULK_LOAD_RETRY_MILLIS`, `1680`) for `residency.changed`, re-pins and loops — no attempt
cap, no elapsed check, and `job.deadlineNanos` is never read by `acquire` (it only orders C0 in
`Conductor.better`, `Conductor.kt:224-238`). `MlClient.run` awaits the Binder result with no
timeout (`MlClient.kt:293-299`) and `CoreMlGateway.embedText` passes no deadline
(`CoreMlGateway.kt:196-202`). When `budget < occupied + 437 MB` and victims are pinned/protected,
the query is mathematically infeasible and still retries forever. `SEARCH_PROBE` uses `goAsync()`
(`DebugIndexReceiver.kt:257-359`), so the broadcast timeout (~60 s) is the reported ANR (I).

**F2 — Declared sizes are neither measured nor backend-aware.** GPU semantic Prepared is declared
525 MB although the GPU publisher figure is 427 MB at *Hot* (`Slots.kt:59-60`, D); a 479 MB budget
can refuse a climb that would have fit (I). The CPU engine (694 MB quoted) is under-declared by
~170 MB at Prepared. Admission therefore runs in units that match neither backend (I; F-M1).

**F3 — Release is invisible and can silently fail while accounting spends the bytes.** `ModelHost
.stepDown` returns `Unit` (`Residency.kt:59-66`); `FileSlot` releases only at `Prepared → Mapped`;
`EmbeddingGemmaSlot.release` can defer. Residency still lowers the level and stops counting
(`721-727`). This is the exact shape of "declared 87–235 MB vs private resident 1.7–2.4 GB" when a
native engine is held or not returned to the OS (M+I).

**F4 — A stuck abandoned invoke is not escalated after the first accelerator loss.** The watchdog
abandons the task and deliberately never closes the engine (`Slots.kt:698-716`); the host kills
`:ml` only if the previous recovery was >10 minutes ago, otherwise it logs "recovery rate limited"
and leaves the process alive (`MlHost.kt:204-223`). A second loss retains the engine until process
death, and `abandoned.isDone == false` makes `release()` defer permanently (I).

**F5 — Eviction runs native close under the global residency monitor.** `reserve` is
`@Synchronized` (`Residency.kt:425`) and calls `stepDown → host.stepDown → slot.release`, which
waits on the slot lock for a native close/session teardown. Every other reservation, including a
query's, is serialized behind it (I). Bounded, but it magnifies F1's wait.

**F6 — The budget cannot recover memory it cannot see.** `credit` is
`min(declaredUsed, residentPrivate)` (`Residency.kt:99-100`) and `declaredUsed` omits the
untracked native set, so no budget update can evict it. `availMem` is genuinely low, the budget
correctly shrinks, and the query is refused instead of the retention being attributed (I). The
32 MB bucket log (`MlRuntime.kt:476-484`) hides load→budget correlation.

**F7 — Hints compare total size, not delta.** `hintOnly && d.bytes(to) > budgetBytes`
(`Residency.kt:439-441`) refuses a hinted climb from Mapped even when the delta fits: with
semantic at 87.5 MB and a 479 MB budget, the SearchLikely warm is refused although its 437.5 MB
delta is below budget (I).

**F8 — Small-model co-admission is keyed to the wrong quantity.** The 8 MB detector shares an
over-budget state only when `blockedBytes(protected) ≥ budget` (`Residency.kt:502`). If the budget
is consumed by non-protected holders, the climb evicts them one by one and can step the tiny
detector down, forcing an ONNX session rebuild — the observed "even tiny detectors reload" (M
symptom, I mechanism).

**F9 — A stuck text flight poisons identical queries.** `ResultKey("text:dims:text")`
(`AndroidTaskExecutor.kt:136-141`) feeds `sharedFlight` (`MlRuntime.kt:687-732`), which joins an
existing in-flight job. If the first `EmbedText` is parked in F1, every later identical query joins
the same never-completing deferred; supersession only cancels an older job when a new key is
registered (I).

**F10 — Negative finding: no code path evicts an opening model by its own transient allocation.**
`acquire` pins before `reserve` (`MlRuntime.kt:888`), `reserve`→Load keeps the lease, and
`lowestVictim` skips pinned models (`Residency.kt:697-699`); `trim` also skips pins. The reloads
are explained by cross-model handover plus F3/F4, not self-eviction (I). The per-step probe below
still falsifies this if handover proves insufficient.

**F11 — The formula is consistent; `needMb < budgetMb` is not a contradiction.** `NoRoom` carries
the delta (`438`), already noted in W14. Audits must use `occupied + delta`; the existing log
prints `needMb`, `budgetMb`, `usedMb`, `reservedMb` separately (`MlRuntime.kt:985-997`).

**F12 — The query path is starved by admission, not by CPU or I/O.** Catalog reads run in the UI
process and are unaffected; the `:ml` wait is in `acquire`. The UI's own 2.5 s deadline reports
`RuntimeBusy` rather than "no results" (`SearchEngine.kt:335-340`), and `semanticUpdates` waits up
to 60 s for the detached preparation (`1149`) — the visible "stuck at Preparing" (I).

## 3. Measurement plan (device pass by the main agent)

Add three prefixes (`MemProbe`, `ResProbe`, `QueryProbe`) to `MlLog`; every line carries
`t=<elapsedMs>`.

| Line | Fields | Where |
|---|---|---|
| `MemProbe sample` | `totalMb availMb thresholdMb privateDirtyKb privateCleanKb rssAnonKb rssFileKb rssShmemKb vmRssKb vmHwmKb javaUsedKb nativeAllocKb summaryGraphicsKb summaryNativeKb summaryCodeKb` | `SystemMonitor.sampleMemory`, every 10 s regardless of the 32 MB bucket; `/proc/self/status` + `Debug.MemoryInfo.getMemoryStat("summary.*")` |
| `MemProbe slot` | `event=up\|down model from to beforeVmRssKb afterVmRssKb deltaMb elapsedMs releaseDeferred` | `SlotHost` wrapper around every `stepUp/stepDown` (all slots, one place) |
| `MemProbe engine` | `event=create\|initialize\|close model phase beforeMb afterMb` | `EmbeddingGemmaSlot.openEngine/closeEngine`; `OnnxRunner` ctor/close |
| `ResProbe reserve` | `model from to deltaMb occupiedMb reservedMb budgetMb result reason` | every grant and refusal in `reserve` |
| `ResProbe victim` | `model from to releaseMs` | `stepDown` |
| `ResProbe acquire` | `model class target attempt waitedMs lastReason terminal` | `ScopeImpl.acquire` at 1 s, 10 s, terminal |
| `ResProbe trim` | `level cap beforeMb afterMb modelsOpen` | `trim` |
| `QueryProbe` | `stage=begin\|reserve\|load\|admitted\|encode\|done\|unavailable waitedMs admissionMs reason` | `AndroidTaskExecutor.embedText` + `MlRuntime` |
| counter | `residentUnaccountedMb = residentPrivate − (usedBytes + baseline)` | `updateMemory`; baseline logged once before any model opens |

No `RuntimeState` growth this pass; a debug-bundle field only if needed later.

**R1 — one query, terminal outcome.** Pause bulk; one `SEARCH_PROBE q=bicycle` under a 15 s host
timeout. Pass: a `search-probe/probe-*.txt` within 10 s containing `model=` or `unavailable=`, and
`QueryProbe stage=unavailable reason=…`. Fail: no file or a broadcast ANR. Repeat with semantic
forced to Mapped and with it already Prepared; the second is the 0.3–1.0 s control (M, 16 Nov).

**R2 — one handover.** Pause, wait 60 s, record idle M0. Run Finish-now 3 min with ≥2,000 face
rows; probe at minute 1. Pass: ≤2 slot `up` events per model, ≤1 heavy model above Mapped, probe
returns. Record where the 437/300 MB deltas land relative to `ResProbe reserve`.

**R3 — release efficacy.** All Mapped, drain paused, record M0; open semantic once, trim to
background, wait 30 s. Pass: `vmRss` within 15 % of M0 and each Prepared step-down drops ≥50 % of
declared bytes within 5 s. Fail: a rise > declared + 250 MB that does not return — retained
native memory is proven (F3/F4).

**R4 — accounting identity.** Recompute the budget from the same `MemProbe` fields; warn once if
it differs by >1 MB. Pass: zero warnings. This rules out a formula/unit defect before any limit is
discussed.

Thresholds (targets unless marked M/D): query Ok ≤3 s at Prepared, terminal reason ≤10 s otherwise,
no result at 30 s fails; idle resident within 250 MB of baseline, >declared + 400 MB fails; ≤1
heavy model above Mapped in foreground; ≤2 opens per slot per 10 min, >6 fails; release ≥50 %
within 5 s, <25 % fails; zero accounting drift. Do not raise `tierCap`, `uiReserve` or the safety
margin to make a row pass.

## 4. Ordered fixes

1. **Bound interactive admission (F1).** For C0 only, count *counted* `NoRoom` parks (not
   `pinned`/`lane-shared`/`drain-priority` transients) and stop after 3 or `min(job deadline,
   now+10 s)`; close the pin, cancel the reservation, throw `AdmissionTimeout(reason)`, and add a
   terminal `UnavailableReason.InsufficientMemory` (append; bump wire) plus its
   `SearchUnavailable` mapping. Pass a deadline from `CoreMlGateway.embedText` and enforce
   `deadline + slack` in `MlClient.run`. Effect: probe and UI get an honest reason instead of an
   ANR. Risk: a cold *open* >10 s is refused — bound only the wait for a grant, never the Load
   quantum; keep the UI's 2.5 s deadline independent.
2. **Make release observable (F3).** `ModelHost.stepDown` returns `ReleaseOutcome`
   (`Released`/`Deferred`); residency lowers the level only on `Released`, and
   `releaseCompleted(model, from)` performs the deferred step. Effect: held engines stay counted.
   Risk: the budget stays saturated — honest; pair with 3.
3. **Escalate a permanently abandoned invoke (F4).** If `abandoned` is not done after 120 s with
   `releasePending`, treat it as accelerator loss and restart `:ml` regardless of the rate limit,
   logging `reason=hung-invoke`. Effect: reclaims native memory at the only safe boundary. Risk:
   one reconnect; rare, logged.
4. **Per-backend measured declaration (F2).** Revise the semantic/ArcFace descriptor when the plan
   resolves, keyed by `(artifact hash, backend pair, dtype)`, with a 15 % margin over measured
   `afterVmRss − beforeVmRss`. Effect: a 479 MB budget can serve a GPU query that is actually
   ~350 MB. Risk: under-declaration; enforce the margin and a measured floor.
5. **Charge the opening transient (F2/F5).** Count `openOverhead(model, backend)` (measured open
   peak minus Prepared bytes) in `occupiedBytes` during a reservation. Effect: stops committing
   memory the open immediately consumes. Risk: more refusals; enable after 4.
6. **Do not hold the residency monitor across native transitions (F5).** Select victims and mark
   an epoch under the lock, call `stepDown` outside it, re-validate before commit. Effect: query
   admission is not serialized behind another engine's close. Risk: races contained by the epoch
   and the per-model load lock.
7. **Fix the two small admission bugs (F7/F8).** Compare `delta` for `hintOnly`; use
   `occupiedBytes` (not only `protectedBlockers`) for the small co-admission test. Effect:
   press-down warm is not refused unnecessarily; tiny models stop being stepped down for rounding
   error. Risk: a hint can exceed budget only by its delta, still bounded by the victim scan.
8. **Fail a stuck shared flight (F9).** Give `Flight` an owner deadline; a timed-out waiter marks
   it failed and removes it. Effect: one stuck encode cannot poison identical queries. Risk:
   duplicate work after timeout, accepted.
9. **Add §3.1 probes with 1–3** so the first device run already decides F2/F3/F4.

Honest fallback: `MlResult.Unavailable(InsufficientMemory)` → a named "not enough memory right
now" state; exact/OCR hits stay on screen. Never return `Ok` from a partial/stale engine, never
report "no results".

## 5. Tests (pure JVM, `:core:ml-scheduler:test`)

1. `InteractiveAdmissionTerminatesTest` — 479 MB budget, semantic Mapped, one pinned 300 MB
   holder; a C0 `EmbedText` returns terminal in ≤3 virtual s, `reservedUp` empty, zero live pins.
2. `DeferredReleaseKeepsAccountingTest` — `FakeModelHost` refuses release; level and `usedBytes`
   stay; a competing climb parks with the named reason; after `releaseCompleted`, it grants.
3. `BudgetNeverCreditsUndeclaredTest` — property: `credit ≤ min(declared, resident)`, budget
   monotone non-increasing in resident, never above `tierCap`; proves R4.
4. `BackendSizedDescriptorTest` — GPU Prepared delta fits 479 MB, CPU does not, both terminate.
5. `NoPingPongHandoverTest` — incompatible Prepared sets, 20 virtual minutes of 7/3 slices; ≤5
   opens per slot and no slot opens twice inside 10 s.
6. `SmallModelNotEvictedByPriorityTest` — YuNet at Mapped beside a semantic climb is not stepped
   down for 1 MB; co-admission uses occupied bytes.
7. `StuckSharedFlightTest` — first `EmbedText` never completes; the next identical task returns
   terminal, and a third starts a fresh flight.
8. `ReserveCancellationTest` — reserve Granted then cancel before `commitUp`; `pendingBytes` and
   `occupiedBytes` return to prior values.
9. `QueryStillPreemptsBatchTest` — regression guard: with a healthy budget a C0 query is served
   inside one item (extend `QueryPreemptionTest`/`FaceLaneShareTest`).

Pass is not "green" alone: 1 proves finite termination on an infeasible budget, 2/3 prove
accounting cannot lie, 5/6 prove churn is policy-bounded, 7/8 prove one stuck job cannot poison
the queue.

## 6. Still unknown

Whether the 1.7–2.4 GB is anonymous dirty (native arenas, ONNX/LiteRT-LM heaps) or file-backed and
reclaimable (**M** aggregate, **H** composition); R3's `rssAnon`/`rssFile` split decides it.
Whether a GPU engine close returns memory to the driver before process death — the most valuable
measurement, and why fix 3 is a fallback, not a cure. Whether measured GPU Prepared is close enough
to 350 MB for fix 4; if not, the honest declaration is the CPU figure and a terminal "insufficient
memory" is the correct product answer under a 479 MB budget.
