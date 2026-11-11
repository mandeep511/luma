# Gallery implementation roadmap

Reconciled 10 November 2026; documentation only. U35 supersedes historical one-builder instructions with dependency-aware parallel feature work after handoff. U36 additionally requests stale-log/checkpoint cleanup while preserving the original transfer ZIP. This documentation/cleanup task does not implement app features. Read [state](project-state.md),[spec](spec.md),[quality](quality-standard.md),[evidence](development/verification-ledger.md),[user messages](history/chat-user-messages-2026-11-10.json). Implement existing approved native contracts; do not reopen design discovery or replay the old agent roster.

**Goal:** finish a useful, exceptionally smooth native gallery with truthful on-device intelligence, continuity and reversible operations.

**Architecture:** preserve feature/core boundaries, real app-owned adapters and shared runtime/coordinator ownership. Curate saved integration in dependency-aware groups. Kotlin/Compose, Metro, Room/Paging, WorkManager, LiteRT and approved pearl/Umber/lens system remain the stack/design. Reachable screens and compiling placeholders are not completion.

## Execution and global gates

Use multiple bounded feature builders in parallel where paths/contracts are disjoint. Freeze shared baseline/APIs first; assign one owner per shared navigation, ML, preferences or DI path. Example initial lanes after INT-01: Settings AI adapter; Folders Collections local-mode intent/navigation; another independently bounded Viewer task only when its host/API ownership is separated. Whole-image Viewer work consumes shared setup/runtime contracts: do not blindly overlap edits to those same files with Settings. Independent review/tests may run alongside disjoint preparation, with only one Gradle invocation and coherent source freeze before compilation. A builder must preserve other workers' edits and cannot claim their source.

Each task owns bounded diff and production-entry tests. Compare saved files to HEAD, record ownership and preserve unowned bytes. Write meaningful failing regression, implement, format owned paths, run focused checks, freeze, independently review, fix/retest and curate exact verified groups. Do not bulk-stage integration/formatter work. Record fresh evidence separately from reused results. Toolchain/commands:[Windows](development/windows.md). No implicit push.

Review revoked/deleted/hidden media, empty/limited access,`.nomedia`/excluded sources; cancel/consent change while suspended; process recreation/restart; return to exact query/photo/tab/selection/scroll; model/storage/network/runtime failure without invented success. All browsing is accessible MediaStore plus granted SAF, never private-storage bypass. Every visible action acts, shows real error or explains unavailable. Both themes, large text/accessibility, insets, reduced motion, orientation/restoration apply. Progress updates only its leaf,<=4Hz text; no main-thread I/O/inference, unbounded lists or hot-path allocations. Apply native Android design/taste skills to actual app work, not HTML prototype deliverables.

## Dependency-aware task queue

Stable task IDs define reviewable work, not a requirement to serialize unrelated lanes. Dependencies are actual blockers. Full application qualification follows bounded gates. Each task ends with focused tests, affected compilation and independent source/spec review; broaden integration/lint on coherent batches.

### INT-01 — Protect and reconcile saved integration (shared prerequisite)

**Status 11 Nov: done.** The saved tree was protected, compiled and curated into dependency-ordered
commits (`0933246`, `05d6755`, `5560e37`, `f5a760e`, `1a1d500`); the tree is clean at `1a1d500`
plus the session set. Evidence: `:app:compileDebugKotlin` green; baseline unit run 670 tests /
1 failure / 1 skip (People Undo, fixed in `beab4ed`; People screenshot suite hangs in this
environment). The original patch/untracked copies are under `validation/wip-baseline-2026-11-10/`.

Depends: implementation resumption. Own dependency inventory/scoped patches and explicitly assigned integration source groups. `app/.../navigation/LumaNavDisplay.kt` is shared: one declared owner. Consume HEAD `591490c` and saved tree. Produce portable baseline including needed picker/Explore/root host, ML vector/lifecycle and AI/preference/startup/test-resource prerequisites without folding unrelated work into Settings.

- [ ] Inventory missing-HEAD APIs/files; separate behavior/formatting; retain before/final hashes. Identify APIs immediately usable in saved tree versus prerequisites requiring curation for a portable commit.
- [ ] Reconcile cohesive groups with targeted tests/affected compile; review tested Settings host callbacks against baseline and run production-host navigation/component/continuity regressions plus app compile.
- [ ] Done when curated groups have exact dependency boundary/diff/evidence, no absent-HEAD prerequisites; remaining work explicitly parked. Never assume isolated HEAD equals saved integration or redo closed fixes.

### AI-01 — Real Settings AI adapter (NEXT feature lane)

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

**Status 11 Nov: object/text/people retrieval is real on a partial index; full-library qualification
pending.** All packs verified on device. Same-session evidence: 1,831 visual vectors; 1,099 object
rows over 726 photos; 49 OCR text rows (110 `ocr.latin` pages); 212 faces and 10 people. Objects now
return real labels with Thing evidence, Documents has a real has-text scope, and People groups across
photos. Remaining: the full 13.7k index, labelled identity/relevance quality, GPU/AI Core parity and
speed, in-app progress, the full device matrix and performance. Numbers are partial; do not claim
full-library qualification.

Depends: AI-01 and integrated runtime/vector pipeline; AI-02 supplies per-image entry. Own qualification fixtures/reports and separately declared bounded pack/runtime/catalog/search fixes.

- [ ] Preserve [exact pin](development/handoffs/settings-ai-adapter.md); exercise consent→durable queue→network/progress/retry→verified disk→cold load→image embedding→catalog publication→text/image retrieval on supported device.
- [ ] Check low storage, offline/metered, restart/revocation, corrupt partial, model identity/revision and representative good/failed queries; UI responds while bulk work yields.
- [ ] Done with actual artifact/device/OS/build, result evidence, latency/memory/failure limits. Four-ABI package insufficient; unsupported runtime stays unavailable. No fake published YOLO/research reset.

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

**Status 11 Nov: background notification built and device-verified; in-app leaf bar pending.**
`IndexWorker` posts a low-importance, determinate `understanding` notification only while the app is
not visible (real counts, no FGS), and removes it on return/pause/end. Permission is asked in context
on enabling understanding or Finish now. Device evidence: `829 of 13,779 · Continues while you're
away.` with `android.progress=829/13779` while the worker committed `819..837`. Remaining: the
leaf-only in-app progress bar (≤4 Hz) on All/Settings; keep real done/total/wait reasons and no fake
completion.

### MODELS-01 — Model management and accelerator choice

**Status 11 Nov: implemented and device-verified; CPU default remains.** Every catalog pack
(search, objects, people, text, editing) is a real row with NotDownloaded/Queued/Downloading/
Verifying/Downloaded/Loaded/UpdateAvailable/Failed/Unavailable, bytes and progress, plus download,
retry, cancel, remove, verify/repair, reinstall and shadow update. All four shipped packs were
downloaded and verified on the Pixel; the readiness card links to Models on this phone. The
`EmbeddingBackendResolver` reads the `.litertlm` header and GPU/NPU support, maps lanes and retries
CPU on init/invoke failure; the pinned model declares GPU text support but real image work made no
progress on GPU, so the persisted default is CPU and Auto/GPU/NPU remain explicit experiments.
`litert-gpu` is still missing from the module. Pins are in
[the model decision](development/model-decision-2026-11-11.md); results are in
[ai-buildout-2026-11-11.md](development/ai-buildout-2026-11-11.md).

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

Depends: INT-01; NAV-02 return contracts where applicable. Own bounded task slices: Add to collection(existing catalog chooser/operations), Compare, Review copies, precise generated-image source-items context. Use approved screen contracts.

- [ ] Replace each silent branch with task/outcome or truthful unavailable state; test enter/cancel/confirm/Undo/return through production intent.
- [ ] Done per task with correct scoped destination/operation/evidence; one closure never qualifies all Viewer. Parallelize only disjoint files after host coordination.

### PEOPLE-01 — Manual tag, identity and OCR result paths

Depends: INT-01; qualified face identity artifact/transport for identity slice; chosen OCR integration for OCR slice. Own tag route/picker/correction/Undo first, then separately assigned core ML/data result contracts/tests.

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

Depends: coherent source and included feature acceptance. Own tests/benchmarks/profiles/reports; fixes go to assigned source owner.

- [ ] Required affected/full build/test/lint/format on frozen source; resolve actual failures, not old XML. Heavy telemetry 400-day soak separate.
- [ ] First-run/access/revocation, roots/children, Settings, search/model/indexing, Viewer/Editor, People/Wardrobe, opted generation across supported API/ABI/device conditions, both themes, large text/accessibility, rotation/restoration, offline/low storage.
- [ ] Physical benchmark build(primary Pixel 9/Tensor G4) for frame/jank, memory, startup/query/decode/inference, battery/storage; record OS/workload/artifact/limits. Debug screenshots prove layout/behavior only.
- [ ] Done when every release claim has evidence and unsupported combinations honest. Fresh identified-source APK/sign/alignment, changelog names working flows, not repackaging. Release license/signing explicit work.

## Future ideas versus blockers

Research includes future iOS/KMP, sparse video search/ASR, experimental local generation and alternative segmentation. Candidates, not every brainstorm promised for v0.1. Unpinned YOLO/MagicTouch, identity/OCR transport and garment extraction are actual blockers of accepted flows; optional ASR/iOS are future ideation. Preserve brief/model/license decisions; propose spec changes only when evidence requires them.
