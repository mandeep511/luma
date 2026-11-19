# Read-only review: face and embedding slowdown, 19 November 2026

The owner asked why People remains at one face and why the earlier fast GPU drain slowed.
The smaller agent is actively investigating. This review changed no source, built/installed
nothing, sent no broadcasts, reset no data and changed no phone state. Main was clean at
`a9e90bf` at inspection. Do not compete with the other agent's ongoing device experiment.

## Current observed facts

Pixel 9 serial51031VDAQ0008S. SQLite snapshot copied main DB plus WAL into temporary files:

| Node | Queued | Running | Done | Failed | Skipped |
|---|---:|---:|---:|---:|---:|
| detect.face |22059|16|424|755|0|
| face.embed |305|0|1|0|118|
| embed.image |15418|0|6106|1730|0|

Catalog faces=1; media_vectors=3773. Ledger Done is not the catalog vector count. Ledger
failure reasons are null: do not infer the 1730 image failures' cause from counts alone.

Recent live LumaIndex logs repeatedly showed budgetMb=0..104, no-victim, and pinned OCR.
Examples: embedder.semantic needs an incremental437MB at budget73MB; embedder.face needs
an incremental60MB at budget80MB; OCR opens, fails GPU compilation, falls back to CPU and
opens again after repeated eviction. EmbedImage.run items=16 also appeared. Batch16 still
exists; the drain often cannot acquire/retain its model. The OCR fallback log is not proof
that semantic embeddings reverted to CPU. Need a semantic engine-open/backend log to prove
its current resolved backend.

Phone /proc/meminfo at one sample: MemAvailable448044kB (~438MiB). ML dumpsys meminfo:
TOTAL PSS411048kB, TOTAL SWAP PSS372735kB, TOTAL RSS115572kB. Android PSS includes swapped
accounting; do not equate this with exact reclaimable model/GPU bytes. Current contention
and swapping are real, but these point samples do not reconstruct the overnight cause.

## Concrete policy mismatch

Residency.kt majorityWorthy checks **bulkInterest[climber.id] >=2000**. MlRuntime sets that
interest from ledger.pendingCount(node), per node. ArcFace has305 pending face.embed rows,
so its own queue does not qualify for the7-minute majority slice. The22059 upstream
face-detection backlog does not count for ArcFace. Small detector co-admission is not an
end-to-end People allocation guarantee.

The owner's order was People priority as a feature/pipeline. The implemented policy is
per-model and thresholded. The prior virtual-time tests used an already-deep face.embed
queue and fixed/exogenously changed budgets. They did not establish the real initially
empty dependent queue's bootstrap or physical allocation. This is a limitation of the
larger agent's own implementation/verification, not evidence that the user's order worked.

## Memory-accounting design to validate before patching

MemoryBudget.compute currently:

    min(tierCap(total), max(0, avail - threshold -200MiB -avail/10)) * lmkPenalty

MlRuntime.updateMemory passes that result as ResidencyManager's total residency budget.
Residency.reserve compares **total declared resident model bytes + incremental delta**
against it. Available memory has already fallen from resident allocations. A remaining
headroom allowance is being compared to total residency. This can create self-induced
budget contraction and eviction/reload churn. It is a code-level design concern supported
by live shrinking budgets; exact ownership/reclaimability must be measured before choosing
a replacement formula. Do not blindly add descriptor estimates or bypass memory safety.

Recommended regression: make memory samples depend on the fake host's actual resident
allocations; verify a model that fits overall headroom remains resident and useful, and
true external pressure causes bounded eviction/backoff. Fixed614MB simulations miss this.
Define ownership-aware accounting, an explicit reserve and hysteresis; inspect native/GPU
arenas and actual release behavior as part of calibration.

## Cutout explanation and limits

The smaller agent proved native EdgeTAM masks according to its owner-visible report.
Cutout can increase resident arenas and reduce current headroom. It cannot by itself
explain13 hours before those probes. Capture residency+pins before/after last session
release and verify cancellation/completion/trim reclaim what is no longer needed. Trace
owners of no-victim memory; do not assume closing a lease closes ONNX sessions or all
allocator arenas. Preserve a bounded useful cache if measured, release expensive state
when background indexing needs it, and test C0 preemption during a bulk invoke.

## Why earlier fast GPU work and today's low overall rate can coexist

Prior qualified end-to-end evidence was32-50 images/minute during active GPU windows, later
36-55/minute in the stall-fix pass. This is active throughput, not an all-day average.
Cold loads, memory admission, closed/thermal-gated windows, competing models and retries
lower wall-clock throughput even when individual GPU invokes remain fast. Large scheduler
batches amortise claims/transactions; BulkExecutors still invokes individual photos.
Increasing batches cannot solve a model that is waiting for residency.

## Fix/verification order for the active agent

1. Preserve current experiment. Capture compact per-node rates, resolved semantic backend,
   admission reasons, memory/residency/pins, open-window fraction and load count per minute.
2. Fix total-vs-incremental memory accounting only after validating measured ownership.
   Add the endogenous-memory regression above, idle/cutout-release cases and real-pressure
   safety; avoid an arbitrary large fixed budget.
3. Make People scheduling cover upstream/dependent bootstrap. At minimum test22k detection
   items with zero initial face.embed, then a few hundred dependent rows. Assert both
   stages commit and semantic embeddings progress under evolving realistic budgets.
   Keep time slices from expiring without useful face work and maintain bounded reloads.
4. Diagnose OCR repeated failed compilation/reopen; verify failure qualification is used on
   the next open. Do not confuse OCR CPU fallback with semantic space/backend identity.
5. Capture classified embed.image failures (stage, reason, retryability, producer), without
   pixels/URIs. Videos/unsupported decode should skip honestly; resource/admission loss
   should checkpoint/requeue without burning per-photo attempts. Do not requeue1730
   blindly until deterministic and transient failures are separated.
6. Qualify one foreground cutout and a sustained unattended indexing interval. Publish
   face.embed commits, catalog producers/current revisions, actual current-media coverage,
   semantic vectors and failures. Only then call the intended allocation device-proven.

This review is a source/device diagnosis and experiment plan. No new fix or speedup is
claimed. Coordinate ownership before editing the other agent's runtime files.

## Implementation follow-up after the owner requested completion

The larger agent resumed implementation on main. Source now includes bounded measured-
resident budget credit, a People sharing group for upstream demand, corrected transient
handover retry accounting, closed/hot-window load admission, per-process OCR GPU rejection,
retryable OOM and classified failure logs. See docs/features/ml.md for the contract.
The first budget/group build passed160 scheduler and244 ML tests and was installed as
SHA c4a4848fc0ab5734f1aa9eef9f9297b8e9d1558e24388bffd590ca722e658b54.
Later combined tests passed161 scheduler and247 ML tests before the final handover fix.
Final full verification and installed proof are being recorded separately below.

The first device candidate logged `share=majority pending=305 sliceMs=420000`, proving
upstream eligibility now fires. Its immediate `deferrals=97` park exposed an inverted bool:
transient was passed into a field called counted. This is corrected in the final candidate
and covered by a retained-pin simulation. This log proves eligibility, not face throughput.

Read-only failure classification:1730 failed embed.image fingerprints comprise1079 JPEG,
12 PNG,639 MP4 and1 Matroska; only1 has zero dimensions. Counts alone do not establish
an accelerator/deadline cause. Need the new classified failure evidence before recovery.
Delta needMb smaller than total budget is also not by itself contradictory: existing model
residency must fit too. Generic LiteRT CPU registration may belong to OCR/adapter work;
it is not standalone evidence of semantic corpus fallback.

Official memory API implementation used to verify swapped-versus-resident accounting:
https://android.googlesource.com/platform/frameworks/base/+/HEAD/core/java/android/os/Debug.java .
The implementation uses private dirty+clean pages, not total PSS (which includes swap PSS).

### Additional root causes fixed during implementation

- In-flight native loads were not reservations. Concurrent climbers could both spend the
  same free bytes before either commit. Reservations now live through completion and are
  cancelled on failed/cancelled loads. Added a two-climber memory regression.
- Revocation retried the revoked batch after50ms while the claimant checked every2000ms.
  The old holder continually won its pin back. Revoked work now stands down2050ms;
  actual native invocation is still non-cancellable. The full time-share throughput tests
  passed after this repair; their numerical gates were not weakened.
- A queued bulk quantum could retain revoked models during thermal/window waits. Its
  admission wait now checks revocation200ms, and releases abandoned admission before
  native entry. Speculative acquisition pins are dropped before governor/lane-share waits.
- The transient flag was passed to a field named counted. Protected scheduled handovers
  now stay transient; permanent admission refusal retains bounded retry/backoff.
- GPU/plugin lifetime: CompiledModels use an explicit process-lifetime LiteRT Environment;
  LiteRT-LM creation retains the same registration anchor. Either role losing acceleration
  pauses the space and allows one isolated ML-process restart per10min. Query vectors are
  checked against the post-invoke plan. Native proof is still required below.

The owner unlocked the phone and stood the diagnostic lane down. Its sole overlapping
bake-off at17:15:29 is excluded from performance evidence. The old Gallery candidate was
force-stopped while the final build ran to stop its residency churn; no app data, media,
phone settings or unrelated apps were changed.

## Owner-paused checkpoint

The subsequent implementation, actual device progress, exact gates (including one failing final
OCR test fixture), installed versus built APK identity and remaining work are consolidated in
[indexing-controls-handoff-2026-11-19.md](indexing-controls-handoff-2026-11-19.md). It supersedes
this document's earlier read-only status and next-experiment proposals. Owner requested no
further device control. Source remains owned/uncommitted pending that final regression repair.
