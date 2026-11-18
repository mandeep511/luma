# Handoff for the next agent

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

## Resume here — People regrouping, 18 November 2026

The owner explicitly paused this work to preserve a handoff before usage exhaustion.
Resume implementation only when asked. Work in the main checkout
`C:/Projects/android-stuff/gallery-app/app` on `main`. The original Codex worktree
`C:/Users/klinu/.codex/worktrees/embedding-open/app` is an old detached checkout.
Do not use it as the implementation baseline.

### Owner objective and authorization

The owner wants a polished People feature that converges identity fragments and prevents
identity leaks, with correct deletion/edit/restoration behavior. They authorize discarding
experimental People grouping and repeating embedding/indexing when necessary. They asked
us to continue implementing, then explicitly requested this pause and a resumable document.
Their default integration point is main. Follow any later explicit branching instruction.

### Committed baseline and concurrent activity

The consolidated wave through `a397450` is already in main. People lifecycle fixes are
`a9b436b`, the measured audit is `35f564f`, and the main integration instruction is
`071ed1b`. At pause, HEAD is `b10038e`, after another agent committed `9fcac5d` (branching
clarification) and `b10038e` (W9 certification guard diagnosis). Preserve these commits.
The other agent's wave worktree has substantial uncommitted work, including formatting
and overlap with the People code. Do not overwrite this main implementation with that
snapshot. Review differences when integrating that agent's changes.

### What is implemented but uncommitted

All source below is present in the main working tree and belongs to this People pass.

- New `core/data/.../people/PeopleRegrouper.kt` computes clean automatic assignments from
  stored vectors without old automatic person/cluster seeds. Confirmed vector anchors and
  explicit corrections are retained. It does not establish old vector provenance.
- `CatalogPeopleRepository.rebuildAutomaticGroups()` holds the ingestion mutex, snapshots
  visible face rows, constraints and identities, computes on Default, and publishes in a
  write transaction only if that snapshot still matches. It retries conflicts three times.
  Marker `people.regroup.clean.v1=complete` is committed with the assignments. A cancelled
  computation retries from its snapshot on the next visit, rather than persisting partial
  assignments. New automatic people require three distinct photos in this rebuild.
- `observePeople()` invokes that migration on first collection. Face-learning state carries
  a `regrouping` flag. `PeopleStages` and the existing status line show “Rebuilding people
  groups”. This is a coarse state change, with no invented percentage.
- `PeopleDao` adds snapshot queries and detaches hidden/inaccessible automatic assignments
  during publication. Restoration cannot simply revive the old contaminated memberships.
  DAO-only changes do not alter the Room entity schema, which remains catalog version 10.
- `OnlineFaceClusterer.ClusterSeed` now carries optional photo ID and box metadata. Both
  adapters populate them. Occupancy includes stored seeds, extending separate-face
  exclusions beyond the current observation batch.
- Debug action `app.luma.debug.REGROUP_PEOPLE` in `DebugIndexReceiver` calls the same method
  and logs `LumaPeople: clean regroup completed changed=...`. Use an explicit receiver
  component, since no manifest intent filter was added for this action.
- Tests are new `PeopleRegrouperTest` and two new Room-backed cases in
  `PeopleClusterIngestionTest`. Existing tests continue to cover the earlier lifecycle work.
- Additional changed files are `core/model/.../People.kt`, feature People stages/root/string
  resources, `docs/features/people.md`, and `docs/development/open-work.md`.

### Fresh verification at pause

Scoped Spotless ran on owned Kotlin files, followed by one Gradle invocation with
`:core:data:testDebugUnitTest :feature:people:testDebugUnitTest :app:testDebugUnitTest
:app:assembleDebug --continue --no-daemon --max-workers=2 --console=plain`.
It completed with `BUILD SUCCESSFUL in 2m 32s`. XML reports show 367 data tests,
52 People tests, and 127 app tests, all with zero failures/errors (546 total).
The ten ingestion tests include clean-regroup idempotence/splitting and hidden restoration.
Five pure regrouping tests cover contamination splitting, same-photo exclusion, stored seed
exclusion, confirmed anchors and shuffled arrival order. `git diff --check` passed.

The built regular debug APK is `app/build/outputs/apk/debug/app-debug.apk`,
210031953 bytes at pause, SHA-256
`5e328eae5f49750bf115624ae680fb86b8a03a6d882b28b8bb0749bad1308db7`.
This rebuild APK HAS NOT BEEN INSTALLED. No phone regroup has been performed by this pass.
The last verified installed regular APK is the earlier lifecycle build from 21:20,
SHA-256 `ab9b00e2d98911e6ae25be2bd7a3cfcb42c0edee6776911a28b9b6dfa48d89ff`.
A prior isolated check package also exists, but the owner wants regular Gallery updated.
The Gradle session completed before pause. There is no pending Gradle invocation from us.
Recheck current source and artifact identity because another agent is active.

### Device evidence motivating the change

Pixel 9 serial `51031VDAQ0008S` was connected at the last check. Always pass that serial.
Temporary read-only catalog snapshots measured 10849 face vectors, 85 visible groups,
8911 Suggested assignments, 16 Confirmed, and 440 ambiguous faces. Of 1394 person/photo
combinations with multiple automatically assigned faces, 1365 contain non-overlapping
boxes. Reflections/composites are possible, so this is not a labelled false-match rate.
The largest group spans 3293 photos. All vectors have 512 bytes, none are empty, and
10570 vectors are distinct, with maximum identical-vector multiplicity four.
Snapshots were taken separately against a live DB, not as a frozen benchmark corpus.
No private names/photos/vectors were retained in repo docs.

The app's runtime preferences had no face geometry override. The current default is
Stretch, not Letterbox. The earlier claim that Letterbox was already shipped was corrected
in `docs/features/people.md`. Existing face rows do not persist producer identity, although
runtime result blobs do. Reusing the vectors now is a salvage regroup, not validated fresh
recognition or a model upgrade. Original algorithm calibration had only 21 confirmed faces
across four identities. Do not claim an exponential accuracy gain from synthetic tests.

### Resume steps

1. Read the current diff and recent commits. Preserve all other-agent changes. Source has
   passed the gates above, but has not had an independent review. Review publication,
   consent/cancellation, explicit decisions, old Undo tokens and snapshot concurrency.
2. Install the regular APK in place on the Pixel (`adb -s ... install -r ...`), launch
   `app.luma.gallery.debug/app.luma.app.MainActivity`, and verify the installed checksum.
   If source/artifact changed, build and verify it first. Use the Windows toolchain/cache
   setup documented in `docs/development/windows.md`. Only one Gradle invocation at a time.
3. With the app visible, send the explicit broadcast
   `adb -s 51031VDAQ0008S shell am broadcast -a app.luma.debug.REGROUP_PEOPLE -n app.luma.gallery.debug/app.luma.app.DebugIndexReceiver`.
   Watch `LumaPeople` for completion/error. A normal People visit runs the same migration.
   A second call should report changed=false. Do not erase app data to get a clean result.
4. Measure actual group counts and separate-box collisions again. Verify the completion
   marker, unchanged face evidence count and retained corrections. Check People UI refresh
   and deletion/edit/restoration behavior. If the rebuild is incorrect, diagnose before
   committing or claiming improvement. Do not infer quality from reduced group count.
5. Record actual device results and commit the verified owned source and docs. Main's
   latest docs still need a current summary of the regroup result and APK identity.
6. Continue with producer/revision provenance, preprocessing parity, fresh inference for
   incompatible rows, and broader full-library refinement. This initial pass still uses
   the online clusterer over the whole clean snapshot. It does not implement a separate
   graph/refinement algorithm or prove profile/aging/relative recognition quality. Obtain
   labelled evaluation evidence before tuning thresholds or changing the recognition model.
   The full requirements are in `docs/features/people.md` under the device audit section.

### Separate embedding certification issue

Another agent is diagnosing W9 in `docs/development/open-work.md`. Repeated certification
refusals (`inflight`, `busy`) have not produced a certified total. Running work alone does
not establish unique-vector growth. The owner reports vectors frozen at 2823 despite
increasing done counts. Preserve the other agent's diagnosis and coordinate its writer
quiescence fix. Avoid more blind broadcast retry loops. Certification is separate from
clean People regrouping, and has not been fixed in this uncommitted source pass.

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
