# Gallery implementation roadmap

Reconciled 11 November 2026 (later pass); documentation only. U35 permits dependency-aware parallel
feature work; U36 authorizes stale-log/checkpoint cleanup while preserving the original transfer ZIP.
This pass records what the 11 November device/build-out work delivered and reorders the remaining
work by impact. Read [state](project-state.md),[spec](spec.md),[quality](quality-standard.md),[evidence](development/verification-ledger.md),[user messages](history/chat-user-messages-2026-11-10.json).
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

### Delivered in the later 11 November pass (code and tests, uncommitted)

None of these has a full suite, lint or unlocked device run recorded. The new UI slices (trash,
Viewer, video editor) have no device run at all; the background-indexing changes were installed on
the Pixel 9 but still cannot progress while `:ml` is frozen. They are in the working tree on
`HEAD 2e02172` (~80 paths when this pass started; re-check `git status`); commit them in logical
groups before new feature work.

| Slice | What exists | Evidence / limit |
|---|---|---|
| All trash + Undo + Recently Deleted | Confirmation, `TrashRepository`, exact-token Undo, Recently Deleted entry | `AllScreenTest`, `AllTrashControllerTest`, `SelectionStateTest`; no device restore/delete-forever pass |
| Viewer open-flash fix | True centre-crop placeholder (`ThumbPlacement`), no fabricated bands | `ThumbPlacementTest`; no 120 Hz recording |
| Video editor | Trim in/out, mute, measured moment suggestion, stream-copy export, route + Viewer entry | `VideoEditStateTest`, `VideoTimelineMathTest`, `VideoMomentMathTest`, `VideoExportMathTest`, `VideoEditorViewModelTest`; no device trim/export |
| Documents classifier v4 | 2 positives, 3 specific negatives, 0.05 margin, ≥2 % face veto | `DocumentScoringTest`; device DB is v3, so no `media_documents` evidence |
| People duplicate-merge crash | Sequential plan, stale-target guard, serialized ingest, bridge isolation | `DuplicatePersonMergerTest`; no device tap after the fix |
| GPU vision path | Encoder/adapter parsed separately, watchdog + CPU fallback, debug bake-off | Code only; CPU default; no bake-off result, parity or speedup |
| Background indexing robustness | No exit on cold `Idle`, WorkManager armed before plan, bulk-stream failure guard + `MlLog`, background lane/batch relax, binder backoff | `IndexWindowSettleTest`, `GovernorTest`; device still frozen while cached |

### Ordered next work (by actual impact)

1. **BG-01 — foreground service for a bulk window.** Without it background indexing cannot progress
   while the app is cached; everything downstream of a full index waits on this.
2. **AI-03 throughput + GPU-01 parity.** Drain the index, then run the CPU-vs-GPU bake-off on 20
   frozen assets. CPU stays the default until the parity gate passes; no speedup may be claimed.
3. **PEOPLE-02 face quality.** Re-embed under `faces.yunet-buffalo_s@2023mar-rgb`, recalibrate the
   0.57 threshold on a labelled set, then verify naming/merge/split/revocation.
4. **REL-01 multi-device APK.** Build and identify a current artifact and state which AI packs run
   per ABI/device; four ABIs alone prove nothing.
5. **QUAL-01 tests/lint/benchmarks.** Freeze the tree, run the gates, record counts and limits.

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

**Status 11 Nov (later pass): retrieval is real on a partial index; full-library qualification is
blocked by the `:ml` freeze.** All packs verified on device. Same-session evidence: 1,831 visual
vectors; 1,099 object rows over **685 distinct photos** (726 is `detect.obj` done); 49 OCR text rows
(110 `ocr.latin` pages); 212 faces and 10 people. Objects return real labels with Thing evidence,
Documents has a real has-text scope, and People groups across photos. The later pass added the
settle/arm-order/bulk-guard/binder-backoff fixes, but Android still freezes `:ml` while cached, so
the index cannot drain in the background (see BG-01). Remaining: full index, labelled
identity/relevance quality, GPU parity and speed, in-app progress, device matrix and performance.
Numbers are partial; do not claim full-library qualification.

Depends: AI-01 and integrated runtime/vector pipeline; AI-02 supplies per-image entry; BG-01 unblocks
background drain. Own qualification fixtures/reports and separately declared bounded
pack/runtime/catalog/search fixes.

- [ ] Preserve [exact pin](development/handoffs/settings-ai-adapter.md); exercise consent→durable queue→network/progress/retry→verified disk→cold load→image embedding→catalog publication→text/image retrieval on supported device.
- [ ] Check low storage, offline/metered, restart/revocation, corrupt partial, model identity/revision and representative good/failed queries; UI responds while bulk work yields.
- [ ] Done with actual artifact/device/OS/build, result evidence, latency/memory/failure limits. Four-ABI package insufficient; unsupported runtime stays unavailable. No fake published YOLO/research reset.

### BG-01 — Foreground service for a bulk window (top blocker)

**Status 11 Nov: open.** Android freezes the separate `:ml` process while the app is cached: with an
embedding in flight, `dumpsys activity processes` showed `isFrozen=true`, 0 % CPU and all threads
asleep; the invoke completed only when Gallery returned to the foreground. A WorkManager job in the
app process does not unfreeze the service process. The app was separately killed for "excessive
binder traffic during cached"; polling now backs off, but the freeze remains.

Depends: none; blocks AI-03 and the requirements-ledger AI-13 full-index item. Own
`IndexWork`/service/notification and the manifest FGS type.

- [ ] Promote the existing quiet progress notification to a real foreground service for the duration
      of a bulk window; do not start it when the app is visible or when the user declined
      notifications, and keep the honest stop/complete/timeout paths.
- [ ] Prove on device with the app hidden and the screen off that `:ml` stays unfrozen and committed
      counts advance; record `dumpsys` process state and the count delta.
- [ ] Done only when a background window makes measurable progress without the app being reopened.
      The dirty tree's `setForeground` attempt is unverified and is not evidence.
- [ ] Reconcile the product wording: the current `AGENTS.md` invariant says background indexing
      "never starts a foreground service". A window-scoped FGS (quiet, no sound/heads-up, removed on
      return) supersedes that sentence; update the invariant with the owner rather than leaving code
      and contract in conflict.

### GPU-01 — Accelerated vision path and parity gate

**Status 11 Nov: implemented behind a CPU default; no measurement.** `EmbeddingBackend.kt` keeps the
5.2 MB vision encoder and the 11.8 KB CPU-pinned adapter sections apart, `Slots.kt` bounds accelerated
invokes with a watchdog (20 s first / 10 s later, 2 s grace, CPU fallback, abandoned-invoke recovery),
and `MlHost` exposes a debug-only `SET_EMBEDDING_BACKEND` writer and `EMBED_BAKEOFF`. The model
container declares `prefer_activation_type=fp16` and no encoder constraint; 224
`STABLEHLO_COMPOSITE` ops may partition the graph. `litert-gpu` is still missing from the module.

Depends: none for the bake-off, but run it while indexing is idle (it closes the resident engine).
Own `EmbeddingBackend`/`Slots`/`MlHost` and the experiment record.

- [ ] Build and run the 20-asset bake-off (JPEG/PNG/HEIC/WebP, screenshot, rotated, small, large).
- [ ] Gate: per-asset cosine ≥ 0.995, mean ≥ 0.999, none below 0.99; p50/p95, init time, PSS,
      thermal state recorded; hang/kill criteria per [gpu-embedding](development/gpu-embedding-2026-11-11.md).
- [ ] Done only with `p95(GPU)/p95(CPU)` on those assets at that thermal state. No speedup claim
      before; CPU remains the default and no vectors from two spaces are mixed.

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

**Status 11 Nov: background notification built and device-observed; in-app leaf bar pending.** The
`IndexWorker` posts a low-importance, determinate `understanding` notification while the app is not
visible, and removes it on return/pause/end. Permission is asked in context on enabling understanding
or Finish now. Device evidence: `829 of 13,779 · Continues while you're away.` with
`android.progress=829/13779` on the Pixel 11 Pro; on the Pixel 9 the notification re-posts after
open→close and its count rises. **Limit:** the notification is not an FGS, so Android still freezes
`:ml` (BG-01). Remaining: the leaf-only in-app progress bar (≤4 Hz) on All/Settings with real
done/total/wait reasons and no fake completion.

### MODELS-01 — Model management and accelerator choice

**Status 11 Nov (later pass): implemented and device-verified; CPU default remains.** Every catalog
pack (search, objects, people, text, editing) is a real row with
NotDownloaded/Queued/Downloading/Verifying/Downloaded/Loaded/UpdateAvailable/Failed/Unavailable,
bytes and progress, plus download, retry, cancel, remove, verify/repair, reinstall and shadow update.
All four shipped packs were downloaded and verified on the Pixel; the readiness card links to Models
on this phone. The later pass made the GPU vision path selectable and safe (encoder/adapter sections
parsed apart, watchdog, CPU fallback, debug bake-off) but the persisted default is still CPU: no
parity run exists and `litert-gpu` is still missing from the module. Pins are in
[the model decision](development/model-decision-2026-11-11.md); results are in
[ai-buildout-2026-11-11.md](development/ai-buildout-2026-11-11.md); the path is in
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

**Status 11 Nov: open; nothing in the uncommitted tree has been through these gates.** Focused suites
were green earlier (ML model/OCR 82, `core:data` 114, `feature:search` 49, app Settings 36), the
baseline broad run was 670 tests / 1 failure / 1 skip, and four `ConductorSimulationTest` simulation
failures remain. No benchmark or lint run exists for the current tree.

Depends: coherent source and included feature acceptance. Own tests/benchmarks/profiles/reports; fixes go to assigned source owner.

- [ ] Required affected/full build/test/lint/format on frozen source; resolve actual failures, not old XML. Heavy telemetry 400-day soak separate.
- [ ] First-run/access/revocation, roots/children, Settings, search/model/indexing, Viewer/Editor, People/Wardrobe, opted generation across supported API/ABI/device conditions, both themes, large text/accessibility, rotation/restoration, offline/low storage.
- [ ] Physical benchmark build(primary Pixel 9/Tensor G4) for frame/jank, memory, startup/query/decode/inference, battery/storage; record OS/workload/artifact/limits. Debug screenshots prove layout/behavior only.
- [ ] Done when every release claim has evidence and unsupported combinations honest. Fresh identified-source APK/sign/alignment, changelog names working flows, not repackaging. Release license/signing explicit work.

## Future ideas versus blockers

Research includes future iOS/KMP, sparse video search/ASR, experimental local generation and alternative segmentation. Candidates, not every brainstorm promised for v0.1. The actual blockers of accepted flows are the `:ml` background freeze, unqualified face identity after the RGB change, unqualified multi-device packaging, and garment extraction/cutout; OCR and object transports now exist. Unpinned YOLO/MagicTouch entries and version drift remain cleanup, not features. Preserve brief/model/license decisions; propose spec changes only when evidence requires them.
