# Gallery implementation roadmap

Editor priority (13 December): the initial trim and frame checks are recorded. Protect save
and recovery first, then prove accurate cuts between keyframes and qualify playback on the emulator.
Physical-device work is excluded. Ordered tasks and acceptance criteria:
[editor continuation plan](superpowers/plans/2026-12-04-editor-code-first.md). Pixel-rendering video
tools remain a separate engine deliverable; current trim/mute/rotation uses stream copy.

Current AI priority (4 December): finish qualification of the delivered search and queue recovery,
then measure full-library completion and sustained background throughput. Membership/duplicate
publication, transport recovery and transient commit retry are implemented; resident-query
admission survives short UI deadlines. Do not reopen these as unimplemented solely from the
historical milestones below. See [current queue](development/open-work.md),
[verification ledger](development/verification-ledger.md) and
[queue recovery](development/queue-recovery-2026-12-04.md). Labelled People accuracy, broader search
relevance and multi-device acceleration qualification remain separate gates.

Root keep-alive and create/collage are implemented on main; their physical acceptance sits in the
[open-work queue](development/open-work.md) rather than blocking the next code pass.

Previous priority (22 November): v11 face admission is installed. Internal-data inspection found
object detections inside coherent groups; qualified seeds/weak-candidate support now withdraw the
two reported contaminated entries from People. Other same-person splits, true weak-face coverage,
real quality assessment and labelled held-out accuracy remain unfinished. Fewer groups or exact
replay parity do not prove identity correctness. Background startup ownership is now durable, but
cached binder polling/native cutout compile failures and the128s debug plan need follow-up. See
[HANDOFF](../HANDOFF.md), [queue](development/open-work.md) and
[report](development/people-vector-refinement-2026-11-22.md). Preserve explicit corrections and
source/producer fences. Historical ordering below is superseded.

On 18 November 2026, `main` integrated the schema-10 wave and the People grouping and media
lifecycle repairs. The People quality gate is a labelled real-photo replay measuring identity
splits, false merges, unassigned faces and runtime. Follow the
[open-work queue](development/open-work.md) for device checks.

Updated 16 November 2026 after the GPU-space merge; the task queue below is still mostly the
11 November ordering and is superseded where a row says so. U35 permits dependency-aware parallel
feature work; U36 authorizes stale-log/checkpoint cleanup while preserving the original transfer ZIP.
The current decisions and numbers are in
[session-2026-11-16.md](development/session-2026-11-16.md); embedding state/config/failures are owned
by [the series](research/embedding-acceleration/README.md). Read
[state](project-state.md),[spec](spec.md),[quality](quality-standard.md),[evidence](development/verification-ledger.md),[user messages](history/chat-user-messages-2026-11-10.json).
Implement existing approved native contracts; do not reopen design discovery or replay the old agent
roster.

**Goal:** finish a useful, exceptionally smooth native gallery with truthful on-device intelligence, continuity and reversible operations.

**Architecture:** preserve feature/core boundaries, real app-owned adapters and shared runtime/coordinator ownership. Curate saved integration in dependency-aware groups. Kotlin/Compose, Metro, Room/Paging, WorkManager, LiteRT and approved pearl/Umber/lens system remain the stack/design. Reachable screens and compiling placeholders are not completion.

## Execution and global gates

Use multiple bounded feature builders in parallel where paths/contracts are disjoint. Freeze shared baseline/APIs first; assign one owner per shared navigation, ML, preferences or DI path. Current independent lanes after the freeze: BG-01 foreground service; PEOPLE-02 face quality; REL-01 packaging; QUAL-01 gates. Viewer and video-editor slices are already in the working tree and need commit/qualification rather than parallel re-implementation. Independent review/tests may run alongside disjoint preparation, with only one Gradle invocation and coherent source freeze before compilation. A builder must preserve other workers' edits and cannot claim their source.

Each task owns bounded diff and production-entry tests. Compare saved files to HEAD, record ownership and preserve unowned bytes. Write meaningful failing regression, implement, format owned paths, run focused checks, freeze, independently review, fix/retest and curate exact verified groups. Do not bulk-stage integration/formatter work. Record fresh evidence separately from reused results. Toolchain/commands:[Windows](development/windows.md). No implicit push.

Review revoked/deleted/hidden media, empty/limited access,`.nomedia`/excluded sources; cancel/consent change while suspended; process recreation/restart; return to exact query/photo/tab/selection/scroll; model/storage/network/runtime failure without invented success. All browsing is accessible MediaStore plus granted SAF, never private-storage bypass. Every visible action acts, shows real error or explains unavailable. Both themes, large text/accessibility, insets, reduced motion, orientation/restoration apply. Progress updates only its leaf,<=4Hz text; no main-thread I/O/inference, unbounded lists or hot-path allocations. Apply native Android design/taste skills to actual app work, not HTML prototype deliverables.

## Dependency-aware task queue

Stable task IDs define reviewable work, not a requirement to serialize unrelated lanes. Dependencies are actual blockers. Full application qualification follows bounded gates. Each task ends with focused tests, affected compilation and independent source/spec review; broaden integration/lint on coherent batches.

### Delivered since the 11 November pass (committed)

These slices were committed through `faad4c6` and the 12–13 November interaction pass; the
background freeze fix and the GPU-space merge followed on `main`. The evidence limits in the table
are the original ones. For current state, read [project state](project-state.md) and the
[16 November session](development/session-2026-11-16.md), not this table.

| Slice | What exists | Evidence / limit |
|---|---|---|
| All trash + Undo + Recently Deleted | Confirmation, `TrashRepository`, exact-token Undo, Recently Deleted entry | `AllScreenTest`, `AllTrashControllerTest`, `SelectionStateTest`; no device restore/delete-forever pass |
| Viewer open-flash fix | True centre-crop placeholder (`ThumbPlacement`), no fabricated bands | `ThumbPlacementTest`; no 120 Hz recording |
| Video editor | Trim in/out, mute, measured moment suggestion, stream-copy export, route + Viewer entry | `VideoEditStateTest`, `VideoTimelineMathTest`, `VideoMomentMathTest`, `VideoExportMathTest`, `VideoEditorViewModelTest`; no device trim/export |
| Documents classifier v4 | 2 positives, 3 specific negatives, 0.05 margin, ≥2 % face veto | `DocumentScoringTest`; device DB is v3, so no `media_documents` evidence |
| People duplicate-merge crash | Sequential plan, stale-target guard, serialized ingest, bridge isolation | `DuplicatePersonMergerTest`; no device tap after the fix |
| GPU embedding space | Roles as intent, space journal + v8 migration, per-space indexes, persisted qualification, preemption | Device drain + query preemption on Pixel 9; full-corpus retrieval gate open. See [01-state](research/embedding-acceleration/01-state.md) |
| Background indexing robustness | No exit on cold `Idle`, WorkManager armed before plan, bulk-stream failure guard + `MlLog`, background lane/batch relax, binder backoff | `IndexWindowSettleTest`, `GovernorTest`; 30-minute away run still unproven |

### Ordered next work (by actual impact)

1. **G7 — drain false completion / re-arm.** `fix/drain-completion` is reserved. Prove an unattended
   window reopens after 20–30 minutes with the screen off, or fix it with a test.
2. **AI-03/FULL — drain the 23k corpus and prove a 30-minute background run.** The foreground
   service fixes the freezer; coverage and the away run are still unproven.
3. **ACC-01 — labelled retrieval gate.** Merge `acceleration-audit` only with a corpus larger than
   `k`, distractors and a negative control. Cosine is not the gate.
4. **PEOPLE-02 face quality.** Re-embed under the RGB producer version and recalibrate the threshold
   on a labelled set, then verify naming/merge/split/revocation.
5. **VAULT-01 and UI research.** The reserved `feature/locked-folder` and `explore/ui-ux` branches
   have no commits yet; start from the Gallery taste skill's lane and dial.
6. **REL-01 packaging and QUAL-01 gates.** Current signed multi-device APK, lint, benchmarks.

### INT-01 — Protect and reconcile saved integration (shared prerequisite)

**Status 11 Nov: done.** The saved tree was protected, compiled and curated into dependency-ordered
commits (`0933246`, `05d6755`, `5560e37`, `f5a760e`, `1a1d500`); at that point the tree was clean at
`1a1d500` plus the session set. It has since advanced to `HEAD 2e02172` plus the uncommitted later
set. Evidence: `:app:compileDebugKotlin` green; baseline unit run 670 tests /
1 failure / 1 skip (People Undo, fixed in `beab4ed`; People screenshot suite hangs in this
environment). The original patch/untracked copies are under `validation/wip-baseline-2026-11-10/`.

Depends: implementation resumption. Own dependency inventory/scoped patches and explicitly assigned integration source groups. `app/.../navigation/LumaNavDisplay.kt` is shared: one declared owner. Consume `HEAD 2e02172` plus the uncommitted working tree (~80 paths at the start of this pass). Produce a portable baseline including needed picker/Explore/root host, ML vector/lifecycle and AI/preference/startup/test-resource prerequisites without folding unrelated work into Settings.

- [ ] Inventory missing-HEAD APIs/files; separate behavior/formatting; retain before/final hashes. Identify APIs immediately usable in saved tree versus prerequisites requiring curation for a portable commit.
- [ ] Reconcile cohesive groups with targeted tests/affected compile; review tested Settings host callbacks against baseline and run production-host navigation/component/continuity regressions plus app compile.
- [ ] Done when curated groups have exact dependency boundary/diff/evidence, no absent-HEAD prerequisites; remaining work explicitly parked. Never assume isolated HEAD equals saved integration or redo closed fixes.

### AI-01 — Real Settings AI adapter (delivered)

**Status 11 Nov: done (bounded).** `SettingsEnvironmentFactory` is injected; `:app` contributes
`AppSettingsEnvironmentFactory` with real Visual coverage, verified disk, unique WorkManager state,
Ml residency and the durable coordinator. Enable/mobile await acknowledgement; Finish now checks
consent/connection/charger; fake people/models removed. Device-verified readiness copy. Other
Settings domains remain fake. Commit `48349ce`; focused tests 0 failures.

Depends: relevant INT-01 API/dependency freeze. Consumes existing coordinator, authoritative read, WorkInfo, pack snapshot, shared ML state, Visual coverage. Own feature Settings factory/controller/copy/AI leaves and new app/settings backend/tests; prior coordinator/download files outside ownership. Complete [portable task brief](development/handoffs/settings-ai-adapter.md).

- [ ] RED: enabled+0/0+missing model cannot claim ready. Inject environment factory through real SettingsViewModel and app Metro binding.
- [ ] Map real worker/disk/runtime/Visual facts; enable/mobile/retry await acknowledgement and show errors; remove synthetic readiness/counts. No 400MB test download or Settings model warming.
- [ ] Done when deterministic matrix and production-factory wiring pass, app/Settings compile and review pass, all existing status leaves agree. Other fake domains remain explicit; not all Settings or inference completion.

### AI-02 — Viewer Understand whole image

**Status 11 Nov: wired and compiling; device action not yet exercised end-to-end.** `MlGateway`
gains `understandImage`/`observeImageIndexed`; Viewer queues one Visual viewport item, shows
queued/working/done/failed, and routes consent/model gaps to Settings over the Viewer entry. Commit
`9c92389`; full `core:data` and `feature:viewer` suites 0 failures. Remaining: confirm a real
inference result from the action and the exact-photo return on device.

Depends: integrated shared setup/runtime image-task contract; coordinate AI-01 ownership. People identity not a prerequisite. Own Viewer command/ViewModel, app setup-return routing and necessary whole-image adapter seam.

- [ ] RED: action invokes whole-image at interactive priority under understanding consent independently of faces; missing pack routes correct setup and returns exact photo; cancel/revoke stops work.
- [ ] Persist/index successful evidence and expose pending/failed/completed outcome; replace face-only routing.
- [ ] Done when production Viewer/consent/cancel/error/return/persistence tests and affected integration pass. Dispatch Boolean/snackbar is not inference completion.

### AI-03 — Real pinned download/load/retrieval qualification

**Status 16 Nov: retrieval is real on a partial index; the full corpus and labelled gate remain.**
All packs verified on device. The 11 November snapshot: 1,831 visual vectors; 1,099 object rows over
**685 distinct photos** (726 is `detect.obj` done); 49 OCR text rows (110 `ocr.latin` pages); 212
faces and 10 people. Objects return real labels with Thing evidence, Documents has a real has-text
scope, and People groups across photos. The 12 November foreground service removed the `:ml` freeze,
and the 16 November drain ran on GPU with query preemption. Remaining: full 23k index, labelled
retrieval/identity quality, the 30-minute away run, in-app progress, device matrix and performance.
Numbers are partial; do not claim full-library qualification.

Depends: AI-01 and integrated runtime/vector pipeline; AI-02 supplies per-image entry; BG-01 unblocks
background drain. Own qualification fixtures/reports and separately declared bounded
pack/runtime/catalog/search fixes.

- [ ] Preserve [exact pin](development/handoffs/settings-ai-adapter.md); exercise consent→durable queue→network/progress/retry→verified disk→cold load→image embedding→catalog publication→text/image retrieval on supported device.
- [ ] Check low storage, offline/metered, restart/revocation, corrupt partial, model identity/revision and representative good/failed queries; UI responds while bulk work yields.
- [ ] Done with actual artifact/device/OS/build, result evidence, latency/memory/failure limits. Four-ABI package insufficient; unsupported runtime stays unavailable. No fake published YOLO/research reset.

### BG-01 — Foreground service for a bulk window (delivered 12 November; away run open)

**Status 12 Nov: fixed; the 30-minute proof is still open.** Android froze the separate `:ml`
process while the app was cached: with an embedding in flight, `dumpsys activity processes` showed
`isFrozen=true`, 0 % CPU and all threads asleep; the invoke completed only when Gallery returned to
the foreground. `IndexingForegroundService` (type `dataSync`, started from `MainActivity.onPause`,
stopped on resume/completion) now keeps the UID perceptible; on device `:ml` stayed `prcp` and
`EmbedImage invoke` continued while Gallery was hidden. It is not a `setForeground` promotion and is
not expedited.

Depends: none. Own `IndexWork`/service/notification and the manifest FGS type.

- [x] Promote the quiet progress notification to a real foreground service for the duration of a
      bulk window; start only while hidden, never at first launch, and keep the honest
      stop/complete/timeout paths.
- [x] Prove on device that `:ml` stays unfrozen and committed counts advance while Gallery is hidden.
- [ ] Prove a 30+ minute screen-off, swiped-away run with a recorded `dumpsys` process state and
      count delta. This is the only remaining acceptance line.
- [x] Reconcile the product wording: the `AGENTS.md` invariant now describes the window-scoped
      service instead of claiming indexing never starts one.

### GPU-01 — Accelerated embedding and the retrieval gate

**Status 16 Nov: implemented, merged and running; the labelled retrieval gate is open.** The merged
runtime opens the accelerated engines with the config in
[02-config](research/embedding-acceleration/02-config.md), persists qualification, and serves a
query on the corpus producer's engine at an item boundary. Pixel 9 evidence: 32–50 images/min,
0.3–1.0 s query during the drain with `unavailable=null`. No speedup claim beyond the measured drain.

Depends: none for the drain. Own the backend slot, qualification and the experiment record.

- [x] Merge the GPU space and reconcile the roles, journal, v8 migration and preemption.
- [x] Run a real drain and a query during it; record the process shape and the row delta.
- [ ] Merge the labelled harness from `acceleration-audit` and gate on retrieval agreement with a
      corpus larger than `k`, distractors and a negative control. Cosine is not the gate; see
      [04-failures](research/embedding-acceleration/04-failures.md).
- [ ] Record the 20-asset p50/p95 and PSS at a named thermal state; a debug bake-off is not a
      deployed percentile.
- [ ] Done only when the labelled gate passes and the number is reproducible. Mixing spaces remains
      forbidden.

### DOC-01 — Documents v4 device qualification

**Status 11 Nov: classifier v4 in the working tree; tests only.** Two positives, three specific
negatives, 0.05 margin and a ≥2 % face veto replace the v3 probes. The pulled device DB is schema v3
and has no `media_documents` table.

Depends: AI-03 partial index and a v4 build. Own `DocumentClassifier`/`DocumentScoring` and the
device evidence.

- [ ] Install the v4 build, verify the schema migration, and confirm a paper page is a document while
      a screenshot, a portrait and a landscape are not.
- [ ] Done with a pulled `media_documents` table and a real Documents query; unit tests alone do not
      qualify the classifier.

### PEOPLE-02 — Face quality after the RGB correction

**Status 11 Nov: preprocessing corrected; quality unmeasured.** `ImagePrep.alignedFace` now feeds
RGB, and the producer identity is `faces.yunet-buffalo_s@2023mar-rgb`, so existing identities are
invalidated and must re-embed. The 0.57 clustering threshold was chosen on the old BGR distribution.
Detection geometry is still square-stretched 640 against YuNet's design envelope.

Depends: AI-03 re-embed under the new producer version. Own `ImagePrep`, clustering thresholds and
the labelled evaluation; coordinate with PEOPLE-01.

- [ ] Re-embed, then measure same-identity p5 vs different-identity p95 on a labelled set; recalibrate
      0.57/0.04/0.06 and record the numbers.
- [ ] Compare 640 square-stretch against aspect-preserved/tiled YuNet on group photos (recall at
      IoU ≥ 0.5, FP/image, p95).
- [ ] Done when a named person survives restart/re-index and merge/split/review behave; never
      auto-name. Detection is not identity.

### POLISH-01 — Central screen insets and chrome

**Status 11 Nov: mechanism done; adoption ongoing.** `LumaScaffold`/`LumaChildScaffold` and
`LumaRootScaffold` own bar/content/dock/inset geometry; Settings child pages, Wardrobe, All and
Folders migrated. Remaining: migrate the remaining root/child screens (Explore/Search, People
detail, onboarding) and remove any residual magic padding; verify cutouts, gesture nav, landscape
and large text.

### POLISH-02 — Natural navigation transitions

**Status 11 Nov: implemented, device felt pending.** `NavDisplay` now has explicit push/back
slide+parallax, `sizeTransform = null`, RTL mirroring and a reduced-motion cross-fade; the
centre-shrink default is gone. Unit tests cover the contract. Verify on device with system and
predictive Back, then tune the 300 ms glide/25 % parallax if needed.

### POLISH-03 — Visible indexing progress (notification + in-app)

**Status 12 Nov: background notification built, device-observed and FGS-backed; in-app leaf bar
pending.** The `IndexWorker` posts a low-importance, determinate `understanding` notification while
the app is not visible, removes it on return/pause/end, and `IndexingForegroundService` keeps `:ml`
unfrozen. Permission is asked in context on enabling understanding or Finish now. Device evidence:
`829 of 13,779 · Continues while you're away.` with `android.progress=829/13779` on the Pixel 11 Pro;
on the Pixel 9 the notification re-posts after open→close and its count rises. Remaining: the
leaf-only in-app progress bar (≤4 Hz) on All/Settings with real done/total/wait reasons and no fake
completion, plus the 30-minute away proof.

### MODELS-01 — Model management and accelerator choice

**Status 16 Nov: implemented and device-verified; accelerator choice is persisted qualification.**
Every catalog pack (search, objects, people, text, editing) is a real row with
NotDownloaded/Queued/Downloading/Verifying/Downloaded/Loaded/UpdateAvailable/Failed/Unavailable,
bytes and progress, plus download, retry, cancel, remove, verify/repair, reinstall and shadow update.
All four shipped packs were downloaded and verified on the Pixel; the readiness card links to Models
on this phone. The 16 November merge replaced the CPU-default experiment with persisted
qualification and the GPU space; `litert-gpu`/Tensor dispatch delivery is no longer the blocker.
Config is in [02-config](research/embedding-acceleration/02-config.md); pins are in
[the model decision](development/model-decision-2026-11-11.md); the path is in
[gpu-embedding](development/gpu-embedding-2026-11-11.md) and gated by GPU-01.

### REL-01 — Identified multi-device APK

**Status 11 Nov: open.** No APK has been built since 26 October. That package predates the AI wave
(`e1ad1f2`, `d1bf179`, `6d1a227`, `2e02172`) and the uncommitted working tree, so it cannot be presented
as current. The 11 November work ran from debug installs on the Pixel 11 Pro and Pixel 9.

Depends: a frozen, committed source candidate (after BG-01/QUAL-01 for any AI claim). Own packaging,
signing, ABI/device matrix and the changelog.

- [ ] Build one identified artifact from a named commit; record SHA-256, size, versionCode, min/target
      SDK, signing certificate and packaged ABIs.
- [ ] State which AI packs and runtimes actually work per ABI/device; four ABIs alone prove nothing
      and 32-bit AI remains unsupported.
- [ ] Changelog names working flows against the previous identified delivery; no repackaging claim.

### SET-02 — Settings Library and About adapters

Depends: INT-01 and AI-01 factory pattern. Own app/settings library/about/facts backend and affected ports/tests; coordinate navigation host.

- [ ] Replace permission/SAF/source/trash/count and About→Diagnostics counters with real repository/navigation actions, cancel/failure and bounded facts.
- [ ] Done when production commands reach correct task and return preserving caller; rejected/revoked operations and actual Diagnostics tested. Nonmutating runtime checks; fake counters are not success.

### SET-03 — Settings privacy/storage and generation/reference

Depends: SET-02 adapter pattern; respective provider/reference backend. Own one domain-specific app adapter/feature contract/test slice at a time.

- [ ] Implement storage/privacy actions with confirmation/recovery/error tests; wire actual credentials/configuration/reference operations.
- [ ] Done per domain after real command/result/cleanup/privacy gates; keep unsupported commands pending. No destructive deletion/paid upload smoke tests.

### NAV-01 — Retained roots and Collections intent (candidate parallel lane)

**Status 11 Nov: done (bounded).** `FoldersRoute` carries a serializable `FoldersScope`; Explore's
Collections card opens the Collections scope without rewriting the physical Folders entry; root
switching reuses existing entries and avoids duplicates. Commit `7817241`; `FoldersScreenTest` and
`RootNavigationTest` green. Known limit: selecting All still retires Folders/Explore entries (their
local tab is remembered, scroll is not).

Depends: INT-01 host ownership freeze. Own root-selection/route models, Folders/Explore local-entry intent/tests. Can proceed beside AI-01 only with disjoint declared source/host ownership.

- [ ] Regress All↔Folders↔Explore with scroll/query/local tab/selection; retain deliberately owned state for currently removed roots.
- [ ] Add explicit Collections local-mode intent without resetting previous physical-folder context.
- [ ] Done when real-host repeated root/Settings/child Back and recreation/rotation gates pass, without duplicate entries or extra permanent root tab.

### NAV-02 — Viewer order and settled-photo return

Depends: NAV-01, relevant catalog/query context. Own origin/neighbors/return callbacks, Search/Person/live-collection cursor contracts, grid anchors/bounds.

- [ ] Connect current-photo/return-target callbacks; retain durable ordered Search/Person/live-collection context. Never fallback to All for unsupported origin.
- [ ] Test duplicate timestamps, deleted/inaccessible/hidden anchors, nested Viewer, swipe→Back, query changes, restore; bounded keyset queries.
- [ ] Done when grid targets actual settled photo and preserves sort/query/selection; repository/pager/host gates and runtime continuity inspected.

### VIEW-03 — Finish visible Viewer tasks

**Status 11 Nov: video-editor hand-off delivered; Compare/copies/Add-to-collection still open.**
Viewer now maps `ViewerDestination.VideoEditor` to `VideoEditorRoute` (uncommitted, untested on
device). Compare, Review copies, Add to collection and precise generated-image source-items still
fall through to `Unit` in the host.

Depends: INT-01; NAV-02 return contracts where applicable. Own bounded task slices: Add to collection(existing catalog chooser/operations), Compare, Review copies, precise generated-image source-items context. Use approved screen contracts.

- [ ] Replace each silent branch with task/outcome or truthful unavailable state; test enter/cancel/confirm/Undo/return through production intent.
- [ ] Done per task with correct scoped destination/operation/evidence; one closure never qualifies all Viewer. Parallelize only disjoint files after host coordination.

### VIEW-04 — Viewer open-flash fix qualification

**Status 11 Nov: fixed in the working tree; no device recording.** The placeholder now draws only the
true centre crop (`ThumbPlacement.squareIn`), so the bands outside the square stay canvas instead of
holding stretched edge pixels; the preview crossfades over it. `ThumbPlacementTest` pins the geometry.

Depends: none. Own `ViewerPhoto`/`ThumbPlacement` and the recording.

- [ ] Record the open at 120 Hz on the Pixel 9 in both themes; confirm the bands never snap and a cold
      photo holds the square.
- [ ] Done only with that recording; a passing unit test does not prove the visual defect is gone.

### EDIT-01 — Video editor device qualification

**Status 11 Nov: slice exists in the working tree; no build or device run.** Trim in/out with measured
frame snap, mute, a frame-difference "Suggest a moment" (explicitly not AI), stream-copy export with
keyframe-shift disclosure, draft restore and cleanup of stale pending rows. The route and the Viewer
entry are wired. There is no video recipe, so the primary action is Export copy and the source is
never modified.

Depends: none for the slice; a real device run. Own `feature/editor/video/`, the route and the
Viewer entry.

- [ ] Build and trim/export one MP4 and one WebM on the Pixel 9; verify the cut starts at the nearest
      sync sample, mute is honoured, cancel leaves no orphan and the original is untouched.
- [ ] Verify draft restore after process death and that an interrupted export is never reported as
      success.
- [ ] Done when those device checks pass; JVM tests do not cover the muxer or MediaStore publish.

### PEOPLE-01 — Manual tag, identity and OCR result paths

**Status 11 Nov: both People crash classes fixed; naming and identity quality still open.** `2e02172`
fixed the person-page SQLite prepare crash; the uncommitted sequential merge plan + stale-target
guard + serialized ingest fix the chained duplicate-merge crash. Face preprocessing is now RGB with
a producer-version bump, so faces must re-embed (see PEOPLE-02). Name a face/Tag is still unreachable.

Depends: INT-01; PEOPLE-02 for qualified identity; chosen OCR integration for the OCR slice. Own tag
route/picker/correction/Undo first, then separately assigned core ML/data result contracts/tests.

- [ ] Wire Name a face/TagFace photo context/reversible correction; preserve internal Review/ChooseMe shared Undo.
- [ ] Durable bounded face/OCR streams; licensed identity-trained embeddings, alignment/quality, consent/revision checks. Semantic vectors must not assign identity.
- [ ] Done per slice after replay/rebind/revoke/reindex/correction tests and representative real-result review. Catalog clustering tests do not establish People quality/exact OCR retrieval.

### WARD-01 — Real extraction and exact outfits

Depends: real supported detector/mask/garment-vector artifacts and wearer/identity prerequisites; existing pages cannot unblock models. Own extraction/runtime→catalog first, then reference crop, then outfit/capsule persistence as separate slices.

- [ ] Evidence-backed cutouts/source identity, conservative same-item review, actual wearer attribution, bounded vectors; unpublished packs unavailable.
- [ ] Replace centre-band reference import with approved interactive crop; persist capsule packing; qualify exact outfit save/restore/review/edits.
- [ ] Done per slice with real results and cancellation/revision/process-death gates; no synthetic inventory or transient-tick persistence claims.

### GEN-01 — Optional provider generation

Depends: WARD-01 useful cutouts/reference, SET-03 provider settings. Own provider/job/input/export contracts/tests in bounded provider slices.

- [ ] User-started request, policy reject, quota/cancel/retry and output save/provenance with explicit cost/network behavior. Upload cutouts plus chosen reference only, never originals; no added visible mark/metadata.
- [ ] Done after actual outputs, failure/cleanup/privacy gates. Local generation remains experimental until qualified artifact.

### QUAL-01 — Universal runtime, whole-app and performance

**Status 11 Nov: open; the merge added focused suites but no whole-app gate.** Focused suites were
green earlier (ML model/OCR 82, `core:data` 114, `feature:search` 49, app Settings 36); the 13
November acceleration run recorded `:core:ml-scheduler:test` 70/0 and the merge reconciled the
remaining fixtures. The four `ConductorSimulationTest` failures are historical, not a current count.
No benchmark or lint run exists for the current tree.

Depends: coherent source and included feature acceptance. Own tests/benchmarks/profiles/reports; fixes go to assigned source owner.

- [ ] Required affected/full build/test/lint/format on frozen source; resolve actual failures, not old XML. Heavy telemetry 400-day soak separate.
- [ ] First-run/access/revocation, roots/children, Settings, search/model/indexing, Viewer/Editor, People/Wardrobe, opted generation across supported API/ABI/device conditions, both themes, large text/accessibility, rotation/restoration, offline/low storage.
- [ ] Physical benchmark build(primary Pixel 9/Tensor G4) for frame/jank, memory, startup/query/decode/inference, battery/storage; record OS/workload/artifact/limits. Debug screenshots prove layout/behavior only.
- [ ] Done when every release claim has evidence and unsupported combinations honest. Fresh identified-source APK/sign/alignment, changelog names working flows, not repackaging. Release license/signing explicit work.

## Future ideas versus blockers

Research includes future iOS/KMP, sparse video search/ASR, experimental local generation and alternative segmentation. Candidates, not every brainstorm promised for v0.1. The actual blockers of accepted flows are the drain re-arm and 30-minute proof, unqualified face identity after the RGB change, the labelled retrieval gate, unqualified multi-device packaging, and garment extraction/cutout; OCR and object transports now exist. Unpinned YOLO/MagicTouch entries and version drift remain cleanup, not features. Preserve brief/model/license decisions; propose spec changes only when evidence requires them.
