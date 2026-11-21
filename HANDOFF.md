# Continue Gallery — 21 November 2026 handoff

## Copy-ready instruction

Resume on **main** in `C:\Projects\android-stuff\gallery-app\app`; the desktop embedding-open
checkout is stale. Read this, [start here](docs/start-here.md), [quality](docs/quality-standard.md),
[workflow](docs/development/workflow.md), the [full audit](docs/research/people-indexing-audit-2026-11-21.md),
and the three lane reports under `docs/development/`:
[people recluster](docs/development/people-recluster-plan-2026-11-21.md),
[memory admission](docs/development/memory-admission-plan-2026-11-21.md) and
[search hang](docs/development/search-hang-analysis-2026-11-21.md).
Preserve the unrelated launcher changes in the worktree.

The next implementation priority is **residency/admission churn preventing durable inference**, then
the labelled People refinement: a stable origin-person column, the review/merge surface, and the
calibration session. Do not reset all data, lower similarity thresholds, or claim Google parity.
Original media must remain intact.

## Latest pass — search, People batch rebuild and face-in-search (21–22 November)

Three owner-reported lanes, all verified from stored/serial data:

- **Image search** (`164d0aa`): the whole-image path required a stored vector. `MlTask.EmbedImage`
  (wire12) now encodes the example photo/region with the query role in `:ml`, and the catalog still
  ranks it. Coarse stays stored-vector-only; the final phase is bounded and reports
  `Preparing`/`ReferenceUnavailable`. Manual Pixel 9 probe: `"tshirt"` returns 30 semantic hits;
  a collage photo returns the collage family at .91–.99; an **unindexed** WhatsApp photo returns
  the same woman across photos at .80–.86. Cold start on a locked phone took ~36 s to admit the
  encoder and correctly reported `Preparing`. Evidence:
  [search image probe](docs/development/search-image-probe-2026-11-21.md).
- **People batch rebuild** (`PeopleBatch`, marker `people.regroup.batch.v7.4`): the v6 cohesion
  pass still duplicated or mixed small identities on the live catalog. The clean rebuild now runs
  a centroid ladder .74→.34 ("the large groups stay whole"), then separates an absorbed tight
  series, protects a split small prior identity, splits a small unrelated fusion, and merges an
  evidenced fragment. On the live 5,206-face catalog (4,452 comparable) it produced 100 groups
  with at least three photos and **0** share-based duplicate-evidence pairs (v6: 4); the 1277
  collage is one group, 665 is one 18-face group, and the v6 duplicates 603/739, 620/703 and
  620/705 are gone. **Not solved:** the beige-cap photos the owner confirmed as 599 score only
  .731 in this space (a 107-face 718 group), 689/690 score .411, and 601/619 plus 690+600 remain
  small mixed/junk groups. Those need labels/a review surface or a better embedder, not a lower
  threshold. See [the batch experiment](docs/development/people-batch-experiment-2026-11-21.md)
  and [the sample audit](docs/development/people-audit-sample-2026-11-21.md).
- **People and faces in search** (`166dfea`): a people strip with real covers and counts, a
  per-query "Hide people" state that strips face evidence without losing literal/visual hits,
  a non-destructive region editor (draw, move, resize, no zoom), and an evidence-level person
  route. `feature/search` 94/0; `:app:compileDebugKotlin` passed. Design notes:
  [holistic parity](docs/development/holistic-feature-parity.md).

Gates: full six-module **1,082/0** for the v4 build; after the batch work `:core:data` is
**407/0** (including `PeopleBatchTest` and `PeopleRegrouperTest`) and `assembleDebug` passed.
Current APK SHA-256
`ca046f90cf048f6ed9800ee8fcd53ad29020453a3adbf5e75f8d13e5a6bcf5d1`, built from the current
source with the uncommitted launcher assets. **Installed in place** on the Pixel 9
(`lastUpdateTime` 2026-11-22 00:46) and the `.v7.4` generation is complete on 5,206 faces. The
device kept indexing during the work (4,162 → 5,206 faces), so the catalog is the live moving
target; the marker records the last complete pass.

The v7.4 plan took **107 s** on 5,206 faces (the fragment/medium scan is the expensive part);
the earlier passes were 31–42 s. It runs on `Default` after a 50-new-face trigger, not per photo.

## Authorization and device

The latest owner explicitly authorized installation/testing and private catalog/vector/image
inspection. Fresh confirmation: **“Yes—install and continue testing.”** This superseded the older
no-device instruction. Now the owner requests a documentation pause; do not begin more tests in
this handoff pass. No uploads, global device setting changes or original-media deletion occurred.
Use serial **51031VDAQ0008S**, package **app.luma.gallery.debug**, UID10665. No separate People app.

## Delivered and installed

The **current** build is the v7.4 batch source (catalog11/ML3/**wire12**) plus the face-in-search
and image-probe changes. Its APK is staged as `dist/app-debug-main-people-v7.4-2026-11-22.apk`
(SHA-256 `ca046f90…`) and is **installed in place** on the Pixel 9 (`lastUpdateTime`
2026-11-22 00:46). The built artifact includes the other lane's uncommitted launcher artwork; our
commits exclude those files, so do not claim byte reproducibility from source alone.

The previous installed build was `124ab58d…` (v4 cohesion) at 21:09:23; it published the first
cohesion generation (4,093 faces). The v6 build `73489969…` was staged but not installed. The
build before that was `7d270db`+follow-up (`dist/app-debug-indexing-final-2026-11-21.apk`,
211,793,595 bytes, SHA-256 `338d81ec…`): readiness/binding/notification-host fixes, one-photo face
checkpoints, ONNX thread-pool cleanup, v3 regroup, wire11 ID paging, post-commit deletion
notification, video skips and the Finish-now wake lease. Catalog schema **11**, ML schema **3**.
No schema migration or semantic-space change.

Gates: the full six-module run was **1,082 tests / 0 failures** (scheduler174, data398, ML251,
search76, people56, app127) for the v4 build. After the v7 batch work, `:core:data` is **407/0**
(including `PeopleBatchTest` and `PeopleRegrouperTest`) and `assembleDebug` passed; scoped
formatting passed. Python audit fixture1/1 passes. No benchmark/lint or full physical UI
qualification. See [ledger](docs/development/verification-ledger.md).

## Device evidence and remaining fault

Startup removed **1,894** runtime assets absent/hidden in catalog. Verified snapshot:21,812 runtime
assets; **0 missing/inaccessible/hidden**. Historical video work now has named unsupported skips.
Failed rows: semantic2154→3, detector.face756→2, detector.object849→2, OCR1→0.
Pause released `Gallery:FinishNow`; acknowledged Resume persisted false and reacquired it.

**Still stalled:** post-repair to handoff (~17:08–17:12) durable Done did not advance:
face detection4237, object4777, semantic6982, face embedding1656, OCR697. Catalog faces2154→2928
reflect delayed bridge delivery, not new inference. Live model loads churn with declared87–235MB,
private resident~1.7–2.4GB, budget~166–479MB. Semantic Prepared needs437MB, ArcFace300MB.
An open model's allocations may be missing from admission credit, native arenas may be retained,
or external pressure may dominate: hypotheses requiring measurement, not established causes.
Inspect MemoryBudget.compute/updateMemory, Residency reserve/trim, model open/release and process
memory sampling. Keep safety gates. Record construction/release allocations and durable commits.

GPU Index open requests were observed twice with text/visionGpu; no sustained successful GPU
throughput or per-vector actual-backend proof. OCR GPU compile failed and used CPU. Standalone
LiteRT CPU-only registration is not proof of LiteRT-LM GPU loss. One query returned Preparing;
no successful final query was observed. No NPU proof. Avoid simultaneous bake-offs/cutout probes.

Screen was Dozing with wake lease held at17:10:58 but Awake before the17:12:25 read. Therefore
screen-off/unplugged/wall-charger progress remains **unqualified**. No host-attempt throughput
number substitutes for a durable count delta. Old Faces679→1019 measured embedding-photo coverage,
not detection; do not compare it with historical detector33/hour. Perf item rates include attempts.

## People audit: confirmed defect, not a solved quality upgrade

Private1796-vector audit: current RGB producer, proper512-byte int8 vectors, no zero vectors;
1795 eligible,72 groups,0 explicit label constraints. No producer mismatch explains empty calibration.
51 faces have stronger other-group neighbors by>.04. Nine pairs pass nearest-top8≥.66 but all
share photos and hit the universal co-face merge veto. Inspecting authorized originals exposed
collages, statues and printed faces. The owner confirmed **all four portrait-collage faces belong
in one People group**. This is a real regression label, stored privately in `owner-labels.json`;
it has not been applied as a live catalog correction.

Implement contextual co-occurrence and owner must-links without merging ordinary different people
in group photos. The **v4 cohesion pass** now handles the conservative half: witness merges of
existing groups, no same-photo merge edges, and collage attachment via cross-photo neighbours.
Diverse appearance/event cores, full-library split/refinement and owner must-link propagation
remain unimplemented; the greedy/top8/first24 exemplar mechanisms remain for **new** ingestion.
Quality flags are not measured; small crowd crops need preprocessing checks. See
[convergence](docs/architecture/people-convergence.md).
Resetting groups alone cannot fix the remaining refinement.

## Exact continuation steps

1. Read portable audit; check current HEAD/dirty tree, device and other lane activity first.
2. Verify on the installed build: image search on an unindexed photo and a region; the v4 People
   pass's merge/attachment result (log `LumaPeople regroup plan ... ms`), the confirmed collage,
   ordinary group photos and names/covers. Report exact toasts/state lines if anything fails.
3. Fix memory/admission using the measured plan and a bounded regression; prove successful
   inference after pressure, model handover and query interruption. The 8 s encode bound is a
   truthful backstop, not a throughput fix.
4. Verify all alternate lifecycle paths: hide/delete source, access loss, reconnect and late results.
   Startup repair is proven; every alternate path is not. Align image-only searchable denominator.
5. Build/format once per frozen batch, install normal app, read back hash, then collect durable
   detector/learner deltas during a genuinely unattended screen-off wall-charger run.
6. Implement the remaining People split/refinement against real labels, including the confirmed
   collage, group photos, lookalikes/relatives and low-quality bridges. Test arrival order,
   cancellation and recovery. The current one-shot v4 pass is the rollback baseline.
7. Update this handoff and canonical state with evidence; no performance or accuracy claims from
   synthetic tests alone. Original private evidence never enters Git.

## Local evidence and environment

Ignored `validation/device-2026-11-21-indexing/` contains WAL-aware `snapshot.py`, snapshots
`after-soak/`, `post-repair/`, `handoff/`, `vector-audit.json`, `owner-labels.json`, images and
`live-runtime.log`. Both databases passed quick_check. These files are optional; the portable audit
contains needed findings. Read-only reusable audit/tool test are committed under `tools/people/`.
Python: `C:\Users\klinu\miniconda3\python.exe` (numpy available).
ADB: `..\.toolchain\android-sdk\platform-tools\adb.exe`.
Gradle env: JAVA_HOME Android Studio jbr, ANDROID_HOME/SDK_ROOT `..\.toolchain\android-sdk`,
GRADLE_USER_HOME `..\.gradle-local`. One invocation, --no-daemon --max-workers=2 --console=plain.
Sandbox shell startup currently fails; commands used reviewed escalated PowerShell in actual repo.
No new worktree or subagents were used. The final documentation pause stops our owned logcat
monitor; indexing is left in its acknowledged running state, though progress is not proven healthy.
