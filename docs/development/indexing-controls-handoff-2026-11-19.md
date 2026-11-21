> **Superseded 21 November:** implementation is resumed. Read [current HANDOFF](../../HANDOFF.md),
> [project state](../project-state.md) and [ledger](verification-ledger.md) for current work and
> artifact identity. The pause, dirty-tree, failing-fixture and installed-build paragraphs below
> describe earlier checkpoints. The owner's no-device-control boundary remains in force.
# Indexing controls and People throughput — paused handoff, 19 November 2026

> **Status update (19 Nov evening):** the steps below are executed. The fixture repair is in
> `31685d5` (the fake `ocr.latin` model registered in Harness; the first-start assertion now
> names any queue that did not start), all gates are green — **1,068 tests / 0 failures**
> (scheduler 169 including the previously failing all-queue regression, ml 247, data 383,
> people 52, folders 90, app 127) plus `assembleDebug` — and the whole implementation batch is
> **committed as `31685d5`** with its feature/spec docs. A byte-identical rebuild of that
> commit produces the `9a7c5882…` APK (`dist\app-debug-main-31685d5.apk`), still **not
> installed**; the phone still runs the older `b78e2e01` build. Everything below is the
> handing-off agent's evidence and remains accurate as history; the "intentionally
> uncommitted" state is superseded. The device walk in its step 4 is the live next action.

## Owner instruction and continuation boundary

The owner asked this agent to pause implementation, update documentation and hand off.
**Do not control the phone.** The latest instruction is: explain the desired device action and
let the owner perform it. Do not resume automated navigation, taps, screenshots or device probes
without new authorization. No new agent was spawned. The smaller diagnostic lane stood down.

Continue in `C:\Projects\android-stuff\gallery-app\app`, on **main**. The desktop's supplied
`C:\Users\klinu\.codex\worktrees\embedding-open\app` is a stale detached checkout, not the
integration directory. Always set the actual workdir. HEAD at handoff is `5505d3f` before the
new documentation checkpoint. Run `git rev-parse HEAD` and `git status --short` on resumption.

**Implementation changes are intentionally still uncommitted. They belong to this agent.**
Do not discard or attribute them to an unknown author. There is no pending merge. Documentation
checkpointing must not be described as committing the source fixes. A final expanded regression
has one failure; fix that fixture, rerun affected gates, then commit the coherent implementation.
No schema/version change was made this turn; existing catalog schema 11 remains.

## Current problem and findings

Owner: People Resume does not restart work; Pause gives no immediate response. Desired UX is
instant state change, then toast plus state rollback on failure, without spinner or disabling.
They also want all other queues checked, People indexing unstuck, and GPU performance restored.

Actual runtime defects found and addressed in the working tree:

1. Fingerprinting could repeatedly throw a pause checkpoint without suspending. A real test
   process spun at 100 percent CPU; jstack placed it in this loop. It starved the Resume control
   dispatcher. Fingerprinting now waits at claim/asset/retry boundaries and yields on checkpoints.
2. Pause previously depended on coarse published progress; startup pack-health could clear an
   explicit user pause. Commands now publish optimistic phase, persist native pause before ACK,
   preserve pause during automatic background scheduling and do not replay stale client intent.
3. People Resume now opens the explicit foreground Finish-now window; ordinary Sources Resume
   unpauses durable background queues before any library scan. The service no longer unpauses
   late and overwrites a newer Pause. Failure shows a short Android toast and restores UI state.
4. Model memory accounting subtracted already-resident models from available memory twice.
   Budget credit is bounded by both declared model bytes and measured private resident pages.
   In-flight native loads reserve bytes, preventing parallel climbers spending the same headroom.
5. People majority eligibility counted only the small downstream queue instead of upstream
   detection demand. YuNet/ArcFace now share `people` demand. Mapped protected holders join the
   share clock. A reversed transient/counting bool, speculative pins and a 50ms versus 2s retry
   race prevented fair handover; all were repaired. The original share-throughput gates passed.
6. Impossible Hot hints evicted useful smaller engines even though the hinted model could never
   fit. Such hints are now refused before eviction. Lower-priority OCR/object work stands down
   on a face-leased CPU lane so it cannot consume all admission opportunities during that slice.
7. Moderate predictive heat (>0.85 but <1.0) used to stop all C3 work and repeatedly schedule
   five-minute successors. Heavy lanes now pace against measured occupied time and wake on a
   timer. Measured SEVERE or forecast >=1.0 still stops bulk. Spec/architecture docs record this
   intentional policy correction. Existing consent, battery and interaction gates still apply.
8. GPU lifecycle: explicit process-lifetime LiteRT Environment retained across model eviction;
   CompiledModels receive it, LiteRT-LM construction retains the anchor. Either semantic role's
   accelerator loss pauses the pinned space and may restart only :ml, at most once/10min. Query
   paths validate post-invoke space. **Native lifecycle recovery is not yet certified.** Logging
   available accelerators=[CPU] before lazy registration does not itself prove CPU semantic work.
9. OCR remembers rejected GPU artifacts in-process instead of retrying the same failed GPU open
   after every eviction. Changed artifact/process can retry. Infrastructure/OOM batch aborts
   release/retry claims instead of failing every claimed photo; bounded reason logs were added.
10. Face execution commits only after its whole claim returns. A 16-photo claim with many faces
    can withhold progress and lose its completed prefix at a share/thermal checkpoint. The newest
    source introduces executor `maxBatch` (unlimited default); face embedding uses **one photo**,
    preserving all faces of that photo atomically. Semantic batch sizing is unchanged.

## Source map

- `core/ml-scheduler/.../MlRuntime.kt`: master pause/fingerprint liveness, revocation, checkpoints,
  memory update, exception handling, per-executor claim cap.
- `.../Residency.kt`: memory credit, reservations, grouped demand, protected Mapped holders,
  fair lease ownership, impossible-hint protection.
- `.../Governor.kt`: moderate thermal pacing and wakeups.
- `core/ml/.../models/backend/ProcessLiteRtEnvironment.kt` (new), `Backends.kt`,
  `models/EmbeddingEngines.kt`: environment lifetime.
- `core/ml/.../service/MlHost.kt`, `ProcessPieces.kt`, `client/MlClient.kt`: recovery and ACK/prefs.
- `core/ml/.../pipeline/AndroidTaskExecutor.kt`: post-invoke query fences.
- `.../BulkExecutors.kt`: retryable resource failures and one-photo face claim.
- `models/OcrAcceleration.kt`, `Slots.kt`, `ModelSlot.kt`: OCR rejection and People group.
- `core/data/.../ml/OptimisticIndexingCommands.kt` (new), `CoreMlGateway.kt`: ordered latest-tap
  optimistic control, bounded failure, direct durable resume, service-start rollback.
- `core/data/.../indexing/IndexingUpdates.kt` (new), `MlIndexing.kt`: phase immediate, numbers 4Hz.
- `app/.../LumaApplication.kt`: startup only arms background work, preserves explicit Pause.
- People indexing/model/message files and strings; Folders Sources/string: toast + shared control.
- Tests are beside the affected modules. New data optimistic/phase tests, ML OCR/resource tests,
  scheduler memory/fairness/thermal/control tests. Review `git diff --stat` for exact ownership.
- Feature docs ml/people/folders, architecture/ml-runtime, spec thermal sentence are updated in
  the same dirty implementation batch. Keep them with its eventual source commit.

## Verification: exact limits, including the failing gate

Full integrated run before the last hint/fairness/claim-cap refinements passed **1,066 tests**:

| Scope | Tests | Failures |
|---|---:|---:|
| core:ml-scheduler | 167 | 0 |
| core:ml | 247 | 0 |
| core:data | 383 | 0 |
| feature:people | 52 | 0 |
| feature:folders | 90 | 0 |
| app | 127 | 0 |

`:app:assembleDebug` also passed. Latest fairness/hint changes then passed scheduler + APK.
The one-photo cap subsequently passed scheduler + ML + APK (`indexing-photo-build.log`).
**Final expanded all-queue regression: 169 scheduler tests, 1 failure**
(`indexing-queues-build.log`). The failing test is
`ConductorSimulationTest.restorePersistedPauseAndResumeEveryQueue`, first start assertion,
line 68. It expanded the graph from semantic/object to include face detection, face embedding
and OCR, sets `faces=1` and `texty=1` fake facts, but **Harness registers no `ocr.latin` model**.
`MlRuntime.buildDagState()` correctly filters absent models, so the fake OCR executor cannot run.
This is the identified likely fixture cause, not a proven product OCR-resume failure.

Exact next local change (NOT APPLIED): register a small fake `ModelId("ocr.latin")` in Harness
when OCR_LATIN is requested, just as Harness already registers the two face models. Add the node
name to the initial all-queues assertion for diagnosis. Rerun the all-queue test/full scheduler
suite. A proposed second patch also added a second Resume and per-queue growth assertion after
Pause; **that patch did not execute**, because automatic approval review rejected source edits
and Gradle after the owner requested a docs-only pause. No workaround was attempted.

The existing passing narrower control test verified restored persisted pause, initial resume
on semantic/object, and stable counts after a second pause. Optimistic helper tests cover
immediate pre-ACK state, rollback, rapid inverse taps and unavailable-runtime timeout. The
expanded downstream graph still needs a green gate. Do not claim all queues device-proven.

Scoped formatting was applied to changed Kotlin, including the final expanded regression.
`git diff --check` was clean before the handoff documentation pass. No broad formatting/lint,
release benchmark, long unattended soak or final on-device pause/resume proof was completed.

## Build and device identities

**Installed on Pixel 9** (regular `app.luma.gallery.debug`, in-place, data retained):
`b78e2e01af4a7a24848605e4bba981dd12745b9970d6ace7f40f70b7d4759d45` SHA-256.
It includes instant controls, pause-spin fix, thermal pacing, reservations/group handover,
GPU lifecycle/recovery and OCR rejection. It predates the final impossible-hint/lower-priority
lease refinements and one-photo claim cap.

**Newest built APK, NOT installed**: `app/build/outputs/apk/debug/app-debug.apk`, SHA-256
`9a7c588218c228e069853244019a1cd17a29c25417c9aa29b9cea854b116041a`.
This includes those refinements; the assembly succeeded even though the later expanded test
failed. Verify hash again before use. Do not silently replace/install while paused.

Measured debug-device observations, not benchmark speed claims:

- Before this turn: faces=1, vectors=3773; detect.face done424; face.embed done1;
  embed.image done6106/failed1730.
- At 18:32:33 IST, WAL-aware copy: catalog faces=28, vectors=6240;
  detect.face done585/running16; face.embed done17/running16/skipped233;
  embed.image done6146/failed1788; OCR done690/running16; object done4852/running1.
- Latest observed People UI: `Finding faces ·33 of 23,657 photos`,
  `46 faces found · 46 learned`, action **Pause**. This is real progress beyond one face.
  The previous large claim eventually completed; it was not absolutely dead. The cap improves
  durability/publication granularity; its additional device benefit is still unverified.
- Warm image invoke diagnostics about0.95–1.06s; GPU-labelled text query about193–329ms.
  These are debug diagnostics at current heat, not an end-to-end sustained throughput claim.
- Much of the vector catalog jump is the bridge importing pre-existing durable output; do not
  count the entire catalog delta as newly encoded photos.
- Phone was around40°C/moderate heat. No global device setting changed, no uninstall/data clear,
  no media deletion. Cable disconnected/reconnected again during this turn.
- Latest failing semantic items log FileNotFoundException/DecodeException. Historical1730 failures
  were1079JPEG/12PNG/639MP4/1MKV. attempts=3 is not proof of a deadline or GPU cause. Do not blindly
  requeue missing/unreadable files or videos. Per-vector backend history is still unprovable.
- Cutout masks were proven by the diagnostic lane earlier (coverage0.2105 /0.0016); this turn
  did not repeat that expensive probe. Warm long-press/animation/options feel remains unverified.

## Remaining steps after owner resumes work

1. Fix the missing fake OCR model and strengthen the all-queues pause/resume test as above.
   Verify scheduler; preserve the existing numerical FaceLaneShare throughput gates.
2. Run affected gates if source changes warrant them, one Gradle invocation at a time:
   `:core:ml-scheduler:test :core:ml:testDebugUnitTest :core:data:testDebugUnitTest
   :feature:people:testDebugUnitTest :feature:folders:testDebugUnitTest :app:testDebugUnitTest
   :app:assembleDebug --continue --no-daemon --max-workers=2 --console=plain`.
   Set Java/Android/Gradle roots using `docs/development/windows.md`. Scope Spotless to owned files.
3. Commit the verified implementation and its feature/spec docs together on main. Preserve all
   this batch; no other agent authored these dirty source changes. Update APK/source identity.
4. Ask the owner to perform the device walk: open People, tap Pause, observe immediate Resume
   action; wait for any current native call to finish; tap Resume, observe immediate Pause action
   and later increasing learned/photo counts. Check Sources' background Resume and notification
   pause consistency. Failure must toast and restore state. No spinner or disabling.
5. With owner permission for read-only evidence, verify every durable queue settles on Pause and
   moves after Resume. Verify new face records retain producer/current-revision provenance.
   Install final APK only when authorized to resume device work. No autonomous taps/probes.
6. Qualify GPU lifecycle across eviction and recovery without a competing bakeoff. Native plugin
   logging alone cannot identify semantic execution; no proven CPU-written vectors were found.
7. Classify new failures by real source existence/type and deterministic vs transient reason;
   fix video admission/source reconciliation before broad retry. Add durable failure reason only
   with proper schema migration if needed. Current reasons live in bounded logs, not a new column.
8. Full People identity quality remains a separate labelled evaluation: owner confirms10–20
   faces, measures merge/leak precision and recall before threshold tuning. More indexed faces
   does not establish identity convergence. Preserve co-face constraints and schema11 provenance.

Additional small-agent issue: Explore initially shows a short Memories loading row, then a tall
loaded card, shifting People from y~736 to~1671. An observed stale tap opened Memories instead of
People. Investigate stable placeholder geometry/scroll continuity later; do not call this fixed.

Local ignored evidence is under `validation/indexing-*`, `validation/controls-before-183233/`
(DB plus WAL), `controls-*.xml`; it is supporting evidence, not a dependency for continuation.
The old detailed People/cutout handoff remains historical context. This document supersedes it
for the current source, tests, installed identity and owner's no-device-control boundary.

No owned adb log-capture processes remained in the local process inventory at documentation
cleanup; no new device command was issued. No Gradle invocation remains running. Ignored
evidence was preserved.
