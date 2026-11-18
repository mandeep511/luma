# Handoff for the next agent

**Latest usage-boundary handoff:** [People and cutout continuation, 19 November](docs/development/people-cutout-handoff-2026-11-19.md).
Read it first. Implementation/merge committed on main as **d88087f**; tree clean afterward.
No running build/install sessions remain. Final scheduler suite is 158/0; latest in-place installed APK SHA starts
`919b901e`, including the device-discovered multi-model revocation fix. Native cutout and
sustained face indexing are not yet certified. The detailed handoff supersedes older WIP
paragraphs below and includes exact next steps, regression evidence, source/merge state,
commands, hypotheses and a copy-ready smaller-agent instruction.


Continue **Gallery**, a native Kotlin/Jetpack Compose Android gallery (internal name Luma). Make a
scattered photo library feel effortless through craftsmanship, continuity, speed and useful
on-device AI. Implementation is **active again**; the 10 November documentation pause is over.

## People convergence design — 19 November 2026

The smaller agent's hard-problem brief is addressed in
[the convergence design](docs/architecture/people-convergence.md) and
[the in-app labelling protocol](docs/features/people-labelling.md).
They specify a provenance gate, multi-mode identity cores, component-wide constraints,
independent-event corroboration, conservative review, snapshot publication and lane
ownership. This is a proposed implementation, not a shipped refinement algorithm.
Current assignment code uses 0.45, not the brief's historical 0.57. A small label set
cannot establish near-zero false merges. Validate the complete procedure on held-out
events and report coverage and uncertainty. The smaller agent owns in-flight face-majority
time-sharing. Keep its runtime work separate from the solver/schema ownership freeze.

## Active People and cutout work — 19 November 2026

The owner assigned both People and cutout to this agent. They asked that remaining usage
be used on implementation and a smaller-agent handoff be preserved before exhaustion.
Use `C:/Projects/android-stuff/gallery-app/app` on main, not the old detached Codex checkout.

### Current source and ownership

Historical base HEAD was `d1a3fe0`. The merge of `fix/face-timeshare` at `529ea7c` was started
without committing, then the lane's six-file uncommitted face-majority snapshot was
copied into main. The source worktree was preserved. Additional runtime fixes below exist
only on main. All implementation is now committed as `d88087f`; the merge is complete.
Do not replace them with the older time-share snapshot.

- Runtime now targets seven-minute People slices and a three-minute embedding floor for
  deep queues, with shallow-queue starvation protection. C0 cutout bypasses background
  share ownership. Main fixes a zero-time retry livelock by delaying bulk admission
  retries for two seconds, permits reclaiming Mapped caches, and prevents lower-priority
  work stealing a deep People queue's turn. See `docs/features/ml.md`.
- Catalog schema 11 adds `embedding_producer` and `embedding_revision` to faces, with a
  10-to-11 migration and committed-schema candidate. Legacy rows retain bytes and labels
  with null provenance. FaceAnalysis transports durable result versions into the catalog.
  Seed selection filters producers before sampling, cluster keys are namespaced, duplicate
  reconciliation refuses incompatible/unknown vectors, and regroup v2 partitions them.
  Purge resets completion markers. Dormant vectors cannot match across producers.
- Calibration now uses the requested producer and current revision. Same-photo negatives
  require confirmed identities, and named-people counts are distinct identities.
- Application startup starts the existing idempotent results bridge, avoiding dependence
  on visiting All. Existing consent/visibility gates stay in the bridge/gateway.
- Cutout no longer cancels inference when a finger lifts after Android recognised a
  long-press. It has cancellable Preparing feedback, a photo-clipped 360ms fill/ring/grain
  completion adapted from the extracted Pixel reference, reduced-motion handling, local
  action-processing state and disabled/dimmed duplicate actions. Errors restore controls.
- Debug `CUTOUT_PROBE`, sent explicitly to DebugIndexReceiver with a mediaId and x/y floats,
  calls the real point-segmentation gateway and logs LumaCutout result/time without pixels.

### Verification and known remaining work

The real viewer gesture regression passed with delayed inference and finger release,
then Copy sticker visible. New producer-isolation and migration tests exist. The short
migration fixture name avoids a Windows SQLite path-length failure. A populated schema-10
fixture upgrades successfully and preserves legacy bytes without inventing provenance.

The combined scheduler run initially spun in the low-budget simulation. A JVM stack dump
proved zero-time admission retries. After real backoff, five failures narrowed to two,
then one. Direct reservation tests now request real upward transitions and use a budget
that can hold either engine. Pressure simulations restore capacity before asserting both
rates. Thermal testing warms the drain before adding competing faces, and its forecast
must be re-sampled every ten seconds. The last thermal failure was an unsampled initial
20-second settle against a 15-second expiry; the test has been corrected. Full combined
verification must be rerun/confirmed before claiming success.

The final combined scheduler/ML/APK gate passed (session 80073): scheduler 157,
ML 244, data 379, selected cutout/viewer 48, app 127, all zero failures/errors.
The data/viewer/app suites were from the preceding frozen-source run. APK installed
in place successfully on Pixel 9 and its device checksum matches host:
`2406ff2c68e9821863440271973fa013746ef796ce16ff153332b2a0bc0b3025`.
Catalog migration to schema 11 was verified. At the first fresh snapshot faces=0,
media_vectors=3501; detect.face queued=22467/running=1/done=1/failed=754,
face.embed skipped=1, embed.image done=3680. A detector completion with no faces
is not a face embedding success.

The real cutout probe revealed a further runtime deadlock: `ocr.detector` holds its
lease while `ocr.recognizer` waits for memory, so C0 `segmenter.encoder` reports
no-victim. Revocation was checked only at quantum boundaries, not while acquiring
another model. A two-model acquisition regression has been added to the scheduler
harness and is being run red before fixing the acquisition/wait checkpoints.
Do not claim native cutout success or sustained People progress yet. No global
settings or original media were changed.

A second cutout root cause was proven by parsing the ONNX files actually installed on
the phone. Its decoder requires input_boxes in addition to points, labels and the three
image_embeddings.0/1/2 inputs. The old adapter omitted input_boxes. New EdgeTamInputs.kt
binds empty float32 [1,0,4] boxes for point-only inference and rejects unknown inputs.
EdgeTamInputsTest covers the complete real signature. The ONNX export README is empty;
the installed graph and linked base model card are the contract evidence. This new code
is in the final ML gate above and has not yet had a phone inference probe.

The phone now has the combined schema-11 build above. The former APK was
`dist/app-debug-main-74897ff.apk`, SHA256
`1e760e75ef1858f3c8ddb8fc4126b5997bc8a53b219ea51330c23fb52052f257`.
USB is connected. Candidate photos with a person object label are media IDs 23254,
16608 and 9128 (the last is portrait). Always pass serial `51031VDAQ0008S`.
Do not modify device-global settings or erase the daily app.

After host gates, install regular Gallery in place, verify its checksum/schema, launch
it and use the existing FINISH_NOW action if needed for a foreground indexing window.
Measure detect.face and face.embed commits separately from embed.image growth. The share
has a startup floor and thermal/memory gates, so inspect actual reasons rather than
announcing a rate. Probe cutout on a real subject photo at an appropriate point, then
verify the actual action card and release behavior. Append exact installed APK identity
and before/after ledger/catalog counts here and in the verification ledger.

Graph refinement, full preprocessing/backend provenance, labelled holdout evaluation,
and GPU qualification of CPU face models remain open. Producer tags now isolate model
versions, but cannot retroactively prove legacy configuration. The plan and owner label
protocol are in `docs/architecture/people-convergence.md` and
`docs/features/people-labelling.md`. Never claim measured identity convergence from the
structural regroup or synthetic tests. The last labelled convergence example still has
one apparent identity split across groups. No owner labelling has occurred in this pass.

## Current integration

Use `main` for the consolidated schema-10 build. The wave at `a397450` is the integration baseline,
and `main` adds People grouping and media lifecycle repairs. Follow the
[open-work queue](docs/development/open-work.md) for remaining device verification.

## Get up to speed

Read [.agents/skills/taste/SKILL.md](.agents/skills/taste/SKILL.md) first — required before
non-trivial work. It makes you state the VARIANCE / MOTION / DENSITY dial (project defaults `5 / 4 /
7`) and pass a 10-dimension rubric at 38/50 before you call anything done. Then read
[start here](docs/start-here.md), [project state](docs/project-state.md),
[roadmap](docs/roadmap.md), [AGENTS](AGENTS.md), [workflow](docs/development/workflow.md), the
[16 November session record](docs/development/session-2026-11-16.md) (current decisions and numbers)
and the [11 November record](docs/development/session-2026-11-11.md) (device findings and root
causes). Read the [original brief](docs/brief.md), [quality standard](docs/quality-standard.md),
[spec](docs/spec.md) and the affected feature/screen/motion contracts before decisions. Use the
[Windows guide](docs/development/windows.md) for this machine.

## Carry the founder's standard into every decision

These are the user's words; spelling is preserved:

> Think highly creatively, don't let sloppy, bare minimum, first thought creative effort win in your decisions.

> everything should be beautifully placed such that it's intuitive and not in the face.

> We need super useful AI features to be sprinkled accross the app in right places with beautiful UI and geniunely helpful UX that feels like it just works.

> every minnor to major thing should be thought of and polished for smoothness, UI, UX, space, performance, and quality

Walk the person's actual task before coding: what are they trying to do, where will they look, what happens when it fails, and what context should survive Back? Review placement, reach, accessibility, both themes, cancellation, restoration and large libraries. A beautiful screen with fake results or silent taps is unfinished.

## Current state (16 November 2026)

- `main` was `35f24f3` before this docs pass: the `gpu-index` merge (`fbf51d8`), its reconciliation
  (`82e2b9d`), the post-merge docs, the taste-skill rewrite (`19d47a6`) and the model-discovery skill
  (`35f24f3`). Run `git rev-parse HEAD` after this commit. Older worktrees are provenance, not
  alternate sources of truth.
- One pinned embedding space is the contract: role is intent (Index/Query share one engine shape),
  the space journal and v8 migration/rollback decide which corpus may be ranked, per-space indexes
  carry the vectors, and qualification is persisted per artifact/backend/modality. A query preempts
  indexing at an item boundary and every search reaches a terminal state. Budgets, dtype, prefixes
  and space identity are owned by
  [02-config.md](docs/research/embedding-acceleration/02-config.md); do not restate them here.
- Device evidence, Pixel 9 build `2026-11-16 00:09:20`: GPU drain at 32–50 images/min, a query
  during the drain answering in 0.3–1.0 s with `unavailable=null`, and rows 1,991 → 2,095 across
  four query bursts. Host evidence from the merge: `:core:ml-scheduler:test`, `:core:ml`,
  `:core:data`, `:feature:search`, `:app:compileDebugKotlin` and `:app:assembleDebug` green.
  The four pre-merge `ConductorSimulationTest` failures are historical; the 13 November run
  recorded 70/0.
- Not done: the 23k index on a physical phone, a labelled retrieval-agreement gate, a 30-minute
  away drain, post-RGB face calibration, a current signed multi-device APK, lint and benchmarks.
- Research and reproduction: [docs/research/embedding-acceleration/](docs/research/embedding-acceleration/README.md).
  The sections below this one describe the 11–13 November state and are historical.

### Branches and what each is for

| Branch | Tip at this pass | Purpose |
|---|---|---|
| `main` | `35f24f3` + this docs commit | The integration result. Work and commit here unless a lane owns its own branch. |
| `acceleration-audit` | `959b33d` | **Unmerged.** Labelled-relevance harness, CPU/GPU forensic comparison, exact token-budget sweep. The retrieval gate lands here. |
| `feature/text-copy` | `d9c20cc` | **Unmerged.** OCR word-geometry and Devanagari decision; docs only, no app code. |
| `feature/cutout-affordance` | `615b590` | **Unmerged.** Cutout affordance work. |
| `explore/ui-ux` | `e1cecae` | **Unmerged.** UI pattern research (docs). |
| `fix/drain-completion` | `d8e6a8d` | Reserved for the drain false-completion / re-arm hypothesis (G7). No commits yet. |
| `feature/locked-folder` | `d8e6a8d` | Reserved for the vault. No commits yet. |
| `gpu-index`, `cpu-perf`, `query-warm`, `grid-parity`, `search-embeddings`, `memories*`, `cutout-*`, `feature/batch-day` | merged | Provenance. Do not rebase or cherry-pick them; they are already in `main`. |

Worktrees for the active and reserved branches are checked out under
`C:/Projects/android-stuff/gallery-app/` (`acceleration-audit`, `textcopy`, `cutout`, `ui`,
`fix-drain`, `vault`, `batchday`). Keep one Gradle invocation at a time across all of them.

## Earlier state (11 November 2026, later pass)

- Checkout: `C:/Projects/android-stuff/gallery-app/app`. Current device: **Pixel 9, Android API
  37, arm64-v8a**, 23,516-photo library, package `app.luma.gallery.debug`. Earlier evidence is a
  Pixel 11 Pro with 13,779 photos; it disconnected during the follow-up pass.
- Earlier source: **`HEAD c268b8f`** (tip of the 12-13 November interaction pass), historical tip
  (only the git-ignored `validation/` evidence is outside it). The AI wave is committed in
  `e1ad1f2` (runtime/models), `d1bf179` (catalog/search/UI), `6d1a227` (model management),
  `2e02172` (indexing/notification/documents/people robustness) and `faad4c6`; the interaction pass
  is `c710469` (long-press), `1ff50fb` (whole-frame thumbnails), `86752b5` (id-anchored pager +
  selection control), `ed79e19` (expand flow), `ff72dee` (video letterbox), `0a3a9c2` (editor test
  compile), `61bf49a` (audit docs), `c268b8f` (keyboard `S`, tolerant restore); docs `3ca9de5`;
  the saved integration baseline through `1a1d500`. **Any document that still says HEAD `9c92389`,
  `2e02172` or `faad4c6` is stale.**
- **Committed, code + tests (device evidence for the freeze fix only; the rest is unit/emulator):**
  - All multi-select trash: confirmation, `TrashRepository`, Undo and the Recently Deleted entry
    (`AllTrash.kt`, `AllTrashControllerTest`, `SelectionStateTest`, extended `AllScreenTest`).
  - Viewer open-flash root-cause fix: the placeholder is the true centre-crop square
    (`ThumbPlacement.kt`, `ThumbPlacementTest`); no fabricated top/bottom bands.
  - Video editor slice: trim in/out, mute, measured "Suggest a moment", stream-copy export, a
    `VideoEditorRoute` in `LumaNavDisplay` and a `ViewerDestination.VideoEditor` entry from Viewer.
  - Documents classifier v4: 2 sharp positives, 3 specific negatives, 0.05 margin, hard veto when a
    detected face covers ≥2 % of the frame. Replaces the v3 probes.
  - ArcFace preprocessing corrected BGR→RGB, with the producer identity bumped to
    `faces.yunet-buffalo_s@2023mar-rgb`; existing face rows are invalidated and must re-embed.
    Threshold recalibration is pending, so identity quality is **unmeasured**.
  - People duplicate-merge crash fix: sequential merge plan (never chained), stale-target guard on
    `NotFound`, serialized ingest and bridge isolation.
  - Reporting copy split: per-photo People copy says "photos scanned for people"; only the canonical
    Visual coverage number is called "photos understood" (Search, Settings, notification).
  - Background indexing: no longer exits on a cold `Idle` (`bulkWindowSettled` + 20 s grace,
    `IndexWindowSettleTest`), WorkManager is armed before runtime planning, per-node bulk-stream
    failure guard + `MlLog` diagnostics, Governor relaxes lane bans and batch shrink in
    Background/ScreenOff, binder polling backs off (15 s analysis, 10 s vectors).
  - GPU vision path: encoder and adapter header sections parsed separately, watchdog with CPU
    fallback, debug bake-off (`SET_EMBEDDING_BACKEND`/`EMBED_BAKEOFF`). That pass defaulted to CPU;
    the 16 November merge replaces it with persisted qualification plus FLOAT32 on accelerated
    engines. **At that date there was no device GPU parity result or measured speedup; the 16
    November merge and the Pixel 9 drain superseded this.**
- **Device-observed (Pixel 9):** the `understanding` notification re-posts after open→close and its
  count rises; charging is recognized; retries are linear (30 s). The `:ml` freeze while cached is
  **fixed**: `IndexingForegroundService` (started from `MainActivity.onPause`) moved the process
  from `cch-empty` to `prcp`, and `EmbedImage invoke` continued while Gallery was hidden. The
  whole-library plan is paced (512-item pages, 150 ms) so it no longer trips "excessive binder
  traffic during cached". Still unproven: a 30+ minute away run with the screen off.
- **Verified earlier (Pixel 11 Pro, the AI-wave device):** four packs downloaded and
  `.ok`-verified, RF-DETR split tensors, PP-OCRv6 text, little-endian face transport (max cosine
  0.785), catalog counts `media_vectors` 1,831 / `media_objects` 1,099 rows over 685 photos (726 is
  `detect.obj` done) / `media_text` 49 / `faces` 212 / `persons` 10. Those are a partial index, not
  full-library truth.
- **Blocked / not done at that date:** full index on either device; the GPU parity gate (superseded
  by the 16 November drain; the retrieval-agreement gate is still open); labelled face/relevance
  evaluation and post-RGB threshold; unlocked UI walk of trash, Viewer, video editor, Documents and
  People; multi-device APK; full suite/lint/benchmarks. The four `ConductorSimulationTest` failures
  recorded here were historical; the 13 November run was 70/0.
- **Freeze fix landed 12 November:** `IndexingForegroundService` is started from
  `MainActivity.onPause` (the last legal moment for an FGS start) and stopped on `onResume`/index
  completion. On device `:ml` moved from `cch-empty` to `prcp` and `EmbedImage invoke` continued
  while Gallery was hidden. The earlier expedited-work attempt was wrong and crashed on launch
  (WorkManager forbids charging constraints on expedited work); it was removed.
- **Doc ownership gap closed:** `AGENTS.md` and `docs/start-here.md` now carry `2e02172` and the
  current lanes.

## What was fixed (do not regress)

1. `Finish now` FGS type: pass `FOREGROUND_SERVICE_TYPE_MANIFEST` (explicit `mediaProcessing` was
   rejected on API 37 as "type none").
2. Start the foreground window **before** the library enqueue scan.
3. Build the analysis DAG only from models present on disk; absent Face/Object packs must not spin
   and starve Visual.
4. Admit model-load quanta (`Governor.admitsLoad`) whenever a bulk window is open.
5. Ignore lane bans and the 1-second duty budget for C3 inside a Finish-now window.
6. Never close the foreground window on a transient power/thermal wait; keep it and report.
7. Accelerator loss pauses the active space; it never silently continues on CPU. CPU is a valid
   separate corpus, not a fallback inside an accelerated one.
8. No StrictMode screen flash; keep disk/WorkManager work off the main thread.
9. Central `LumaScaffold`/`LumaRootScaffold`: bars and content are siblings, not magic padding.
10. Coverage counts real results only; skipped work is separate and requeued when its model arrives.
11. Forward `AppVisible` and `ScreenOn` to the runtime. Without them `mode=Still` caps C3 at 30 ms and
    background analysis silently does nothing.
12. Background/ScreenOff C3 bulk uses a 15 s quantum cap; interactive C1/C2 keep the 250 ms cap. A
    cold first sample must not veto the rest of the index.
13. Background indexing posts a normal ongoing notification only while the app is not visible, and
    never if the user declined notification permission. `IndexingForegroundService` (started from
    `MainActivity.onPause`, stopped on `onResume`/completion) keeps the app UID out of the
    cached-process freezer; without it Android freezes the bound `:ml` process mid-invoke
    (`cch-empty`, 0 % CPU). Do not "simplify" it back to a plain notification. Do not mark the
    charging work expedited: WorkManager throws for any constraint other than network/storage.
14. Face identity floats cross the process boundary as float32 **little-endian**; read them with an
    explicit `ByteOrder.LITTLE_ENDIAN`. The default big-endian read silently made every identity
    near-orthogonal.
15. Cluster a whole delivered face batch against bounded seeds; per-photo clustering creates one
    cluster per face. Preserve runtime-supplied cluster keys and honor must/cannot-link constraints.
16. `refreshModels()` must reconcile missing dependent rows even when the node set did not change
    (purge, restore, model-version change), and the DAG must rebuild when a pack arrives or leaves.
17. Never record a skip as a result. Coverage, search and People read committed rows only.
18. Never end a bulk window on a cold `Idle`/`Complete`. Require `bulkRemaining == 0` after the
    grace; exhausting the window with work left returns `retry`.
19. Arm WorkManager before any whole-library plan over binder, and bound the plan (60 s). A slow or
    frozen `:ml` must not prevent scheduling.
20. Do not poll the runtime once a second while the app is cached. Back off and let the durable
    ledger catch up on return; Android kills for "excessive binder traffic during cached".
21. Treat a duplicate-merge plan as a snapshot: sequential planning, a stale-target guard, and one
    serialized ingest. A person can disappear between planning and the transaction.
22. Face preprocessing is RGB (`faces.yunet-buffalo_s@2023mar-rgb`). Never mix identities across
    preprocessing versions; a version bump is a re-embed, not a silent relabel.
23. Accelerator adoption is persisted qualification, not a per-session CPU comparison; the gate is
    retrieval agreement with distractors and a negative control, not cosine. Never mix a CPU and a
    GPU corpus, and never flip a backend on hope. See
    [02-config](docs/research/embedding-acceleration/02-config.md) and
    [04-failures](docs/research/embedding-acceleration/04-failures.md).
24. Thumbnails keep the **source aspect** (short side = cell, bounded total area at 4× the square
    cell, `ThumbnailFrame.MAX_AREA_RATIO`); the grid centre-crops that frame at the cell, and the
    viewer draws the whole frame contain-fitted at the photo's fit rect. Never store or draw a
    square centre-crop inside the viewer's fit rect: that is the "thumbnail flashes a different
    picture" bug. Never clamp one side while pinning the other — that changes the aspect and
    squashes the frame. Disk entries carry the `_f2` tag so old squares are retired, never
    misread.
25. The viewer pager is anchored by **media id**, never by a page number. A window prepend/append
    moves the anchor's index; `ViewerPagerAnchor` re-anchors before any adoption, ignores its own
    `scrollToPage`, ignores the collector's first value, and only adopts a page the user settled
    on. Share/Edit resolve the id at click time via `rememberUpdatedState`.
26. A long press selects exactly the pressed photo. Range extension and edge auto-scroll require
    movement past touch slop (`GridDragSelect.armed`); a still finger must never grow the range.
27. Video previews are letterboxed at the clip's own aspect (`VideoPreviewMath.fitRect`); never let
    `PlayerSurface` fill a fixed-ratio box — it has no `contentScale` and stretches.
28. In selection context the grid's selection is hoisted to `:app` and marked `sticky`; Back from
    the viewer must land on a grid that is still selecting, even when the selection is empty.

## Work next, in parallel where independent

1. **Drain false completion (G7)** — use `fix/drain-completion`. Observe 20–30 minutes with the
   screen off and the gates satisfied. If windows do not reopen on their own, find the re-arm defect
   and pin it with a test; if they do, delete the row from `01-state`. Done when unattended work
   advances without reopening the app. This is the difference between "drains while watched" and
   "drains".
2. **Prove a 30-minute background run on a physical phone.** The foreground service is in place and
   `:ml` stays `prcp` while hidden; still unproven is a real away run with the screen off and the
   notification surviving. Also confirm the paced plan walk no longer trips "excessive binder
   traffic during cached".
3. **Full index and the labelled retrieval gate.** Drain the 23k corpus and record honest coverage
   from [`01-state.md`](docs/research/embedding-acceleration/01-state.md). Merge
   `acceleration-audit` only with a corpus larger than `k`, distractors and a negative control; the
   gate is retrieval agreement, not cosine, and no speedup may be claimed before it passes.
4. **The vault** — use `feature/locked-folder`. Start from the user's verb, not a module name;
   parity with the main grid (search, share, edit, delete, multi-select) is the feature, and the
   exit path is designed before the entrance.
5. **UI research** — use `explore/ui-ux`. State the lane and the VARIANCE / MOTION / DENSITY dial
   before screens; this branch exists to decide, not to restyle.
6. **Face quality.** Re-embed under the RGB producer version, recalibrate the 0.57 threshold against
   a small labelled set, then exercise naming, review, merge/split, "This is me" and revocation.
   Never auto-name.
7. **Interaction device pass.** Install the current debug APK and walk the long-press, pager anchor,
   open transition, video letterbox and selection-expand flows on real photos. An emulator run is
   not this pass.
8. **Multi-device APK.** Build and identify a current artifact (ABIs, min/target SDK, signing) and
   state which AI packs run per ABI/device; four ABIs alone prove nothing.
9. **Tests/lint/benchmarks** on the frozen tree: `assembleDebug testDebugUnitTest :app:lintDebug`.
   Rerun focused suites after each slice; do not cite the four historical scheduler failures.
   Benchmark build on the Pixel for startup/scroll/decode/index numbers.
10. **UI walk on an unlocked device**: All trash → Recently Deleted → restore, Viewer open flash,
    video trim/export, Documents/Things, People states, and the notification-permission dialog.
11. Update project state, roadmap, ledger and this handoff after each verified batch.

## Device automation

Use the **debug-only** receiver (`app/src/debug/…/DebugIndexReceiver.kt`) instead of coordinate taps.
The app's own sandboxed state is the only device state ours to change — never `settings put` in any
namespace, never DND/zen, never a system toggle; the phone's behavior outside this app is the owner's
(incident record: AGENTS.md, 18 November 2026). The receiver commands:

```powershell
adb -s <serial> shell am broadcast -a app.luma.debug.FINISH_NOW -p app.luma.gallery.debug
adb -s <serial> shell am broadcast -a app.luma.debug.INDEX_STATE -p app.luma.gallery.debug
adb -s <serial> shell am broadcast -a app.luma.debug.INDEX_BACKGROUND -p app.luma.gallery.debug
adb -s <serial> shell am broadcast -a app.luma.debug.INDEX_WORKER -p app.luma.gallery.debug
adb -s <serial> shell am broadcast -a app.luma.debug.INDEX_PLAN -p app.luma.gallery.debug
adb -s <serial> shell am broadcast -a app.luma.debug.SET_AI -p app.luma.gallery.debug --ez understanding true --ez read_text true --ez faces true
adb -s <serial> shell am broadcast -a app.luma.debug.DOWNLOAD_PACK -p app.luma.gallery.debug --es pack text
adb -s <serial> shell am broadcast -a app.luma.debug.RESET_PACK -p app.luma.gallery.debug --es pack people
adb -s <serial> shell am broadcast -a app.luma.debug.SET_EMBEDDING_BACKEND -p app.luma.gallery.debug --es backend gpu
adb -s <serial> shell am broadcast -a app.luma.debug.EMBED_BAKEOFF -p app.luma.gallery.debug --ela ids 1001,1002
adb -s <serial> logcat -s LumaIndex LumaBackend
```

`INDEX_BACKGROUND` enqueues a plain one-time `IndexWorker` (the real background path); `INDEX_WORKER`
uses the expedited helper. `SET_AI` writes the three consents and enqueues a library plan; add
`--ez purge_faces true` to clear face data before a clean re-embed. `DOWNLOAD_PACK`/`RESET_PACK`
drive the real model-pack path (pack ids: `search`, `objects`, `people`, `text`, `editing`).
`SET_EMBEDDING_BACKEND` is the debug-only writer for `embedding_backend` (applies on the next engine
open; force-stop `:ml` to apply it live) and `EMBED_BAKEOFF` runs the CPU-vs-GPU parity experiment on
the given asset ids. Neither is a production path.
Background analysis only proceeds after the app is actually hidden; press HOME and wait for
`mode=Background|ScreenOff`.

It is not present in release builds. Navigation 3 restores the last overlay on cold start, so
coordinate taps are unreliable; reset to a known screen or use the debug hook.

## Rules that matter here

- One Gradle invocation at a time on this low-memory host; serialize APK work too.
- **Never modify device-global state.** The phone is the owner's daily device, not a test bench: no
  `settings put` in any namespace, no DND/zen, no notification or system toggles — reading
  (`settings get`, `dumpsys`, `pm path`) is fine, and a genuinely required device-level change is
  proposed to the owner first. Incident: 18 November 2026, `heads_up_notifications_enabled=0`
  (a key reachable essentially only via adb) silently buried every heads-up notification on the
  phone for days; restored to `1`. Full record in AGENTS.md.
- Preserve other agents'/the user's uncommitted work; do not reset, clean or bulk-stage.
- A screen, a passing unit test or a downloaded file is not a working feature. Declared, downloaded,
  verified, loaded, indexed and useful are separate states.
- Report compilation, tests, lint, device UX, inference and performance separately. CPU prove-out
  is not GPU performance evidence.
- The user wants aggressive, visible progress and an explicit foreground mode — build it, but keep
  battery/thermal honesty and never fake completion.
