# Open work — editor updated 13 December 2026

## Editor continuation — Google Photos-informed pass

The editor unit gate is green: `:feature:editor:testDebugUnitTest` 28 suites / 232 tests / 0
failures / 1 skipped, `:core:designsystem:testDebugUnitTest` 163/0, `:app:compileDebugKotlin` green,
`:app:assembleBenchmark` green and `lintVitalBenchmark` clean. A 4 GB AVD cold-booted Google Photos
7.8; the viewer and editor were captured, and Gallery adopted the dark stage, time-on-picture,
selection-only strip header and lower Save copy. The trim/save and frame-receipt journeys were
walked on the emulator; real outputs exist at `/sdcard/Movies/luma-editor-test-trim.mp4` and a
`Pictures/Gallery` JPEG. Evidence: `.re/gallery-checks/gphotos-7.8-video-*.png`,
`gallery-video-editor-dark-stage.png`.

The [report audit](verification-ledger.md) found 33 editor debug lint warnings and one skipped
crop test. Next steps in order:

1. Cover completion during cancellation, slow draft removal and retry after storage failure.
2. Prove an accurate cut between keyframes through preview, encode and reopened playback.
   Preserve stream copy for compatible edits. Add crop and mirror once timing is reliable.
3. On the emulator, test recovery, large type, rotation and gestures. Compare available picture
   area and tool reach before changing the top bar or replacing the rail with a carousel.

Use only the emulator. Reference evidence:
[editor interactions](../research/editor-interactions.md) and
[the editor plan](../superpowers/plans/2026-12-04-editor-code-first.md).

## Current AI follow-up

The [queue recovery report](queue-recovery-2026-12-04.md) and
[verification ledger](verification-ledger.md) supersede the historical AI delivery status below.
Implemented: source/media change delivery, orphan retirement, completed duplicate publication,
image/OCR/object/face subscription reconnects and commit retries, People summary lifecycle tests,
and resident-query admission recovery. The updated APK is installed on Pixel 9.

Remaining qualification: sustained unplugged/screen-off background drain, full-library completion,
separate durable-versus-published deltas for OCR/Objects/Faces, broader search relevance, labelled
People accuracy and multi-device GPU behavior. The searchable-photo number excludes progress in
the other AI queues. Keep the pinned backend/vector-space contract; a scheduler batch is not
parallel multi-image inference. Final test/build/device results belong in the ledger.

## Surface follow-ups - 5 December 2026

The wave is committed; the following are host-verified but not physically accepted.

- **Root keep-alive.** `RootScreens` keeps All/Folders/Explore composed by visibility and
  `LumaNavDisplay` gives the layer the active index. Host tests cover composition, hidden semantics,
  layout size, navigation and dock scenes. The 5 December Pixel runs show a reproducible reduction
  in late frames (2-3 vs 3-4 per switch) but the bar is missed: one ~100-150 ms frame survives.
  Next is attribution (consented method trace or emulator-only ablation), not more layer work; see
  [the record](../architecture/root-keep-alive.md).
- **Create and collage.** The selection sheet, collection write, 2-9 photo collage (framing,
  draft restore, save receipt) and MediaStore export are on main. Device visual/export checks are
  pending; the measurement captures under `tools/measure/out/` are debug-build evidence only.
- **People page performance.** The next face page now has a full page of lead time and the grid uses
  the shared viewport prefetch; the scroll-indicator hitch fix is in. Confirm append and scrub
  smoothness on the phone.
- **Imageloading.** Draw-phase develop, viewport prefetch and the lock-free `peek` fast path are
  source-tested; frame-level timing still belongs to a benchmark-build Perfetto run.

## Historical People and indexing queue

Read [HANDOFF](../../HANDOFF.md) and the [measured vector investigation](people-vector-refinement-2026-11-22.md).
v11 is installed and published after internal crop inspection found coherent non-face detections.
The reported contaminated entries have0 photos/no cover; other duplicates/weak faces remain open.
1,034 scoped tests pass. Preserve other-lane launcher artwork; private evidence never enters Git.

## 25 November — indexing and viewer recovery

The owner reported stale indexing while away from the debugger, stalled Objects and OCR, and
broken long press on both text and subjects. Two read-only captures of installed v12 with YouTube
in front show 81 new completed image jobs (9,153 to 9,234) and seven new completed face-embedding
jobs (4,573 to 4,580). The catalog held at 8,818 image vectors and 7,938 face rows. Object detection
stayed at 5,384 completed jobs and OCR at 727. These are separate failures to track.

1. **Background publication.** On the first recovery build, searchable vectors rose from 8,818
   to 9,505 and catalog face rows from 7,938 to 8,188 while another app was in front. The follow-up
   skips no-op replay writes and removes document classification from the result-commit path.
   Measure the final catalog catch-up and repeat on a wall charger with USB disconnected.
2. **OCR and Objects inference admission.** The follow-up lets lower-priority lanes earn a short
   slice while People retains its majority window. Count durable Done deltas for both queues and
   watch for residency churn, GPU loss, and thermal deferrals. A unit-test lease alone is no proof
   of on-device throughput.
3. **Long-press text.** The viewer follows late OCR and reads the current photo on explicit
   long press if catalog geometry is absent. Check selection bounds, copy, cancellation and
   fallback on a non-text subject on the phone.
4. **Long-press subject.** Alternate point segmentation is available if the preferred slot fails
   to load. A real point mask passed. Check Copy, Save, repeat holds, and swipe-away on the phone.
5. **Photo details.** Start with the open item's file facts. Bring in camera metadata, People,
   provenance and library facts independently. Check a cold photo and a revised photo with live
   indexing active. Measure physical gesture and enrichment latency.
6. **Status and performance.** Compare durable job results with published catalog coverage and
   report named waits. Confirm hidden delivery does not issue document model probes. GPU speed
   and full-corpus quality require separate measured physical runs.

The following queue records preceding People and runtime work.

1. **P0 quality evaluation:** label actual detected boxes, including positive/negative lookalikes,
   photo events, age/pose changes and non-faces. Confirm weak cores' purity and measure fragments,
   false merges and unresolved coverage. The reported examples are not a held-out accuracy set.
2. **P0 remaining physical qualification:** installed v11 hash, generation, reported-group withdrawal, catalog counts/covers,
   mixed-example dismantling and cold-restart stability passed. Still inspect actual face crops, Review,
   correction/Undo flows, source changes and UI continuity. No broad recognition-accuracy claim.
3. **P1 lifecycle invalidation:** identical versioned replay is now idempotent; changed replacement
   evidence invalidates grouping even without growth. Extend this to same-count revision/access
   transitions without accepted deliveries. Keep replay/no-op work cheap.
4. **P1 Undo generation safety:** old correction snapshots must not restore superseded automatic
   assignments or stale media. Add decision/evidence-generation checks and concrete Undo cases.
5. **P1 scaling and quality:** exact proposal12k comparable cap, refinement8M-comparison budget;
   add bounded candidate refinement above it. Small foreign series hidden inside coherent large
   groups and detector false positives need evaluation/model or quality policy. An origin ID is
   provenance, not truth. Preserve explicit decisions; do not hard-code audit names or IDs.
6. **Separate prior work:** measured GPU memory/admission churn, actual background screen-off
   progress, cutout feel and final image-search UI qualification. The device was scan-paused in
   this audit; do not infer a new GPU stall from that. v11 changes no native accelerator selection.

The new bridge maintenance, constraint/witness repairs, review retention, name continuity after
solving, producer namespace, visible counts and orphan-summary cleanup are implemented. Their
scope is recorded in the ledger. Physical speed and universal accuracy are not host-test results.

## Runtime/performance follow-ups from the v11 quality audit

Give this bounded task to the smaller runtime agent after coordinating source ownership:

- **P0 cached process killed before vector maintenance commits.** Pixel exit-info22 November
  12:16:26 IST: main process reason9 EXCESSIVE RESOURCE USAGE, subreason7, importance400,
  description `excessive binder traffic during cached`. v11 APK had installed successfully but no
  v11 generation marker was committed. Trace hidden-state binder polling in CoreMlGateway/MlClient,
  cancel/coarsen it while cached, while retaining the new WorkManager startup fallback. That fallback now coalesces with direct
  maintenance and kept the v11 publication alive; extend durable event scheduling if required. No fake indexing notification, arbitrary
  battery setting, native Pause override or silent foreground service. Qualify home/screen-off,
  process death/retry, identical replay, and one atomic generation publication. Preserve the owner's
  native Pause and user correction/source-revision fences.
- **P1 Review batch traversal/real quality.** Unassigned ambiguity is now returned by the Review
  query. Its50-item window still means skipping a whole batch can leave later candidates unreachable
  until decisions change the window. Add cursor/session traversal with stable IDs, truthful batch vs
  total counts, source revocation, Undo and bounded prefetch. Replace confidence/placeholder flags
  with a calibrated face-presence/pose/blur assessment; high-confidence false detections remain
  possible. Do not treat group names as per-face identity labels.
- **P1 exact CPU grouping cost.** Actual background debug plan128,305ms (coarse91,760ms),
  publication~12s,4,987,544 refinement comparisons. Qualify benchmark on Pixel9 before speed claims;
  investigate native/SIMD exact scoring, safe bounds and bounded candidate indexing. Preserve exact
  ranking/competitor margins; do not trade silent false merges for approximate shortcuts. Never load
  an embedding/cutout model merely to regroup stored vectors.
- **P0 native cutout compilation exception kills :ml.** Existing crash buffer records repeated
  11:54–12:08 failures before the v11 installation: LiteRtException `Failed to compile model`,
  OrmbgMatte.open → LiteRtRunner → FileSlot.stepUp → MlRuntime residency/acquire coroutine.
  Contain per-slot compile failures, close partial native state, surface typed cutout unavailability,
  and bound retries so foreground cutout requests cannot create a crash/rebind storm. Reproduce with
  a failing backend stub plus an actual unsupported device configuration; preserve semantic-space
  fences and distinguish compile failure from thermal/admission refusal. Do not claim GPU recovery
  from host tests. The crash buffer predates the v11 installation; this lane fired no cutout probes. The trigger
  identity is not established.

The owner requested internal-data checks, not app navigation. These observations require no UI
walk. Raw exit-info/logs are private/disposable; this queue preserves the actionable mechanism.

## Historical queue context — superseded where inconsistent above

The remaining sections preserve earlier evidence and unresolved context; their HEAD, schema,
installation state, lane allocation and next-action ordering are historical, not current authority.

## The branch to build

`main` (through `d1a3fe0`, catalog schema 10, wire 10) carries the consolidated wave (`a397450`)
and the 18–19 November passes: the clean People regroup without legacy seeds (`ccd2b7d`,
device-qualified), the coverage-popup truth fix (`c6a40c2`), the W9 certify-quiesce fix (`948de76`,
device-proven: `certify certified=2391 vectorsBefore=2825 vectorsAfter=2825`, second run certified
0), and the delete-reseed healing (`74897ff`, device-proven: a face purge reconciles the ledger,
`face evidence forgotten requeued=5121`). Build and install the regular `app.luma.gallery.debug`
package from `main`.

**Always pass `-s 51031VDAQ0008S`.** An emulator is usually also attached; a bare adb command will
silently target whichever is first. The cable is suspect — the phone has dropped off USB 6+ times,
again on 19 November at ~00:22 and ~02:0x.

**The bigger agent owns People convergence, the cutout surface and cross-feature GPU sharing**
(owner-coordinated, 19 November — see the
[intent audit](user-intent-audit.md#u47)). Smaller lanes stand down while it works. That includes
the owner's faces-majority scheduling allocation
([U46](user-intent-audit.md#u46)): faces get the larger share of indexing time while their queue is
deep, embeddings never zero; the stood-down lane preserved a 70/30 restructure on
`fix/face-timeshare` (`529ea7c`, unmerged) — superseding the drain-first time-share decided here at
`b3e403a`/`df793b5`.

## People identity convergence

The structural leak classes are fixed and device-qualified (`ccd2b7d`, 18 November): one broadcast
regrouped the owner-deleted, re-grown evidence — 550 faces, 16 → 21 visible groups, largest
147 → 126, person/photo multi-face combos 6 → 0, 17 confirmed faces and 30 constraints retained,
marker `complete`, second run `changed=false`. **Identity convergence itself is unlabelled and
unproven**: the confirmed anchor of the largest identity absorbed only 4 of its photos while 126
sit in a separate unnamed group. The design is
[people-convergence.md](../architecture/people-convergence.md) with the
[in-app labelling protocol](../features/people-labelling.md); **the owner's labelling session —
confirm ~10–20 faces in the biggest group, name / This-is-me — is the pending prerequisite**, and
threshold calibration sits behind it. The measured starting state is in the
[device audit](../features/people.md#18-november-device-audit-and-required-regrouping).

## Pending device runs

### 1. Owner UI walks (the owner performs every step; agents read logs/DB/screenshots after)

1. Vault: move a photo into Locked from the grid; both surfaces refresh; move it back out; it
   returns under its own day.
2. Viewer action parity: More → Trash, Move to Locked, Move out, Delete from Locked — from both
   the grid and the viewer.
3. Long-press cutout (with the ormbg pack present): the bottom-up reveal, no warm line at
   thermal status 0.
4. The cutout gate sequence: forced `SEVERE` → the warm line; battery below the AI floor → the
   battery line; runtime contention → the busy line; each retires after 4.5 s, no spinner, no red.
5. The date instrument (25 November build): at rest the rail mark is visible and does not steal a
   photo tap; a scroll brings the rail; a slow scrub names the day, a medium one the month, a fast
   one the year; release settles only near a boundary; the floating day pill appears when the header
   leaves and opens the picker; a pinch names "N per row" and ticks once per stop. Screenshot a white
   sky, a night frame and a document, then record a 240 fps scrub.

### 2. The cutout breeze adaptation

The reference is extracted from the phone's own `SystemUIGoogle.apk` — AGSL shader sources parsed
out of `classes2.dex`: **3 shader layers over 800 ms**, sparkle peaks at 100 ms, fill at 120 ms,
ring at 160 ms, and **no exit** — growth and exit are the same tween (opacity peaks 20 % in, then
decays linearly while the radius keeps growing). Four frames + spec table:
`docs/design/cutout-breeze-reference.svg` + `.md`. **Waiting on the owner's taste pass over the
four frames** before implementing the adaptation (dwell pulse ≈100 ms feedback, a transient veil
while the matte computes, one ~360 ms orchestrated entrance, retract on failure).

### 4. Face flow and native cutout — device proof pending (`d88087f` build)

The delete-reseed healing is **device-proven** (`02:12 face evidence forgotten requeued=5121
embedRowsDeleted=10612 reason=catalog-purge`; ledger `detect.face` done → 0, queued +22k). The
owner's faces-majority allocation is implemented and installed (`d88087f`: seven-minute face
slices against a three-minute semantic floor at ≥2,000 queued rows; shallow queues keep the
45-second starvation floor; full contract in `docs/features/ml.md` §4). **Not yet proven on
device**, from the same session: with the deadlock-fix build (SHA `919b901e…`, installed 04:12),
capture a real indexing interval — `detect.face` DONE growth, `face.embed` DONE growth, faces
rows with known producer/current revision, continued `embed.image` progress — and the native
cutout probe (the empty-box EdgeTAM binding has graph/unit coverage only; a successful phone
mask is the proof). Follow `docs/development/people-cutout-handoff-2026-11-19.md` steps 2–4.
The lane-share machinery itself is already **device-proven honest**: captured on the earlier
45-second-floor build (`fix/face-timeshare` `a0e0091`) — two `drain yields lane` lines exactly
one interval apart, reasons on every park, no spin, thermal gates untouched — so the pending
capture is the face-specific yield and `face.embed` commits under the evolved majority policy.

---

## Known defects not yet fixed

| # | Defect | Evidence | Impact |
|---|---|---|---|
| W1 | **The watchdog is blind** | `index watchdog decision=idle reason=app-visible pending=-1 scheduled=1` | It cannot read the pending count, so it will not rescue a lost successor. It fails safe, but it isn't the safety net it was built to be. |
| W2 | **The phone drops off USB mid-run** | Six-plus drops across passes; again on 19 November at ~00:22 and ~02:0x | Each drop costs a full build-install cycle. Suspect the cable before the next device pass. |
| W4 | `IndexWork.shouldShow` still tests only `kind != Off` | **FIXED in the pause/removal policy** — `shouldShow` now reads `IndexNotice.visible`, the single predicate that also excludes `Complete`, `Idle`, `WaitingInUse`, `Off` and the user's own `Paused`; `IndexNoticeTest` pins the set | Device qualification pending: the pause/resume walk on the next installed build must show the quiet line removed on pause and honest on resume. |
| W5 | **Remainder: the Viewer People panel and People stage line still read the ledger** | [message-truth-sweep](message-truth-sweep.md) rows 2a/6d; the popup half is fixed (`c6a40c2`) | "N of M photos scanned for people" claims scan history as knowledge; the purge leaves the ledger's done rows. Terminal fix is the durable per-photo face-analysis marker — a contract change spanning People surfaces, now the bigger agent's lane. |
| W6 | `processing` is modelled but never published | code | The `N processing` copy exists and is tested; nothing supplies the number. Left `null` rather than faked. |
| W7 | Disconnected runtime still claims a wait reason | §Needs a contract change | "Waiting for a charger" can show while the ML link is down. Needs `RuntimeConnected` on the shared status. |
| W8 | `docs/design/memories/scope.md` has committed conflict markers | pre-existing | Cosmetic, but it is a doc that no longer parses as one. |
| W10 | **Videos and zero-dimension images burn face-detection attempts** | 754 failed rows (521 videos the decoder throws on, ~245 unreadable), each costing 3 attempts; ~1,300 more queued behind them | Needs a named skip reason — honest deferral, not failure — so the queue stops paying for work that can never succeed. |
| W11 | **The ormbg pack and a real working cutout** | **RESOLVED 19 Nov 16:53–16:55** — two native masks via `CUTOUT_PROBE`: `ready source=Point coverage=0.0016` (mediaId 9128) and `coverage=0.2105` (mediaId 23254); encoder climbed OnDisk→Mapped→Prepared→AccelResident→Hot; the empty-box EdgeTAM binding produces real masks. Remaining: the owner's warm in-app long-press feel — the 49 s / 22 s probe times include cold model loads. | Closed as a defect; the owner's UI walk is the taste check. |
| W12 | **A clone test package sits on the phone** from the earlier People lane | Synthetic data only | Removal pending the owner's go-ahead. |
| W13 | **Failure isolation implemented; source classification pending** | Committed `31685d5` (all gates green): retries model/batch/OOM aborts; bounded logs now name FileNotFoundException/DecodeException. Historical1730 includes640 videos. | Classify source existence and video admission before retry. attempts=3 does not establish GPU/deadline cause. No durable fail_reason added. |
| W14 | **Reservation/fairness fixes implemented, qualification pending** | Committed `31685d5`: accounts used + reserved bytes, bounds resident credit, includes Mapped protected holders and fair lane handover. | needMb is a delta, not total demand; need < budget alone is not contradictory. Passing simulations + real face progress; final candidate device proof remains. |
| W15 | **GPU lifecycle/fences implemented, native recovery pending** | Committed `31685d5`: retains process Environment, pauses either semantic role on loss, fences post-invoke queries, permits bounded isolated :ml restart. | No CPU-written corpus item proven; historical executing backend unprovable. Qualify eviction/reopen/recovery on the `9a7c5882`/`31685d5` build after owner installs it. Generic CPU registration alone is insufficient. |
| W16 | **People batch rebuild v7.4: installed, residuals documented** | `PeopleBatch` replaces the online+cohesion reconstruction for clean rebuilds over stored vectors: centroid ladder .74→.34 with a .38 face-link floor; absorbed-series separation; small-identity protection; unrelated-fusion split; evidenced fragment merge (2–40 faces: best ≥.72, 3 supported photos; 41–150: ≥.76 and ≥half the photos). Anchors, must/cannot-link constraints, ambiguous/stranger/not-a-face rows, same-photo singleton pairs, and <40 px crops are preserved. Marker `people.regroup.batch.v7.4`, 50-face growth re-run under 6k, 512-bit centroid prefilter at ≥.42, permissive link prefilter. Tests: `PeopleBatchTest` 9, `PeopleRegrouperTest` contract, `:core:data` 407/0. | Live 5,206-face catalog: 100 groups with ≥3 photos, **0** share-based duplicate-evidence pairs (v6: 4), 15 misplaced (v6: 16), collage 1277 one group, 665 one 18-face group. Residual: 718/599 (owner-confirmed beige-cap, .731), 689/690 (.411), 601/619 junk merged, 690+600 small fusion, 706/1468 fragments. Next: stable origin-person column (stop prior-generation stickiness), review/merge surface, labelled calibration. Do not lower thresholds without labels. |
| W17 | **Image search required a stored vector** | Implemented: `MlTask.EmbedImage` (wire12) + `CoreMlGateway.embedRegion` encode an example photo (whole image or region) with the query role when the index has not learned it; the catalog still owns ranking, visibility and scope. Coarse preview stays stored-vector-only; the final phase is bounded and returns `Preparing`/`ReferenceUnavailable` honestly. | Verify on the Pixel: "Similar to this photo" on a photo outside the 7,143 searchable, and region find-similar. Text search was healthy in the same build; no lexical regression. |
| W18 | **Interactive encode had no deadline** | Implemented: `CoreMlGateway.embedText/embedRegion` now bound `MlClient.run` at 8 s and return `RuntimeBusy` instead of awaiting admission forever (the debug probe ANR'd 60 s). | Root admission fix still needs the measured plan in `memory-admission-plan-2026-11-21.md`; this is a truthful backstop, not a throughput fix. |

(W3 — polluted drain throughput — was re-measured away by the stall fix's device proof at 36–55
images/min; W9 — the unreachable certification guard — was fixed and device-proven by
`948de76`. Both rows deleted per the queue rule.)

## Needs a contract change

**Runtime connectivity on the shared indexing status.** `RuntimeSnapshot.connected: Boolean` plus
`IndexingStatus.runtimeConnected: Boolean?` (null = no answer); false/unknown outranks phase and wait;
counts stay committed-catalog facts. Producer `MlIndexingStatusSource`; readers: Sources headline,
People stage, Settings AI copy, notification, onboarding. Wants tests per reader. Not applied because
it spans four merged surfaces. (W7.)

**Durable per-photo face-analysis marker.** The terminal fix for the W5 remainder: the Viewer can
say "this photo was checked" truthfully after any purge. A contract change spanning People
surfaces; recorded in [message-truth-sweep](message-truth-sweep.md#routed-items-with-the-exact-seam).

## Research branches (docs only)

| Branch | Contains |
|---|---|
| `explore/ui-ux` | `docs/research/competitive/gallery-patterns-2026-11-16.md` — decompiled Gallery 1.9.4 and Photos 8.0.0 strings, three patterns to steal, second-maximum refusals, three signature moments |
| `acceleration-audit` | Retrieval-agreement harness, embedding-space forensics, labelled-relevance harness, acceleration reports and patches |

On `main`: the research series at `docs/research/embedding-acceleration/`, the model surveys at
`docs/research/models/`, the cutout spec, the unlock-ripple reference, and the two skills —
`.agents/skills/gallery-taste` (v3.0) and `.agents/skills/model-discovery`.

Unmerged code lanes worth knowing about: `fix/face-timeshare` (the faces-majority 70/30
restructure, stood down), `people-grouping-wip` (the delivered grouping upgrade, preserved), and
the `memories-testdata-salvage` / `search-hybrid-salvage` provenance branches.

---

## Deliberate gaps in shipped features

1. **Locked Folder is not encrypted at rest.** App-sandboxed and excluded from backup, not
   scrambled. The spec's encrypted space is open, and the setup flow says so in plain words.
2. **Videos are not admitted** to Locked.
3. **Search inside Locked is filename-only** — no OCR, no vectors, by design.
4. **The cutout glow is off.** It enables only after the 200-photo calibration clears precision
   0.90 / recall 0.50; the audit harness (`cutout-hint-audit/`) is what makes that study possible.
5. **The vault photo stays in the vault.** The owner accepted that `IMG-20261116-WA0001.jpg` (media
   23574) remains Locked; its restore failed only because storage was at 100 %. `VAULT_RESTORE`
   exists (`docs/features/locked-folder.md` §12) if he ever changes his mind. Do not loop on it.

---

## Incident log (device)

- **2026-11-18 — heads-up notifications buried phone-wide.** `settings get global
  heads_up_notifications_enabled` returned `0` — a key not exposed anywhere in the Settings UI,
  reachable essentially only via `adb shell settings put` — which silently buried every heads-up
  notification (calls, NoBroker approvals, everything) in the shade for days. Restored to `1` and
  verified; DND was off, no OTA, no per-app demotion — the one key explains every symptom.
  Attribution: the key is adb-only-reachable and the automation window matches; no recorded command
  sets it. New rule, now in AGENTS.md, HANDOFF.md, workflow.md and the quality standard: agents may
  **read** device-global state, **never modify it**; a required device-level change is proposed to
  the owner first.

---

## Next actions, in order

1. Continue fixes on `main`, as the owner explicitly requested on 18 November. This names the
   default integration point, not a prohibition on branches: when the owner asks for a separate
   branch — exploration, a parallel lane, an isolated experiment — create it as the repo always
   has, and merge when it lands.
2. The bigger agent's lane — People convergence, cutouts, cross-feature GPU sharing — with the
   owner's labelling session as its prerequisite. Smaller lanes stand down until it reports
   ([U47](user-intent-audit.md#u47)).
3. The W-queue above, in order; the owner UI walks when he has time.
4. The 26 November-4 December wave edits are committed as of 5 December. Future shared edits
   belong to their owner; integrate them in verified groups, preserving overlaps with the People
   code.
