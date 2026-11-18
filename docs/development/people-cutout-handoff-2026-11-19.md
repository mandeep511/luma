# People and cutout continuation - 19 November 2026

## Read this first

The owner asked the larger agent to own People recognition and cutout together, including
GPU scheduling with semantic embeddings. At six percent remaining usage they explicitly
asked for this handoff. Continue implementation; do not stop at another investigation plan.
Work in `C:/Projects/android-stuff/gallery-app/app`, branch `main`. The Codex environment's
old `embedding-open/app` cwd is not the implementation checkout. Do not create a worktree,
uninstall Gallery, clear app data, erase original media or change device-global settings.
Owner permits replacing experimental face groups and rebuilding derived indexes. Preserve
manual decisions where possible and make the app's visible status truthful.

Read AGENTS.md, quality-standard, feature docs and the convergence design before changing
behavior. Use one Gradle invocation at a time. No new subagents were spawned in this pass.

## Saved checkpoint

Implementation and imported lane are committed on main as **d88087f**. The merge is
complete and the working tree was clean immediately afterward. There are no running
Gradle/install sessions left. The source worktree was preserved. This final checkpoint
supersedes references to an in-progress merge below; those explain provenance only.
APK preserved at sibling `dist/app-debug-main-d88087f.apk` with SHA919b901e... above.

## Git/source provenance

This pass began at main `d1a3fe01e53e5ee1985176e3052a7ab3edcfbbb2`.
It started a no-commit merge of `fix/face-timeshare` at
`529ea7ce2a0dc0fbde6605ddd676d78c60fa3619`, then copied that lane's six dirty
files into main without changing the source worktree:

- scheduler MlRuntime.kt, Residency.kt, FaceLaneShareTest.kt, ResidencyLedgerDagTest.kt
- ML models/Slots.kt and pipeline/BulkExecutors.kt

Subsequent fixes below exist on main only. Never copy the old timeshare snapshot over them.
Check `git status`, `git rev-parse HEAD` and `git rev-parse -q --verify MERGE_HEAD` first.
If the merge remains pending, finish it with all verified changes; do not make a partial
docs-only commit during merge state. All modified/untracked paths at handoff belong to this
integration, including generated schema 11. No reset/rebase or main rollback is needed.

## What was implemented

### People data integrity

Catalog version 10 -> 11 adds nullable `embedding_producer` and `embedding_revision` to
`faces`, ships `MIGRATION_10_11`, and generates schema 11 JSON. Existing face bytes/manual
labels survive with null provenance; migration does not invent compatibility.

`FaceAnalysis.producer` receives the durable analysis record version from AnalysisPaging.
Ingestion separates producer batches; DAO seeds filter producer before per-identity sampling
and require current media revision for known producers. Same-photo seed reuse and dormant
reactivation cannot compare incompatible producers. Cluster keys are namespaced by producer.
DuplicatePersonMerger refuses mixed/unknown producers. PeopleRegrouper partitions known
producers, preserves explicit assignments, excludes unknown vectors from automatic matching.
Clean regroup marker is `people.regroup.clean.v2`, waits for a known-producer vector, and
purge resets both v1/v2 markers.

Calibration reads only requested producer/current revision. Named-people count is distinct
person IDs, not named face rows. Same-photo negative samples require confirmed identities;
uncertain detections are not fabricated negatives. Added populated migration, producer
isolation, duplicate/refinement and calibration regressions.

AppGraph exposes MlResultsBridge, started idempotently from LumaApplication. Ingestion no
longer depends on opening All first. Existing consent/access gates remain in the bridge.

### GPU/background scheduling

Imported deep-queue face-majority policy: target seven-minute face slices and a three-minute
semantic embedding floor for >=2000 queued items; shallow queues retain 45-second starvation
slices after 15 minutes. C0 interaction bypasses background ownership. This is a scheduling
policy target, not a measured 70 percent photo throughput guarantee.

Fixed these additional bugs on main:

1. A virtual-time livelock: parked bulk loads woke one another indefinitely through pin/unpin
   notifications. Bulk reservation retries now release pins and wait two real/virtual seconds.
   Interactive requests retain change wakeups and do not inherit that bulk delay.
2. Mapped caches counted memory but could not be reclaimed. Victim selection can now reclaim
   Mapped down to OnDisk when capacity is needed.
3. A lower-priority stream could steal a slice while an intermediate higher-priority queue
   had deep demand. Yield selection now respects that demand.
4. **Real phone cutout deadlock:** OCR held its detector lease while waiting to acquire its
   recognizer. C0 cutout requested revocation, but revocation was checked only before quanta;
   this wait had no quantum. New checkpointRevokedLeases runs at acquisition entry, each
   residency retry, and governor/lane-share wait polls, plus existing quantum boundaries.
   Existing job cleanup releases retained models. A two-model acquisition regression failed
   with an interactive timeout before the fix, then passed in the full scheduler run.

Test fixture corrections also matter: do not demand reloading a 525MB engine under a permanent
392MB allowance. Pressure simulation restores capacity before asserting both rates; direct
reservation tests use real upward transitions; thermal forecasts are re-sampled at ten seconds
because freshness expires at fifteen. These corrections do not bypass real memory/heat gates.

### Cutout behavior and motion

Android-recognised long press commits the request. Previously an extra 380ms dwell/release
check cancelled cold inference after showing animation. Removed that cancellation path.
Explicit Cancel, Back and page change still cancel. Working has photo-local feedback and
Preparing cutout + Cancel; no full-screen touch catcher while waiting. Ready controls remain
single-flight, disabled/dimmed during copy/share/save, with error recovery. Busy state is read
in the action-card leaf rather than recomposing the full viewer.

New CutoutBreeze adapts the extracted Pixel fingerprint reference, not a generic pulse:
small dwell, then a single 360ms photo-clipped fill/ring/grain wave on readiness; fill peaks
at 15 percent and dies by 56 percent; ring peaks at 20 percent while expanding/dissolving.
No reverse completed wave. Reduced motion omits wave/grain. Cached geometry/native Paint
avoid per-frame geometry allocations. Contour/action visibility does not wait for inference
or depend on an animation crossing a magic commit threshold.

Reference: `docs/design/cutout-breeze-reference.md` and its SVG. The extraction already existed;
this pass did not claim to recover Google's private face recognition model or parameters.

A second cutout bug was proven by parsing the actual ONNX graphs installed on the phone.
Pinned EdgeTAM decoder requires six inputs, including `input_boxes`, which the old adapter
silently omitted. New EdgeTamInputs binds point [1,1,N,2], int64 labels [1,1,N], empty float
boxes [1,0,4], plus image_embeddings.0/1/2 by name; unknown inputs fail explicitly. Encoder
is NCHW float [1,3,1024,1024]. Added two signature tests. The empty-box native execution
still needs a successful phone probe; graph/unit coverage alone is insufficient.

Debug-only explicit `app.luma.debug.CUTOUT_PROBE` action accepts mediaId long, x/y float,
uses the real gateway and logs result/source/coverage/time to LumaCutout without photo bytes.

## Verification actually completed

Frozen pre-final-deadlock-fix run:

| Scope | Tests | Failures/errors |
|---|---:|---:|
| core/data | 379 | 0 |
| core/ml | 244 | 0 |
| selected viewer/cutout | 48 | 0 |
| app | 127 | 0 |

Final runtime change: `:core:ml-scheduler:test :app:assembleDebug --continue`, session 55535,
BUILD SUCCESSFUL, scheduler **158 tests, zero failures/errors**. Includes the new red/green
multi-model revocation regression. Earlier scheduler 157 also passed. The real Compose
long-press regression released the finger before a deferred result, then observed Copy sticker.

Scoped formatting of the last four scheduler files completed successfully in session
**10399**, using absolute paths with `-PspotlessIdeHook`; the formatted source was inspected.
An earlier relative-path formatting call did not format files and printed the absolute-path
requirement. It did not modify unrelated files. Formatting is not new semantic implementation.
Other owned Kotlin files were formatted in the earlier pass. `git diff --check` passed.

Migration fixture uses a short `fp-<8chars>.db` filename: a long Windows temp path produced
SQLite error 14. Real populated schema 10 -> 11 migration test now passes.

## Installed phone state

Pixel 9, serial `51031VDAQ0008S`, package **app.luma.gallery.debug** (regular in-progress
Gallery, no separate People test application). Latest APK installed in place successfully,
launched successfully, and installed SHA-256 matched host:

`919b901e36c27d2f0f6ae633029e0ee5f8850738e6dd8d01b6a0c8bbb54c417e`

APK: `app/build/outputs/apk/debug/app-debug.apk`, built from main working snapshot plus merge.
The earlier candidate hash `2406ff2c...` was superseded by this final deadlock-fix APK.
Schema 11 was verified after the first candidate install. No data clear/uninstall occurred.
First fresh snapshot then: faces=0, media_vectors=3501; detect.face queued22467/running1/
done1/failed754, face.embed skipped1, embed.image done3680. This does not prove face vectors.
A later startup log names embedder.face parked on noBulkWindow, so dependent work exists.
Do not substitute aggregate done or vector counts for per-node face commits.

Latest launch initially gave CUTOUT_PROBE RuntimeUnavailable in 1ms because service startup
was not ready. A second probe was sent after startup, followed by FINISH_NOW. Their terminal
outcomes were not captured before the log buffer rolled; use a fresh filtered log capture.
Final observed semantic logs show EmbedImage invoke/done continuing; the charging worker
reported reason=Thermal with forecast ~0.85, status1. Inspect why worker and interactive
cutout gates differ before attributing any remaining pause to the new lane policy.

Before the final deadlock fix, the probe parked at segmenter.encoder no-victim while OCR held
its first lease. That was the real-device evidence for the new regression. Successful native
mask + action card and sustained face indexing remain open; do not claim them fixed from tests.

Phone model packs were present/verified (EdgeTAM graphs + external data, low-end segmenter,
ormbg + .ok). The installed graph metadata, not the export's empty README, established input
names. Base model card: https://huggingface.co/yonigozlan/EdgeTAM-hf .

## Next actions in order

1. Start from committed main d88087f (plus the following documentation checkpoint). Formatter
   finished and the merge is complete. Inspect current status for later agents' changes before
   editing. Preserve source worktree and schema. No new broad build just for docs.
2. Read LumaCutout + recent LumaIndex logs for the second probe. If runtime is ready, repeat
   only as necessary. Confirm real EdgeTAM inference accepts empty boxes and returns a usable
   subject mask. If binding fails, inspect actual ONNX tensor/error contract before changing
   shapes. A NoSubject from a background point is not an adapter failure.
3. Verify UI on a real person photo: long press, lift after recognition, waiting/cancel, Ready
   action card, copy/share/save busy/errors, Back/page change, reduced motion and both themes.
   Test 360ms motion on the physical phone; debug screenshots cannot prove smoothness.
4. Check FINISH_NOW result and compare SQLite snapshots over a real indexing interval. Require
   detect.face DONE growth, face.embed DONE growth, faces rows with known producer/current
   revision, and continued embed.image progress. Inspect thermal/memory refusal reasons if
   stalled. The phone reported low available memory; do not defeat safety with hardcoded budgets.
5. Only after vectors flow, implement the convergence design in bounded steps with tests.
   Existing thresholds remain assignment0.45/strong0.60/duplicate0.66+0.58. Do not lower them
   to hide split clusters. Obtain labels via the owner-friendly protocol, not raw private dumps.
6. Record installed artifact, actual per-node counts/rates, native cutout result and quality
   limits in verification-ledger/HANDOFF and relevant feature docs. Commit verified groups.

## Deeper People plan and unresolved risks

The architecture is written in `docs/architecture/people-convergence.md`; owner labelling
protocol in `docs/features/people-labelling.md`. **Graph refinement is not implemented.**
Next solver should use multi-mode identity cores rather than a single drifting centroid,
component-wide cannot-link/manual constraints, independent-event corroboration rather than
burst duplicates, conservative ambiguous review and atomic generation/snapshot publication.
Evaluate held-out events with false merges, fragmentation and coverage/uncertainty. A tiny
label set cannot establish near-zero false merges or a claim of superiority to Google.

Producer tags currently identify durable model versions, not a complete preprocessing/backend
configuration epoch. Debug geometry overrides may still mix differently prepared vectors.
Full epoch identity and clean generation barriers need a design/test before certification.
Unknown legacy vectors must not regain automatic compatibility just by stamping a version.

Potential purge/inflight race remains to examine: clearing face ledger/blobs/index while a
native face batch is inflight may allow late writes into the reset generation. Do not claim
an epoch barrier exists. Add a delayed-inference purge regression and generation fence if
needed, including consent revoke/delete/revision change and interrupted publication.

Deletion/edit/vault lifecycle fixes from earlier commits must be exercised with schema11,
including deleting the last photo of a named person, moving in/out of Locked Folder and
refreshing Explore/Documents/Things/Search. Counts and thumbnails must reflect eligible
current media. Do not reintroduce stale identity cards after zero live members.

CPU ONNX face models remain CPU. Semantic text/vision GPU is qualified in prior work; this
pass does not qualify face GPU/NPU or publish benchmark speedups. Interactive cutout must
checkpoint background work without corrupting ledger claims or starving semantic embedding.

## Reproducible local commands

Set JAVA_HOME to Android Studio/jbr, ANDROID_HOME and ANDROID_SDK_ROOT to sibling
`.toolchain/android-sdk`, GRADLE_USER_HOME to sibling `.gradle-local`.
Use `--no-daemon --max-workers=2 --console=plain`, one Gradle at a time.

ADB is `%LOCALAPPDATA%/Android/Sdk/platform-tools/adb.exe`; always add
`-s 51031VDAQ0008S`. Explicit receiver:
`app.luma.gallery.debug/app.luma.app.DebugIndexReceiver`.

- `shell am broadcast -n <receiver> -a app.luma.debug.CUTOUT_PROBE --el mediaId 9128 --ef x 0.5 --ef y 0.4`
- `shell am broadcast -n <receiver> -a app.luma.debug.FINISH_NOW`
- `logcat -d -s LumaCutout:I LumaIndex:I LumaBackend:W -v brief`

Person-labelled candidate media IDs: 9128 (portrait), 23254 and 16608 (square).
Inspect the photo before interpreting quality. Keep personal photo pixels/names/vectors out
of committed docs. For SQLite, adb exec-out run-as cat databases/luma-catalog.db and its WAL
into a temporary directory, then query local sqlite3; do the same for luma-ml.db.
Query ledger ml_work_item grouped by node,state: queued0/running1/done2/failed3/quarantine4/
skipped5. Catalog tables: faces, face_clusters, media_vectors. Copy WAL too, never query
only an old main DB file. No private dumps need be checked into git.

## Copy-ready instruction to the smaller agent

The owner asked the larger agent to implement People and cutout together and asked you to
continue when usage ran out. Read this handoff and HANDOFF.md. Stay on main in the main
checkout, preserve the latest installed APK/source and finish any pending merge. Start with
recent device probe logs and prove native cutout + actual face.embed commits using the
latest installed deadlock-fix build (SHA919b901e...). Then implement the documented People
convergence design in bounded tested steps, preserving constraints and current-media status.
Do not repeat historical investigations or claim full quality from host tests. Keep docs
current, report actual blockers, and continue the implementation without another permission
round for already authorised work.
