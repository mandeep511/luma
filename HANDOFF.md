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

The next implementation priority is still **residency/admission churn preventing durable
inference**, then the labelled People refinement (split/cores) beyond the v4 cohesion pass. Do
not reset all data, lower similarity thresholds, or claim Google parity. Original media must
remain intact.

## Latest pass — search and People (21 November evening)

Two owner-reported defects, fixed from the same stored data:

- **Image search** (`164d0aa`): the whole-image path required a stored vector, so a photo
  outside the 7,143 embedded returned "Dates, places and file names work now"; region queries
  always failed. `MlTask.EmbedImage` (wire12) now encodes the example photo/region with the
  query role in `:ml`, and the catalog still ranks it (visibility/scope stay in one owner).
  The coarse phase stays stored-vector-only; the final phase is deadline-bounded and reports
  `Preparing`/`ReferenceUnavailable` honestly. Interactive `embedText`/`embedRegion` bound the
  client await at 8 s instead of hanging (the debug probe ANR'd at 60 s). Text search was
  verified healthy in the same build.
- **People grouping** (`5312ef9`, then the v6 hardening in this pass): the confirmed four-panel
  collage was split by grouping logic, not embeddings. `PeopleCohesion` merges existing groups
  only with a three-photo witness at ≥.66 (two faces/side), never with a same-photo edge, and
  attaches an unpromoted face only with two cross-photo strong neighbours. The owner's live audit
  then confirmed more cases: 603/698 at .964, 599/726 at .899 (blocked by the .58 centroid at
  .576), 42 misplaced faces, and 23 px pattern false positives. v6 adds an overwhelming-evidence
  override for a diluted centroid, a conservative move for faces below the .55 own-evidence floor,
  a 40 px minimum for founding/witnessing/promoting a group, a 50-face growth re-run, and a
  512-bit sign prefilter (the v4 pass took 119 s on 4,093 faces). Marker
  `people.regroup.cohesion.v6`. Anchors, names, covers, constraints and display ids are preserved.
  See [the sample audit](docs/development/people-audit-sample-2026-11-21.md).

Gates: **1,082 tests / 0 failures** (scheduler174, ml251, data398, search76, people56, app127)
plus `assembleDebug` for the v4 build; after the v6 changes, `:core:data` is **400/0** and
`assembleDebug` passed. Current APK SHA-256
`73489969532d89f94a08bd239b44b6fc2173639041a99ddd2dc2b9b76b01a657`, built from the current
source with the uncommitted launcher assets. **Not installed**: the owner removed the device after
the v4 install. The phone currently runs the earlier `124ab58d…` (v4) build, which already
published the first cohesion generation.

## Authorization and device

The latest owner explicitly authorized installation/testing and private catalog/vector/image
inspection. Fresh confirmation: **“Yes—install and continue testing.”** This superseded the older
no-device instruction. Now the owner requests a documentation pause; do not begin more tests in
this handoff pass. No uploads, global device setting changes or original-media deletion occurred.
Use serial **51031VDAQ0008S**, package **app.luma.gallery.debug**, UID10665. No separate People app.

## Delivered and installed

The **current** build is the v6 source (catalog11/ML3/**wire12**), with the search and People
cohesion work above. Its APK is staged as `dist/app-debug-main-people-v6-2026-11-21.apk`
(SHA-256 `73489969…`) and is **not installed**: the owner removed the device after the v4 install.
The phone last ran `124ab58d…` (21:09:23, v4), which already published the first cohesion
generation. The built artifact includes the other lane's uncommitted launcher artwork; our commits
exclude those files, so do not claim byte reproducibility from source alone.

The previous installed build before that was `7d270db`+follow-up
(`dist/app-debug-indexing-final-2026-11-21.apk`, 211,793,595 bytes, SHA-256 `338d81ec…`). It
contains readiness/binding/notification-host fixes, one-photo face checkpoints, ONNX thread-pool
cleanup, v3 regroup, wire11 ID paging and catalog-visible reconciliation, post-commit deletion
notification, video skips and the Finish-now wake lease. Catalog schema **11**, ML schema **3**.
No schema migration or semantic-space change.

Gates: the full six-module run was **1,082 tests / 0 failures** (scheduler174, data398, ML251,
search76, people56, app127) for the v4 build. After the v6 changes, `:core:data` is **400/0** and
`assembleDebug` passed; scoped formatting passed. Python audit fixture1/1 passes. No benchmark/lint
or full physical UI qualification. See [ledger](docs/development/verification-ledger.md).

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
