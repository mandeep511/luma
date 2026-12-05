# AI queue membership and recovery — 4 December 2026

The owner requested that People grouping and the other AI queues react to additions, edits and
removals without becoming stuck. This extends the 3 December search/background-indexing pass;
it does not change model weights, grouping thresholds, vector spaces or consent/power rules.

## Changes

- **Changed or removed owners:** both ledger implementations retire old fingerprint work after
  its last owner leaves. Shared duplicates retain their work. Late fingerprint/dependent callbacks
  cannot recreate ownerless work. Pending counts ignore legacy orphans, and startup removes them.
  Fingerprint leases reset when a revision changes.
- **New owners of completed results:** Room republishes shared face/object results with a fresh
  monotonic cursor and copies committed OCR into the new owner's revision with a new sequence.
  Per-asset image work is requeued once for a newly discovered duplicate. A duplicate joining an
  already-running batch can read the shared committed image vector even though it was absent
  from that batch's captured vector-write owner list. Existing direct reads remain the fast path.
- **Catalog-to-runtime delivery:** `AnalysisChangeQueue` coalesces pending IDs, preserves bounded
  batch boundaries, times out stalled delivery, and puts failed batches at the tail. A bad batch
  cannot repeatedly absorb newer healthy work. Concurrent edits of an in-flight ID survive its
  acknowledgement; cancellation preserves undelivered IDs. Restart still uses catalog replanning.
- **Source changes:** source revocation/deletion now notify analysis after the transaction,
  including hidden/trashed owners. Hidden revision/folder updates also invalidate old work.
  Folder AI-off cache retention remains unchanged.
- **Result delivery:** image/OCR/object/face and space-publication subscriptions reconnect after
  transport failure or unexpected completion. Catalog writes retry with capped backoff and do not
  acknowledge a page before commit. Faces no longer discard a page after three transient failures.
  Group maintenance retries without waiting for another evidence event. Cancellation propagates.
- **People membership:** existing database triggers already maintain photo counts and covers on
  deletion, source visibility changes and same-count membership swaps. New real-database tests
  verify those paths, including retained names/manual decisions and unchanged unrelated summaries;
  no redundant full-People scan was added.
- **Resident search admission:** the installed-device smoke test exposed a second cancellation
  loop: a resident encoder could still wait longer than the 2.5-second visual phase for runtime
  admission. Repeated queries cancelled that useful request. A separate diagnostic request, with
  a longer budget, completed; the same shirt query then returned 145 results. Text requests now
  use the detached preparation path even when resident, including colour/garment components.
  The current query follows completion automatically; newer text sharing an older admission wait
  gets its own encode afterwards. Completed vectors remain keyed by query and vector space.
  The phone also exposed the gateway's eight-second budget and controller's independent 4.5-second
  limit. Engine recovery retries a transient gateway timeout within its existing 60-second window.
  The controller retains the short limit for silent stalls, extends explicit preparation/busy
  recovery to a 65-second hard limit, and never clears Preparing based only on encoder residency.
  Attribute encodes remain lazy: no colour/garment work is queued without ranked candidates.
- **Visible visual state with results:** the owner reported that a cold `shirt` search looked like
  it had failed because exact/text results were already visible while the visual request was still
  loading, and the status slot had fallen back to a coverage sentence. `visualNotice` now decides
  when exact results exist: a cold model says **Loading the visual model · exact matches shown**
  with **Details**, a live query says **Exact matches · still looking for visual matches**, and a
  terminal reason says **Try again**, **Open Settings** or **Details**. The results grid is never
  hidden, dimmed or pushed down. The controller also resets its one-shot readiness guard on every
  model-ready rising edge and on a manual retry, and a timeout now recovers when the encoder becomes
  ready; the user no longer has to tap through a cold model load. A completed search still falls
  through to the ordinary coverage line.
- **Interactive priority without queue damage:** the installed cold `shirt` log showed the model
  ready in ~3 s, but the query then timed out three times because the bulk loop kept claiming
  image batches while the query waited for admission. `MlRuntime.run` now sets `InteractiveWork`
  for C0 work; the bulk loop stops claiming, `Governor.bulkWaitReason` reports `DeviceInUse`, and
  the image executor's item boundary reads the same gate. The step logs also exposed a lane/engine
  inversion: a bulk image item held the GPU lane while waiting for the engine, so the query could
  not reach the engine. The producer now takes the engine only when it is free (100 ms) while a
  search is active; otherwise it yields before holding the lane. A bulk wait checks the gate every
  100 ms, so a thread already waiting when search starts also yields. The yield is a checkpoint,
  not a failed item; the batch releases every claimed row to `Queued` with its original `rank`, so
  the remainder keeps its place rather than moving to the tail. Ordinary indexing (no active
  search) keeps its blocking queue-order contract. No hard batch cancel is used; a native invoke is
  never killed, and the query waits at most that one invoke.
- **Prepared hint and Animating GPU:** the `SearchLikely` hint no longer climbs the semantic slot to
  Hot; Prepared is already query-ready, and the optional Hot warm-up could hold the GPU lane ahead
  of the first query. The status sparkle/timer keeps the governor in `Animating`; C0 GPU work was
  frame-gap-only, which a ~200 ms encode can never fit. An active search (`InteractiveWork`) is now
  exempt from the frame-gap gate during Animating; `Gesture` stays strict.
- **Final device evidence:** cold `shirt` on the installed Pixel returned **145 results in 907 ms**
  (`embed.text` 149–222 ms, `ui query done hits=145 mode=Results`), with no `text encode bounded
  out` and no retry. The search UI shows the timer/Details/busy/retrying state while the prepared
  model comes up; it reaches Results instead of parking on the busy banner.

The in-memory ledger now indexes fingerprint owner counts. A newly introduced full-asset scan
on every seed caused the 30k-asset lane-share simulation to exceed its runtime limit; constant-time
membership checks remove that regression rather than increasing the timeout.

## Regression scope

New tests: `AnalysisChangeQueueTest`, both modules' `LedgerMembershipTest`,
`MlUpdateRecoveryTest`, `PeopleMediaLifecycleTest`, `PublishedImageVectorTest`, and SourceSyncer
cases for source removal and hidden revisions. The purge fixture now registers real owners;
its node-deletion assertions are unchanged. The existing deep-backlog `FaceLaneShareTest` protects
large-library scheduling behavior.

`SemanticPreparationTest` additionally checks a resident query delayed beyond the UI deadline,
new text arriving during an older admission wait, and independent colour/garment encodes. The
bounded initial response remains covered by `SemanticDeadlineTest`; a resident but busy encoder
now reports preparation while its detached request is pending.
The additional gateway-timeout regression verifies automatic retry; `SearchControllerTest` covers
late hits beyond 4.5 seconds, a silent stall retaining that short limit and an unending preparation
reaching the hard recovery bound. The existing phrase test retains its one-encode assertion when
there are no attribute candidates. `SearchVisualStatusTest` covers the inline visual note: the pure
decision table, the cold model with and without hits, the loading and busy lines, Details/Settings/
Retry actions, the running no-hit state and the rule that no note appears without hits.

The queue gate passed 1,090 tests: data 533, native ML 267, scheduler 183 and Search UI 107. The
inline visual-note follow-up then ran `:feature:search:testDebugUnitTest` at **120 tests / 0
failures** (nine visual cases plus the visible manual-retry state). The final priority fix also ran
`:core:ml-scheduler:test` and `:core:ml:testDebugUnitTest` green (after clearing a stale `core/ml`
build output once) and `:app:assembleDebug` green.
Debug assembly and lint passed (0 errors, 180 warnings, 8 hints). The deep-backlog scheduler
simulation passed after the ownership lookup correction. The subsequent resident-query test
failed as intended (`Preparing` expected, `RuntimeBusy` observed); the final data/Search, build
and lint rerun includes that correction and its three new regression cases.

Validation logs are local under `../artifacts/queue-updates-validation.log`,
`queue-final-scheduler.log`, `queue-final-build.log`, `resident-query-red.log` and
`resident-query-validation.log`. Final results and delivery identity follow below.

Reproduce from the checkout with JDK 21 and the normal short LocalApplicationData test-temp root:

```powershell
. ./tools/android-env.ps1
$env:LOCALAPPDATA = [Environment]::GetFolderPath('LocalApplicationData')
./gradlew.bat :core:data:testDebugUnitTest :core:ml:testDebugUnitTest :core:ml-scheduler:test :feature:search:testDebugUnitTest :app:assembleDebug :app:lintDebug --no-daemon --max-workers=2 --console=plain
```

Keep one Gradle invocation active. Do not format or commit the shared dirty tree wholesale.
The task-local `.runtime/verify-queue-updates.ps1` also scopes formatting to the owned files.
If the host compiler cannot access its backup file in system Temp, point `TEMP` and `TMP` at
the workspace `.tmp` directory; keep the test root under normal LocalApplicationData so migration
fixture paths stay short.

## Device observations and throughput limits

The initial queue APK installed on the owner's Pixel 9 without clearing data; its installed hash
matched the local package. With the app on Home, `IndexingForegroundService` remained foreground
with a silent ongoing notification. Searchable photos advanced from 18,423 to 18,440. During a
later flat searchable-photo interval, logs showed face embedding continuing (including 256 faces
in roughly 200 seconds); the photo-search count alone is not evidence that all queues stopped.

GPU acceleration does not make this an actual multi-image model batch: the runtime still invokes
the vision model once per image inside a scheduler batch. Model admission, decode/preprocessing,
competing face work, memory and thermal policy also contribute. This pass does not claim a new
sustained GPU speedup. Preserve the pinned vector space and use the existing acceleration
qualification workflow before changing runtime/backend configuration.

The resident-search follow-up must be installed and checked without the raw probe warming it
first. Final delivery and verification results are appended after that check.
