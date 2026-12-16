# Gallery project state

## 13 December 2026 — editor status

The committed editor supports video trim, mute, orientation and frame extraction. Looks and
adjustments are photo tools. The earlier emulator pass produced a trimmed copy and a frame
receipt. The [report audit](development/verification-ledger.md) found 231 passing editor
tests, one skipped test and 33 debug lint warnings with no errors. The
[next steps](development/open-work.md) cover recovery races, exact cuts and emulator playback.

## 5 December 2026 - December wave committed

The shared 26 November-4 December wave is committed on `main` in logical groups after the editor,
search/queue, create/collage, root-keep-alive and surface-performance work was reconciled. The
working tree is clean. This pass did not re-run Gradle or device checks; the last recorded runs and
their limits remain in the [verification ledger](development/verification-ledger.md). Physical
acceptance is still open for root-switch smoothness, create/collage export, editor video
rendering/trim journeys and the full-library AI drain; [open work](development/open-work.md) is the
live queue.

## 4 December 2026 - editor code-first candidate

Photo/video editing shipped its interaction/lifecycle candidate in that wave: compact precise trim,
edge preview/rollback, photo comparison, bounded controls, recovery ordering and saved-copy
receipts. It is **committed but not visually accepted or packaged**. The scoped unit/lint gate is
green (see [open work](development/open-work.md)); the [handoff](../HANDOFF.md) and
[continuation plan](superpowers/plans/2026-12-04-editor-code-first.md) own next steps.
The [reference study](research/editor-interactions.md) separates APK evidence, code inference,
Google's documented features and Gallery's remaining stream-copy limits.

## 4 December 2026 — AI queue recovery and search admission

The AI reliability follow-up handles source/media membership changes, orphan work, completed
duplicate delivery, result subscription reconnects and commit retries across image/OCR/object/face
queues. People counts/covers are verified on deletion and same-count visibility changes without
adding grouping scans. A phone-discovered search cancellation loop now preserves resident-query
admission and follows completion, with bounded recovery after gateway timeouts.

The queue gate passed 1,090 affected tests and lint (0 errors); the final search follow-up adds
four regressions. The Pixel 9 has the updated APK installed without data clearing. Final counts,
installed hash and smoke checks are owned by the [verification ledger](development/verification-ledger.md)
and [queue report](development/queue-recovery-2026-12-04.md). Searchable photos advanced while Gallery
was on Home with its silent persistent service. Full-library completion, sustained throughput and
labelled People/retrieval quality remain qualification work. The entries below are historical.

## 22 November 2026 — v11 face admission installed; mixed-label entries withdrawn

The owner rejected v10.1 grouping quality. Internal detector crops exposed non-faces in coherent
clusters. v11 now qualifies automatic face seeds and allows weak candidates only with independent
support; excluded/weak observations cannot prototype. Both reported contaminated entries now have
0 visible photos/no cover in the actual phone catalog.158 visible people,1,717 unresolved observations;
other duplicate identities still need quality work. No universal accuracy claim.

Installed hash starts`d9f4ee62…`, verified on-device.1,034 scoped tests passed. Headless background
publication succeeded with a durable WorkManager startup fallback after a cached-process kill.
Background debug plan128,305ms is a performance concern, not a benchmark. Native Pause preserved;
weights/schema/GPU unchanged. See [ledger](development/verification-ledger.md),
[report](development/people-vector-refinement-2026-11-22.md) and [handoff](../HANDOFF.md).
The following entries are preceding milestones, not current quality acceptance.

## 22 November 2026 — installed People v10.1, replay verified

The owner reconnected the Pixel9 and authorized install/testing. Installed v10.1 hash starts
`1ee3cc3c…`, read back on-device. Automatic generation completed; cold restart preserves all6,976
face IDs/vectors/assignments. Exact laptop parity6,010/6,010 comparable cluster keys.0 stale counts,
invalid visible covers or orphan summaries.459 unresolved faces remain; no broad accuracy claim.
A startup replay bug found in the first install was fixed: identical versioned results preserve
refined membership, actual same-count replacements invalidate grouping.1,027 tests and APK assembly
passed. Native indexing remains paused. See [ledger](development/verification-ledger.md) and
[handoff](../HANDOFF.md); the next section records the preceding offline milestone.

## 22 November 2026 — automatic People refinement from private-vector experiments

The owner clarified that manual merging was only an example: mixed groups must be dismantled and
existing vectors regrouped automatically. The owner then removed the phone for continued offline
work. Read [current handoff](../HANDOFF.md), [People feature](features/people.md), and the
[measured report](development/people-vector-refinement-2026-11-22.md).

Generation v10 removes automatic identity priors, validates weak proposals with reciprocal-neighbour
cores, uses frozen multi-photo supporters for reattachment, and preserves unresolved Review evidence.
Explicit corrections/producers remain isolated; producer keys are salted once. Names/display IDs
are continuity after solving. Startup/evidence-driven maintenance runs without opening People or
new inference. Visible counts and orphan-summary publication are synchronized transactionally.

The raw snapshot has6,976 vectors (6,010 currently eligible). Pre-manual-correction replay rebuilds
the mixed247-face example into11 multi-photo cores plus other supported associations, with160
unresolved;99/116 eligible duplicate faces join the primary automatically. Three large example
identities stay intact. This is not proof of all core identities or library-wide precision/recall.
The [ledger](development/verification-ledger.md) owns final gates/artifact identity. v10 is built for
normal Gallery; the installed-v10.1 entry above supersedes the former v8 phone state. Catalog11,
ML3, wire12 and the recognizer/embedding GPU configuration are unchanged.


## 21 November 2026 — installed queue repair; documentation pause

The owner requested handoff before credits run out. [HANDOFF](../HANDOFF.md) is the current
continuation; [audit](research/people-indexing-audit-2026-11-21.md) holds portable details.
Prior fixes are committed at `7d270db`; the commit containing this update adds Resume phase ACK,
purge marker, shared RF-DETR environment, detector-based Faces coverage, catalog/runtime membership
repair, explicit unsupported-video skips and Finish-now partial CPU wake ownership.
Catalog11, ML3, wire11. Main integration repo; preserve the other lane's launcher artwork.

**Installed and independently read back:** normal debug APK SHA256
`338d81ec6dd4f3b6f1dbc8611ba52c93e8b4f17af9eda80ef1247c3721098ea4`.
Host gates:871 tests, zero failures/errors/skips, plus assembly; Python audit test1/1.
Startup removed1894 stale/hidden runtime assets; post-repair snapshot has zero invisible/missing
assets. Failed semantic rows2154→3. Pause releases the CPU wake lease; Resume reacquires it.

**Still unresolved:** durable inference stalled in the final observed interval under severe
residency/admission churn (private~1.7–2.4GB, declared~87–235MB). Catalog imports alone advanced.
The screen woke before our end read, so uninterrupted screen-off/wall-charger operation is not
qualified. GPU Index opening was observed, sustained GPU performance/query success was not.
Full multi-mode People refinement is unimplemented. Private vector audit found a confirmed collage
split: the owner says all four portrait panels should share one People group. Do not treat the
universal same-photo veto as a valid identity constraint for composites.

## 16 November 2026 — GPU integration

`main` was `35f24f3` before this docs pass: the `gpu-index` merge (`fbf51d8`), its reconciliation
(`82e2b9d`), the post-merge docs, the taste-skill rewrite (`19d47a6`) and the model-discovery skill
(`35f24f3`). The working tree is clean apart from git-ignored `validation/` and this pass's docs.
One pinned embedding space is the runtime contract, and the GPU path has device evidence (Pixel 9:
32–50 images/min, 0.3–1.0 s query during the drain). Read
[the 16 November session](development/session-2026-11-16.md) for decisions and numbers,
[01-state](research/embedding-acceleration/01-state.md) for open gaps, and
[HANDOFF](../HANDOFF.md) for the branch layout and next work.

The sections below are the 11–13 November snapshot and are **historical**. Their HEAD, counts,
"pending" statuses and test-failure counts are not current unless the 16 November block above or the
session record repeats them.

## 11 November 2026 — device integration and AI build-out

Reconciled 11 November 2026 from saved source, Git history, device session logs and the archived
user messages; documentation-only. The work is recorded below and in the
[session record](development/session-2026-11-11.md). U33's pause is historical and U36's stale-log
cleanup stays authorized. [User messages](history/chat-user-messages-2026-11-10.json) preserve
chronological U01–U36 provenance.

### Source and working tree

`HEAD` is **`faad4c6`** (`feat: real AI robustness, gallery primitives and emulator-walk polish`),
on top of the documentation commit `3ca9de5`. The AI wave is committed in `e1ad1f2`
(runtime/models), `d1bf179` (catalog/search/UI), `6d1a227` (model management), `2e02172`
(indexing/notification/documents/people robustness) and `faad4c6`; the saved integration baseline
is committed through `1a1d500`, with feature groups `48349ce` (Settings AI), `7817241`
(Collections), `beab4ed` (People Undo) and `9c92389` (Viewer understanding). **Documents that still
say HEAD `9c92389` or `2e02172` are stale.**

`faad4c6` contains the All trash slice, the Viewer open-flash fix, the video editor, Documents
classifier v4, the ArcFace RGB change, the People merge fix, background-indexing/binder-backoff and
the foreground-service freeze fix, the GPU vision path, and the emulator-walk fixes (theme setting,
coverage copy, ghost tiles, Storage arithmetic, viewer/folders clipping), plus their feature docs
and new development reports. The working tree is clean apart from git-ignored `validation/`
evidence. Device evidence exists for the freeze fix; the remaining UI slices have emulator or unit
evidence, not an unlocked physical-device walk.

### Verified on device

Device: **Pixel 9 (API 37, arm64-v8a)**, 23,516-photo library, `app.luma.gallery.debug`. Earlier
evidence comes from a **Pixel 11 Pro (API 37)**, 13,779 photos; it disconnected during the follow-up
pass. Device evidence is not interchangeable between the two.

- Settings AI/readiness reads real Visual coverage, verified disk evidence and honest absent-pack
  states; Explore → Collections opens the Collections scope and Back returns; Viewer "Understand
  this photo now" queues whole-image Visual work and routes consent/model gaps to Settings over the
  Viewer entry (a real inference result from that action was not observed end to end); Coverage
  differentiates per-space states and collapses the keyboard; the Changed-settings title no longer
  clips; Back slides instead of shrinking to the centre.
- Background understanding: the runtime now receives `AppVisible`/`ScreenOn`, Background/ScreenOff
  C3 bulk gets the 15 s cap, and `IndexWorker` posts the low-importance determinate `understanding`
  notification while hidden. On the Pixel 9 the notification re-posts after open→close and its
  count rises (`3 of 23,516` and rising); charging is recognized and retries are linear (30 s).
- AI results are real but partial (Pixel 11 Pro snapshot): all four packs downloaded and
  `.ok`-verified; RF-DETR opened its split tensors; PP-OCRv6 produced searchable text; face
  identities cluster after the little-endian transport fix (max cosine 0.785). The first real index
  run proved the pipeline end to end (**42+ images embedded `dims=768`** on CPU, continuing).
  Catalog: **1,831 `media_vectors`; 1,099 `media_objects` rows over 685 distinct photos; 49
  `media_text`; 212 `faces`; 10 `persons`; 135 `face_clusters`**. The 726 figure in older notes is
  `detect.obj` done, not photos with objects. The accelerator default stays CPU because GPU text
  declared support but made no image progress; Auto/GPU/NPU remain opt-in.
- **The blocker:** Android freezes the separate `:ml` process while the app is cached — 0 % CPU,
  all threads asleep mid-invoke — so background indexing makes no progress however healthy
  WorkManager looks. The app was also killed for "excessive binder traffic during cached" when four
  result streams polled once a second. Binder polling now backs off; the **foreground-service fix is
  pending**.

### Implemented and unit-tested, not device-qualified (committed)

- **All trash**: multi-select delete with confirmation, `TrashRepository`, Undo, Recently Deleted
  entry and restore/delete-forever/empty states. Tests: `AllScreenTest`, `AllTrashControllerTest`,
  `SelectionStateTest`; `:feature:folders` `ChildScreensTest` for the screen itself.
- **Viewer open flash**: root cause was the placeholder stretching the outermost thumbnail strip
  into bands the thumbnail has no pixels for. It now draws only the true centre square
  (`ThumbPlacement`, `ThumbPlacementTest`). No recording exists after the fix.
- **Video editor**: trim in/out with frame snap, mute, a measured frame-difference "Suggest a
  moment", stream-copy export with keyframe-shift disclosure, draft restore, `VideoEditorRoute` and
  a `ViewerDestination.VideoEditor` entry. Tests: `VideoEditStateTest`, `VideoTimelineMathTest`,
  `VideoMomentMathTest`, `VideoExportMathTest`, `VideoEditorViewModelTest`. No build or device run.
- **Documents v4**: two sharp positive probes, three specific negatives, 0.05 margin, and a hard
  veto when a detected face covers ≥2 % of the frame. `DocumentScoringTest` covers the rules; the
  pulled device DB is schema v3 and has no `media_documents` table, so v4 is tests-only.
- **Face preprocessing**: `ImagePrep.alignedFace` now feeds RGB (publisher contract), and the
  producer identity is `faces.yunet-buffalo_s@2023mar-rgb`. Existing rows are invalidated and must
  re-embed; the 0.57 clustering threshold has not been recalibrated or measured under RGB.
- **People crash**: two classes existed. `2e02172` fixed the person-page SQLite prepare crash; the
  later duplicate-merge crash (a chained merge targeting a deleted person) is fixed only in the
  working tree — sequential plan, stale-target guard, serialized ingest, bridge isolation. No
  device tap after the second fix.
- **Background indexing**: the worker no longer ends a window on a cold `Idle`/`Complete`
  (`bulkWindowSettled` + 20 s grace, `IndexWindowSettleTest`); WorkManager is armed before the
  whole-library plan and the plan is bounded; bulk streams have a per-node failure guard and
  `MlLog` diagnostics; Governor drops lane bans, overrun suspicion and batch shrink in
  Background/ScreenOff.
- **GPU vision path**: header parsing keeps encoder and adapter sections apart, accelerated invokes
  are bounded by a watchdog with CPU fallback, and a debug bake-off measures CPU-vs-GPU parity.
  At that date the default remained CPU: **no build, no GPU run, no parity result and no speedup
  claim.** The 16 November merge supersedes this.
- **Notification/reporting split**: per-photo People copy now says "photos scanned for people"; the
  canonical Visual count ("photos understood") is reserved for Search/Settings/notification, so the
  two surfaces no longer appear to contradict each other.

### Known truth gaps

The index is partial on both devices (about 1.8k of 13.8k visual on the Pixel 11 Pro; the Pixel 9
index is freshly partial), so full-library search/object/text/people quality is unqualified. There
is no labelled relevance or identity set, no post-RGB face measurement, no GPU/NPU parity, no
unlocked physical-device walk of the new screens, no full suite/lint and no benchmark. The
notification permission dialog was granted via adb rather than tapped. At that date four
`ConductorSimulationTest` harness failures remained; the 13 November acceleration run recorded
70/0. The 12 November emulator walk
(`validation/emulator-2026-11-12/REPORT.md`) substitutes for a device walk of the UI surfaces: no
app crash or ANR across 68 screenshots, exact count reconciliation, and the defects it found are
fixed. The requirements ledger records a 52-path snapshot from its own earlier reconciliation; the
counts here are later.

## Start here

Read [original brief](brief.md) unchanged, [spec](spec.md), [craftsmanship standard](quality-standard.md), [roadmap](roadmap.md), [verification ledger](development/verification-ledger.md) and affected feature/screen contracts. Spec wins over historical proposals. Approved research/mocks are implementation inputs; do not restart discovery instead of finishing native flows. The current lanes are the bigger agent's People-convergence / cutout / GPU-share work (behind the owner's labelling session), the W-defect queue in [open work](development/open-work.md), the labelled retrieval gate (`acceleration-audit`), UI research (`explore/ui-ux`), the 30-minute away drain, and packaging/gates. The foreground service landed on 12 November ([BG-01](roadmap.md)); the Settings AI adapter and Viewer whole-image action are delivered within their bounded scope.

Gallery is a native Kotlin/Compose gallery with Room, bounded paging/image pipelines and separately scheduled ML. Product name Gallery; internal prefix Luma; applicationId `app.luma.gallery` (debug `app.luma.gallery.debug`). It is in integration, not release readiness. Routes/model classes exist much more widely than qualified end-to-end behavior.

The original “every corner” browsing goal means all accessible MediaStore media plus user-granted SAF sources, under Android permissions. It does not authorize bypassing private app storage or platform restrictions. Empty, limited/revoked access, `.nomedia`, exclusions and unavailable/removable sources require explicit bounded behavior; preserve those cases in media/navigation tests.

## Saved source versus committed source

At the 11 November snapshot, `HEAD` was `faad4c6` and the working tree was clean apart from the
git-ignored `validation/` evidence. Run `git rev-parse HEAD` for the current checkout; the 16
November block above supersedes this status. The trash slice, Viewer fix, video
editor, documents v4, ArcFace RGB bump, People merge fix, background-indexing/binder changes, the
foreground-service freeze fix, the GPU vision path and the emulator-walk fixes are all committed.
`faad4c6` has no full-suite/lint/benchmark qualification and no complete physical-device walk; do not
treat the commit as "verified" beyond what the verification ledger records.

Recent bounded committed closures: `2e02172` (indexing/notification/documents/people robustness),
`6d1a227` (model management), `d1bf179` (catalog/search/UI), `e1ad1f2` (OCR/objects/faces),
`9c92389` (Viewer understanding), `beab4ed` (People Undo), `7817241` (Collections), `48349ce`
(Settings AI). Earlier bounded commits `48fa313`, `8add277`, `1c2df02`, `6ea2c11`, `b17d102`,
`cc49ec5`, `d7d5c73`, `9b52b32` and `25bc5ff` remain valid for their frozen scope. These are
bounded contracts, not whole-feature certifications; see the ledger for counts and limits.

The previously saved Settings host, durable Search setup and ML vector lifecycle are now committed
through `1a1d500`. The uncommitted set is new work after that baseline, not a recovery copy of it.


## Status matrix

“Saved”/“uncommitted” means working-tree implementation, not automatically committed, built or
device-tested. Historical checks establish their frozen scope only. All source paths below are
relative to repository root; feature docs explain extension seams.

| Area | Implemented / evidence | Remaining gap or limit |
|---|---|---|
| All / grid | Native root, sort/date/selection/paging/thumbnail pipeline and picker task chrome; original grid historically verified; All picker UI 3 batch cases and 4 Settings cases; **committed multi-select trash with confirmation, Undo and Recently Deleted entry; a selected tile opens the viewer in selection context (`c710469`…`c268b8f`)** | Trash is tests-only (no device restore/Undo run). Physical large-library smoothness still needs qualification; the settled-photo scroll return is being wired. [All](features/all.md). |
| Folders / Collections / Sources / Trash | Native root/detail/child routes and catalog operations; Settings entry; Explore→Collections uses `FoldersScope.Collections`; Recently Deleted screen (restore, delete forever, empty, 30-day groups) lives here | Root switching still retires Folders/Explore entries (scroll not kept). Trash/restore has no unlocked device pass; operation/recovery/runtime return flow not wholly certified. [Folders](features/folders.md). |
| Explore | Root cards reach People, Wardrobe, Collections, text Search and setup; Things and Documents are real catalog spaces; Settings access | Places still falls through to a literal title query. LiveCollection has no durable Viewer neighbors. Root retention incomplete. [Search](features/search.md). |
| Search | Native query/scopes/filters, exact/semantic/object repositories, image picker, empty fallback `0384323`, per-space coverage truth; object/text/people paths produce real rows on a partial index | No labelled relevance set and no real text-query result shown on device. Documents v4 is tests-only. Result Viewer uses Single: no ordered result paging/return anchor. Region embedding unavailable. |
| Viewer | Overlay preserves origin entry; bounded All/folder/manual-collection neighbors; Editor/Person/Folder/Sources handoffs; pager fix `48204d9`; whole-image "Understand now" (`9c92389`); **committed true-centre-crop placeholder fix, whole-frame thumbnails, media-id-anchored pager and video-editor hand-off; uncommitted 27 Nov HDR display (four-state window, 1.5 s gain-map reveal, single HDR detail decode at zoom)** | The open transition has unit tests and an emulator pass, no device recording at 120 Hz. HDR is build/unit verified only: platform screenshots are SDR tone-mapped, so the Pixel HDR path, the light-viewer contrast and the 120 Hz ramp need one owner session. Compare/Review copies/Add to collection silently discarded in host; source-items opens generic Wardrobe. Person/Single have no neighbors; live collections and the settled-photo scroll return are incomplete. [Viewer](features/viewer.md). |
| Editor | Native recipe/crop/adjust/markup/redaction/export; safety committed `48fa313`; 143 reported tests,1 existing skip,0 failures/errors; **committed video trim editor with route + Viewer entry and a letterboxed preview at the clip's own aspect** | 188 tests pass after the draft-construction fix; no device trim/export, and it deliberately stream-copies (keyframe-aligned, no re-encode). Anamorphic pixel ratios are unverified. Does not certify physical MediaStore publish/share, HDR fidelity, every original-preservation flow, Viewer return or performance. [Editor](features/editor.md). |
| People | Explore root; internal Person/Review/Choose Me stack; repositories/correction/Undo; both crash classes fixed (`2e02172` SQLite prepare; chained-merge in `faad4c6`); **clean regroup without legacy seeds (`ccd2b7d`, device-qualified: 550 faces, 16 → 21 groups, multi-face combos 6 → 0, second run `changed=false`)** | Identity convergence is unlabelled and unproven (largest identity splits 126/4/3/2); the bigger agent owns the convergence design ([people-convergence](architecture/people-convergence.md)) behind the owner's labelling session. The identity threshold is still uncalibrated post-RGB; detection is not identity. [People](features/people.md). |
| Wardrobe | Home/Setup/Review/Item/Outfit builder/Saved outfit/Reference picker/Trip capsule routes; production catalog adapters; Skip `6ea2c11`; 37 corrected module integration cases | Real extraction/owner attribution/masks/vectors unavailable or unqualified; empty inventory is honest. Reference import is centre-band rather than interactive crop; capsule ticks transient; provider/reference Settings fake. [Wardrobe](features/wardrobe.md). |
| Settings | Six rooms/About/deep-link controller; preferences/secrets real; **AI/readiness uses the injected real environment factory** (`48349ce`), model management is real (`6d1a227`), root access 12 focused cases | Library/wardrobe/privacy/about facts and commands still default to fakes; provider/reference configuration fake. Ready/counts, permission/trash/storage/diagnostics commands not all real. [Settings](features/settings.md). |
| Onboarding / privacy | Welcome/access/first-grid/awakening/privacy routes; saved application-lifetime consent/download coordinator, feedback, independent People consent:36 focused AI cases | Latest bootstrap source-reviewed/compiled, not app-start/device qualified. Full permission/revocation/restoration and motion acceptance pending. [Onboarding](features/onboarding.md). |
| AI / downloads / indexing | Separate ML process/scheduler, pinned packs, model management, ledger/vector publication, space journal; four packs downloaded/verified; real partial index; binder backoff; **one pinned space on the GPU path with query preemption**; **W9 certify fix (`948de76`, lease-aware, device-proven: certified=2391, second run 0)** | **30-minute away drain and full 23k index unproven; no labelled retrieval/identity gate; no benchmark.** Background indexing now progresses while hidden (FGS fix), GPU ran at 32–50 images/min on the Pixel 9. `embedRegion` unavailable; `embedGarment` null; garment detection/local generation unsupported. [ML](features/ml.md),[packs](features/model-packs.md). |
| Media / catalog / preferences | MediaStore/SAF, queries, bounded picker validation, DataStore/registry/secrets; permission ownership committed; authoritative `SettingsStore.read` saved/regression | Revocation/deletion/hidden-source races, large migrations/operations and restoration need broader integration. Picker host parked outside broker commit; generic DataStore tests do not prove every persistence flow. [Preferences](features/preferences.md). |
| Telemetry / Diagnostics | Local-only collectors/store/UI; quota/idle/restart `9b52b32`,80 historical cases excluding heavy 400-day soak | Old hard-quota failure superseded by build 34. Heavy soak, instrumentation/device overhead pending. Diagnostics registered but fake About only increments counter. [Telemetry](features/telemetry.md). |
| Generation | Provider/policy/cancellation/job source; HTTP cleanup `24d08c7` committed | Real provider/output/failure/cost qualification pending; Settings fake; local generation unsupported. Upload cutouts plus chosen reference only, never originals; no added visible mark/metadata. [Architecture](architecture/generation-providers.md). |

Principal source anchors: `app/src/main/kotlin/app/luma/app/navigation/LumaNavDisplay.kt`; `feature/settings/src/main/kotlin/app/luma/feature/settings/{SettingsEnvironment,SettingsNavigation}.kt`; `feature/viewer/src/main/kotlin/app/luma/feature/viewer/ViewerViewModel.kt`; `core/data/src/main/kotlin/app/luma/core/data/ml/{CoreMlGateway,MlGateway}.kt`; `core/data/src/main/kotlin/app/luma/core/data/ViewerNeighborsRepository.kt`.

## Delivered artifact and readiness

Latest identified package is still **Gallery-settings-ai-setup.apk**, built 26 October from the then-HEAD plus saved integration: SHA-256 `721C8B82C1B0292EB805A516991D468ECFA530C7F82C96B78BF5A6D861A4A27A`; 351,515,037 bytes; minAPI 29(Android 10+), target 37, four ABIs. Includes root Settings access, durable Search setup, model recovery. Fresh assembly 54s; signature/alignment passed. No new install/runtime/inference/physical performance qualification. Four-ABI packaging is not ML support on all four; 32-bit AI unsupported/unqualified. Earlier artifacts have distinct evidence in [ledger](development/verification-ledger.md).

**A current debug APK exists but is not a release artifact.** `app/build/outputs/apk/debug/app-debug.apk`
was rebuilt on 12 November from the committed tree (`faad4c6` plus the interaction pass): 378,335,568
bytes, four ABIs, debug-signed. It contains the AI wave and the interaction fixes (verified by
reading the packaged string/dex content), and it is what the emulator walk installed. It is not
signed for distribution and has no physical-device qualification; the 26 October package above
remains the last identified packaged artifact. Multi-device release packaging is still open.

No current full-suite/lint pass, physical benchmark, complete People/Wardrobe/provider flow or all-page acceptance established. Done means the named bounded contract/evidence. [Roadmap](roadmap.md) defines dependencies. Future iOS, ASR and experimental local generation are research candidates, not automatic committed release promises.
