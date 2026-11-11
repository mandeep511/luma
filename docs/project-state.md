# Gallery project state

Reconciled 10 November 2026 from saved source, Git history, all 36 exported chat user messages and archived verification reports. This is documentation reconciliation; last actual build/test work recorded here is 26 October. No application build, test, device, model or performance qualification was run on 10 November. U33 paused feature work; U34 requests documentation and U35 requests a next-agent handoff with dependency-aware parallel feature builders. U36 requests cleanup of stale logs/checkpoints while preserving the original transfer ZIP. This pass makes no feature-code changes. [User messages](history/chat-user-messages-2026-11-10.json) preserve chronological U01–U36 provenance.

## 11 November 2026 — device integration pass

Implementation resumed on a **Pixel 11 Pro (Android API 37, arm64-v8a)** with the 13,779-photo
library. Source `HEAD 9c92389` plus a large uncommitted session set; the saved integration baseline
is committed through `1a1d500` (groups `0933246`, `05d6755`, `5560e37`, `f5a760e`, `1a1d500`) and
bounded features through `48349ce` (Settings AI), `7817241` (Collections), `beab4ed` (People Undo)
and `9c92389` (Viewer understanding). Full narrative, mistakes and next steps:
[session record](development/session-2026-11-11.md).

**Verified on device:** Settings AI/readiness consumes real Visual coverage, verified disk evidence
and honest absent-pack states; Explore → Collections opens the Collections scope and Back returns;
Viewer "Understand this photo now" enqueues whole-image Visual work and routes consent/model gaps to
Settings over the Viewer entry; Coverage shows differentiated per-space states and collapses the
keyboard; the Changed-settings title no longer clips (central `LumaScaffold`); Back slides instead of
shrinking to the centre.

**Real indexing now works:** after fixing the foreground-service type, start order, DAG availability,
model-load admission, lane bans and duty budget, the pinned EmbeddingGemma pack loaded on CPU and
**42+ images were embedded (`dims=768`) and committed** in one run, continuing. This is a scoped
proof, not a full-index or search-quality claim; GPU/AI Core acceleration, the full 13.7k index,
result relevance, background notification/in-app progress, model management, full tests/lint and
benchmarks remain open.

**Background understanding and progress (late 11 November):** the runtime was never told when the
app became invisible, so `Governor` stayed in `Still` and its 30 ms cap vetoed all 45 ms C3 work;
WorkManager windows opened but did nothing. `LumaApplication` now forwards `AppVisible`/`ScreenOn`,
`IndexWorker` re-sends the real state when it changes, and background C3 windows get the 15 s bulk
cap (interactive C1/C2 stay at 250 ms). The worker posts a low-importance, determinate
`understanding` notification only while the app is not visible, removes it on return/pause/end, and
never promotes itself to an FGS. Device-verified: background `EmbedImage done 819..837`, notification
`829 of 13,779 · Continues while you're away.` with `android.progress=829/13779`. The accelerator
probe defaults to CPU because GPU text declared support but made no real progress; Auto/GPU/NPU are
opt-in. A model decision (RF-DETR Nano for objects, PP-OCRv6 Small for text, keep YuNet/ArcFace) and
the [AI build-out contract](development/ai-buildout-2026-11-11.md) are recorded for the next slices.

**AI build-out (late 11 November):** OCR, objects, People and model management are now real on
device, not contracts. All four packs (search, objects, people, text) were downloaded and verified
on the Pixel 11 Pro; RF-DETR opened with the expected split tensors and wrote object labels;
PP-OCRv6 wrote searchable text; face results flow to the catalog and cluster. Same-session catalog
evidence: **1,831 `media_vectors`; 1,099 `media_objects` rows over 726 photos; 49 `media_text` rows;
212 `faces`; 10 `persons`; 135 `face_clusters`**, with the index still partial and running. A real
bug was found and fixed: the runtime's little-endian float identities were decoded big-endian by
the catalog, which made every face near-orthogonal (max cosine 0.16); after the fix max cosine is
0.785 and the shipped clustering produced 10 unnamed people. Model management now lists every pack
with real download/cancel/remove/verify/reinstall/update and shadow promotion.

**Known truth gaps at the end of the pass:** the index is partial (about 1.8k of 13.8k visual; 726
photos with objects; 110 OCR pages; 58 face pages), so full-library search/object/text/people
quality is not qualified; People identity/naming/merge/split was not verified visually; RF-DETR and
PP-OCRv6 run on CPU with no GPU/NPU or PowerVR parity claim; the device stayed locked, so the new
Things/Documents/People screens are covered by tests and DB evidence rather than taps; the
notification permission dialog was granted via adb rather than tapped; full tests/lint and
benchmarks remain open.

## Start here

Read [original brief](brief.md) unchanged, [spec](spec.md), [craftsmanship standard](quality-standard.md), [roadmap](roadmap.md), [verification ledger](development/verification-ledger.md) and affected feature/screen contracts. Spec wins over historical proposals. Approved research/mocks are implementation inputs; do not restart discovery instead of finishing native flows. The next feature is [real Settings AI adapter](development/handoffs/settings-ai-adapter.md), after reconciling saved integration prerequisites.

Gallery is a native Kotlin/Compose gallery with Room, bounded paging/image pipelines and separately scheduled ML. Product name Gallery; internal prefix Luma; applicationId `app.luma.gallery` (debug `app.luma.gallery.debug`). It is in integration, not release readiness. Routes/model classes exist much more widely than qualified end-to-end behavior.

The original “every corner” browsing goal means all accessible MediaStore media plus user-granted SAF sources, under Android permissions. It does not authorize bypassing private app storage or platform restrictions. Empty, limited/revoked access, `.nomedia`, exclusions and unavailable/removable sources require explicit bounded behavior; preserve those cases in media/navigation tests.

## Saved source versus committed source

Pre-consolidation implementation baseline HEAD was `591490ca299af7d1f5be6432993878b56b67ab04`. A subsequent documentation-only commit does not advance application source. Run `git rev-parse HEAD` for the current checkout identity. Hundreds of saved integration/formatting changes remain outside that source baseline (approximately 509 dirty entries before documentation; counts change as docs are added). Preserve them. HEAD alone does not reproduce the latest APK or complete saved integration. Do not reset, clean, bulk-stage or treat all dirty paths as the next feature.

Recent bounded committed closures: `48fa313` fail-closed Editor redaction; `8add277` data-owned network permission; `1c2df02` picker revalidation; `6ea2c11` reference Skip persistence; `b17d102` independent understanding/People consent status; `cc49ec5` downloader/readiness recovery; `d7d5c73` reusable accessible Settings action. Earlier `9b52b32` closes telemetry quota/idle/restart and `25bc5ff` supplies cancellable picker broker baseline. These are bounded contracts, not entire-feature certifications; see ledger for counts/limits.

Settings root host/callback integration and durable Search setup are saved/historically tested but uncommitted. Missing-HEAD prerequisites include broader `LumaNavDisplay` host/picker/Explore integration, image-vector transport/publication/lifecycle changes, `SettingsStore.read`, application coordinator/startup, onboarding effects, WorkManager requests and application-convention test resources. Curate coherent dependency groups before committing the host delta. No isolated-HEAD build qualified these saved integrations.

## Status matrix

“Saved” means working-tree implementation, not automatically committed or tested. Historical checks establish their frozen scope only. All source paths below are relative to repository root; feature docs explain extension seams.

| Area | Implemented / evidence | Remaining gap or limit |
|---|---|---|
| All / grid | Native root, sort/date/selection/paging/thumbnail pipeline and picker task chrome; original grid historically verified; saved Settings header; All picker UI 3 batch cases and 4 Settings cases | Physical large-library smoothness and settled-photo tile return/continuity need qualification. Saved host not wholly in HEAD. [All](features/all.md). |
| Folders / Collections / Sources / Trash | Native root/detail/child routes and catalog operations; saved Settings entry | Root switching removes Folders entry; Explore Collections opens ordinary folder tab. Operation/recovery/runtime return flow not wholly certified. [Folders](features/folders.md). |
| Explore | Root cards reach People, Wardrobe, Collections, text Search and setup; saved header Settings access | Things/Documents/Places use display-title text query, not typed scopes/proven AI results; root retention incomplete. [Search](features/search.md). |
| Search | Native query/scopes/filters, exact/semantic repositories, image picker, empty fallback fix `0384323`; batch image-query case passed | Real downloaded model/index results and ranking quality unqualified. Result Viewer uses Single: no ordered result paging/return anchor. Region embedding unavailable. |
| Viewer | Overlay preserves origin entry; bounded All/folder/manual-collection neighbors; Editor/Person/Folder/Sources handoffs; pager fix `48204d9` | Understand now calls People face analysis. Compare/Review copies/Add to collection silently discarded in host; source-items opens generic Wardrobe. Person/Single have no neighbors; live collections and settled-photo callback/bounds incomplete. [Viewer](features/viewer.md). |
| Editor | Native recipe/crop/adjust/markup/redaction/export; safety committed `48fa313`; 143 reported tests,1 existing skip,0 failures/errors | Does not certify physical MediaStore publish/share, HDR fidelity, every original-preservation flow, Viewer return or performance. [Editor](features/editor.md). |
| People | Explore root; internal Person/Review/Choose Me stack; repositories/correction/Undo and saved catalog clustering | Standalone Review/ChooseMe route absence is not itself broken: internal pages work. Tag/Name a face unreachable. Real identity embedding/transport, durable result streams and conservative clustering quality not qualified; detection is not identity. [People](features/people.md). |
| Wardrobe | Home/Setup/Review/Item/Outfit builder/Saved outfit/Reference picker/Trip capsule routes; production catalog adapters; Skip `6ea2c11`; 37 corrected module integration cases | Real extraction/owner attribution/masks/vectors unavailable or unqualified; empty inventory is honest. Reference import is centre-band rather than interactive crop; capsule ticks transient; provider/reference Settings fake. [Wardrobe](features/wardrobe.md). |
| Settings | Six rooms/About/deep-link controller; preferences/secrets real; saved root access 12 focused cases and app compile. Reusable action only committed `d7d5c73` | `SettingsViewModel` directly constructs environment: facts and AI/library/wardrobe/privacy/about default to fakes. Ready/counts, permission/trash/storage/provider/diagnostics commands not real. NEXT production AI factory, then other domains. [Settings](features/settings.md). |
| Onboarding / privacy | Welcome/access/first-grid/awakening/privacy routes; saved application-lifetime consent/download coordinator, feedback, independent People consent:36 focused AI cases | Latest bootstrap source-reviewed/compiled, not app-start/device qualified. Full permission/revocation/restoration and motion acceptance pending. [Onboarding](features/onboarding.md). |
| AI / downloads / indexing | Separate ML process/scheduler, pack pins/manager, slots, ledger/vector publication source; `cc49ec5`27 module cases. Saved durable Search setup awaits WorkManager DB ack independently of indexing | No real pack bytes/load/inference/full index/retrieval qualified. `embedRegion` unavailable; `embedGarment` null; default OCR/face update streams empty; garment detection/local generation unsupported; YOLO/MagicTouch unpinned. [ML](features/ml.md),[packs](features/model-packs.md). |
| Media / catalog / preferences | MediaStore/SAF, queries, bounded picker validation, DataStore/registry/secrets; permission ownership committed; authoritative `SettingsStore.read` saved/regression | Revocation/deletion/hidden-source races, large migrations/operations and restoration need broader integration. Picker host parked outside broker commit; generic DataStore tests do not prove every persistence flow. [Preferences](features/preferences.md). |
| Telemetry / Diagnostics | Local-only collectors/store/UI; quota/idle/restart `9b52b32`,80 historical cases excluding heavy 400-day soak | Old hard-quota failure superseded by build 34. Heavy soak, instrumentation/device overhead pending. Diagnostics registered but fake About only increments counter. [Telemetry](features/telemetry.md). |
| Generation | Provider/policy/cancellation/job source; HTTP cleanup `24d08c7` committed | Real provider/output/failure/cost qualification pending; Settings fake; local generation unsupported. Upload cutouts plus chosen reference only, never originals; no added visible mark/metadata. [Architecture](architecture/generation-providers.md). |

Principal source anchors: `app/src/main/kotlin/app/luma/app/navigation/LumaNavDisplay.kt`; `feature/settings/src/main/kotlin/app/luma/feature/settings/{SettingsEnvironment,SettingsNavigation}.kt`; `feature/viewer/src/main/kotlin/app/luma/feature/viewer/ViewerViewModel.kt`; `core/data/src/main/kotlin/app/luma/core/data/ml/{CoreMlGateway,MlGateway}.kt`; `core/data/src/main/kotlin/app/luma/core/data/ViewerNeighborsRepository.kt`.

## Delivered artifact and readiness

Latest **Gallery-settings-ai-setup.apk**, built 26 October from HEAD plus saved integration: SHA-256 `721C8B82C1B0292EB805A516991D468ECFA530C7F82C96B78BF5A6D861A4A27A`; 351,515,037 bytes; minAPI 29(Android 10+), target 37, four ABIs. Includes root Settings access, durable Search setup, model recovery. Fresh assembly 54s; signature/alignment passed. No new install/runtime/inference/physical performance qualification. Four-ABI packaging is not ML support on all four; 32-bit AI unsupported/unqualified. Earlier artifacts have distinct evidence in [ledger](development/verification-ledger.md).

No current full-suite/lint pass, physical benchmark, complete People/Wardrobe/provider flow or all-page acceptance established. Done means the named bounded contract/evidence. [Roadmap](roadmap.md) defines dependencies. Future iOS, ASR and experimental local generation are research candidates, not automatic committed release promises.
