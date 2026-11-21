# Continue Gallery

Implementation resumed on **21 November 2026**. Work in
`C:\Projects\android-stuff\gallery-app\app`, on **main**. The desktop's embedding-open checkout
is stale. **Do not control the phone:** explain the required actions and let the owner perform them.
No device commands, installs, navigation or inference probes were run in this pass.

## Current work

Owner: People still groups poorly and runs slowly; unattended charging indexing appears to stop.
Opening People refreshes its counts, but Finding faces stays stationary. That can be delivery of
old results rather than proof of new detection. Do not equate catalog imports with inference rate.

This batch fixes:

- premature connected/idle publication before the first durable ledger sample;
- suppressed CPU scheduling priority inheritance on the ML service binding;
- notification permission incorrectly disabling the foreground work host; worker promotion
  exceptions are logged, and the keeper handles the Android dataSync timeout;
- detection losing a completed prefix when a later photo's admission checkpoints: commit one
  detected photo at a time, matching face embedding;
- ONNX thread-pool competition: disable ORT spinning, let XNNPACK own its compute pool, retain
  threaded CPU fallback, and close SessionOptions after construction;
- corrected faces being excluded from every group after rejecting one identity. Cannot-links
  now reach the matcher; compatible other identities remain eligible. The clean regroup marker
  advances v2 -> v3, with a once-only upgrade test. Confirmed decisions/producers stay isolated.

Read [ML](docs/features/ml.md) and [People](docs/features/people.md) for details and primary sources.
Catalog schema remains **11**, semantic vector-space identity is unchanged, and no media or
embedding catalog was deleted. No thresholds were loosened. The previous control fixes are in
`31685d5` and `1ca5b3e`; the last recorded installed APK is `73205536...` from 19 November.
The current phone installation has not been independently read back in this pass.

## Verification and delivery

Final frozen gates: **861 tests / 0 failures**, plus `assembleDebug` (exit0).
Preserved APK: `dist/app-debug-indexing-2026-11-21.apk`, 212,949,517 bytes,
SHA-256 `b9314300068d784daa4614e76b301a179f3291f0e0f5b677404c9374f04c258a`.
**Not installed.** See [verification ledger](docs/development/verification-ledger.md) for exact scopes.
The commit containing this handoff reproduces the tested source on main. Formatting completed
separately before the final gates; only one Gradle invocation ran at a time. This resumed batch
started on clean main at `073fc41`. Preserve any future unrelated dirty changes.

## Next device check (owner performs it)

1. Install the newly identified regular debug APK in place; retain app data. No separate People app.
2. Open People. Allow the one-time regroup to finish. Record the scanned-photo and learned-face
   counts. Pause/Resume should change state immediately; failure toasts and rolls back.
3. Leave Gallery, use a wall charger without a computer attached, lock the screen for 10 minutes,
   then reopen People and compare both counters. Record any cooling/charger/pause message and
   whether the quiet understanding notification existed. A single UI refresh is not a throughput
   measurement. Repeat after a process restart if needed.
4. If it stalls, collect a bounded read-only diagnostic with the owner's permission. Distinguish
   worker scheduling, foreground promotion/quota, live :ml process state, durable detect.face and
   face.embed movement, and GPU open/invoke failure. No autonomous taps, probes or global settings.

## Still open; do not overclaim

- Native GPU eviction/reopen recovery and unattended sustained speed remain unqualified. The
  process-lifetime LiteRT environment, CPU/GPU space fences and bounded isolated-process recovery
  from the prior pass are retained. GPU semantic work is not GPU face inference: YuNet and ArcFace
  R50 currently run on CPU. Pixel 9 NPU support is not established by a GPU label.
- Full multi-mode, split-and-merge People refinement is **not implemented**. Existing greedy
  assignment plus conservative duplicate merging can still fragment pose/age/lighting modes.
  [People convergence](docs/architecture/people-convergence.md) defines the intended repair.
  Confirm representative identities, relatives, profiles and age changes using
  [labelling](docs/features/people-labelling.md); evaluate held-out events before shipping new
  thresholds/model/backend. More faces or fewer groups is not proof of recognition improvement.
- Cutout native masks were proven previously; animation/options feel remains open. Do not repeat
  expensive probes simply to reconfirm masks. Cutout, GPU semantic and People share a scheduler.
- Existing unreadable-media/video admission failures need classification before broad retry.
  Explore Memories placeholder expansion can still shift the People entry.

[Quality](docs/quality-standard.md), [workflow](docs/development/workflow.md),
[Windows build setup](docs/development/windows.md), [project state](docs/project-state.md),
[open work](docs/development/open-work.md). The old
[19 November handoff](docs/development/indexing-controls-handoff-2026-11-19.md) is historical;
its pause/dirty-tree/test/install paragraphs are superseded by this file and the ledger.
