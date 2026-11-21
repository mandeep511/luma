# Continue Gallery — 21 November 2026 handoff

## Copy-ready instruction

The owner asked to pause implementation and leave a complete handoff before credits run out.
Resume only when asked. Work on **main** in `C:\Projects\android-stuff\gallery-app\app`;
the desktop embedding-open checkout is stale. Read this, [start here](docs/start-here.md),
[quality](docs/quality-standard.md), [workflow](docs/development/workflow.md), and the
[full audit](docs/research/people-indexing-audit-2026-11-21.md). Preserve unrelated launcher changes.
Do not repeat completed probes or mistake pending graph design for implemented recognition quality.

The next implementation priority is **residency/admission churn preventing durable inference**,
then People convergence using confirmed real labels. Do not reset all data, lower similarity
thresholds, or claim Google parity. Original media must remain intact.

## Authorization and device

The latest owner explicitly authorized installation/testing and private catalog/vector/image
inspection. Fresh confirmation: **“Yes—install and continue testing.”** This superseded the older
no-device instruction. Now the owner requests a documentation pause; do not begin more tests in
this handoff pass. No uploads, global device setting changes or original-media deletion occurred.
Use serial **51031VDAQ0008S**, package **app.luma.gallery.debug**, UID10665. No separate People app.

## Delivered and installed

Previous source `7d270db` already contains readiness/binding/notification-host fixes, one-photo face
checkpoints, ONNX thread-pool cleanup and cannot-link regroup v3. This handoff's commit adds:

- publish current phase before Pause/Resume ACK; clear v3 marker on face purge;
- RF-DETR multi-tensor graphs use the process-lifetime LiteRT environment;
- Finding faces reads detection coverage, rather than successful face-bearing embed work;
- wire11 bounded runtime-ID paging and catalog-visible membership reconciliation;
- post-commit source deletion notification, acknowledged forget and cancelled bulk claims;
- explicit video skips for image-only executors, including historical failed work;
- Finish-now partial CPU wake lease only while Running, released on waits/end/destruction,
  capped6h. It does not keep the screen awake. Worker wake ownership remains WorkManager's.

Catalog schema **11**, ML schema **3**, wire **11**. No schema migration or semantic-space change.
Installed and independently read back:
`dist/app-debug-indexing-final-2026-11-21.apk`, **211,793,595 bytes**,
SHA256 **338d81ec6dd4f3b6f1dbc8611ba52c93e8b4f17af9eda80ef1247c3721098ea4**.
In-place install succeeded. Built APK includes the other lane's uncommitted launcher artwork;
our source commit excludes those files. Do not claim byte reproducibility from our commit alone.

Gates: scheduler174 + data390 + ML251 + People56 = **871 tests, 0 failures/errors/skips**;
APK assembly and scoped formatting passed. Python audit fixture1/1 passes. No benchmark/lint or
full physical UI qualification. See [ledger](docs/development/verification-ledger.md).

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
in group photos. Add diverse appearance/event cores and resumable full-library split/refinement;
the current greedy/top8/first24 exemplar mechanisms remain. Quality flags are not measured; small
crowd crops need preprocessing checks. See [convergence](docs/architecture/people-convergence.md).
Full multi-mode refinement is still **unimplemented**. Resetting groups alone cannot fix it.

## Exact continuation steps

1. Read portable audit; check current HEAD/dirty tree, device and other lane activity first.
2. Fix memory/admission using a bounded regression and measured native open/release allocations.
   Prove actual successful inference after pressure, model handover and query interruption.
3. Verify all alternate lifecycle paths: hide/delete source, access loss, reconnect and late results.
   Startup repair is proven; every alternate path is not. Align image-only searchable denominator.
4. Build/format once per frozen batch, install normal app, read back hash, then collect durable
   detector/learner deltas during a genuinely unattended screen-off wall-charger run.
5. Implement People graph refinement against real labels, including confirmed collage, real group
   photos, lookalikes/relatives and low-quality bridges. Test arrival order, cancellation and recovery.
6. Update this handoff and canonical state with evidence; no performance or accuracy claims from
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
