# Requirements ledger - 11 November 2026

> **Historical snapshot.** For current status read
> [session-2026-11-16.md](session-2026-11-16.md), [project state](../project-state.md) and
> [`01-state.md`](../research/embedding-acceleration/01-state.md). In particular, the GPU path now
> runs, the four scheduler failures were superseded (70/0 on 13 November), and the foreground service
> landed on 12 November.

Single traceability file for what the user asked for, what exists, what is proven, and what is
still missing. This is a documentation pass: no Gradle, no code changes, no device run.

**Source snapshot:** `HEAD 2e02172` plus 52 dirty paths (All trash, Viewer open fix, video editor,
IndexWork/Governor diagnostics, People duplicate-merge fix, Documents tests, docs). Docs that say
"HEAD 9c92389 plus a large uncommitted set" are stale; the AI fixes in `2e02172` are committed.
The viewer and video-editor work below is uncommitted and was still being written when this ledger
was reconciled.

**Evidence rules**

- **Built** — implementation exists and is covered by tests, a pulled device DB, `dumpsys`, or a
  recorded process run.
- **Built-unverified** — implementation exists; no device/UI run (tests or code only).
- **Partial** — some slices exist, named gaps remain.
- **Missing** — no implementation found in the current tree.

Device evidence below is the Pixel 11 Pro (API 37) snapshot in
`validation/device-2026-11-11/ai19/` (`luma-catalog.db`, `luma-ml.db`), plus later Pixel 9 session
logs. No full suite, lint, benchmark or unlocked UI walk exists. A route, screen or model slot is
not completion.

## Sources

Read for this revision:

- **OpenCode history** (`opencode.db`, read-only): 26 sessions with
  `directory LIKE '%gallery-app%'`, 2026-11-10 20:18 to 2026-11-11 18:10 IST. 60 user-role entries:
  30 human entries (27 unique product messages, plus two duplicate sends and this ledger task),
  4 agent integration notes, 25 subagent briefs and 1 handoff. The briefs and notes were mined for
  user decisions, not counted as separate human requests. Session titles read: Luma Gallery;
  Settings AI production adapter; Collections root intent + continuity; Viewer whole-image
  understanding; Centralize screen insets; Coverage truth and Search wiring; Natural navigation
  transitions; Probe and select GPU/NPU backend; Modern model and pin research; AI feature data-flow
  inventory; Real model management; OCR runtime and transport; Objects catalog and search UI;
  RF-DETR detector adapter; Catalog-side face clustering; Face result store; Research modern OCR
  and detectors; Research modern cutout models; Diagnose People tap crash; Build gallery delete and
  trash (2 sessions); Build video editor features; Fix viewer open glitch; Research modern AI models;
  Compile requirements ledger; Probe on-device acceleration. Assistant messages were skimmed only
  for recorded decisions, crash diagnosis and device facts.
- **Claude archive**: `chat-transcript.zip` plus the curated
  `docs/history/chat-user-messages-2026-11-10.json` (36 entries U01–U36: 32 human, 3 reply
  envelopes, 1 automation; 9 Oct–10 Nov 2026) and
  `docs/development/user-intent-audit.md`. The archive is user messages only; the full transcript
  is not re-quoted here.
- **Repo docs**: `docs/brief.md`, `spec.md`, `HANDOFF.md`, `project-state.md`, `roadmap.md`,
  `session-2026-11-11.md`, `verification-ledger.md`, `docs/features/*.md`, the model decision,
  review and scan, and the AI build-out contract.

Every row below was checked against these sources. Where no chat quote appears, the request comes from
the spec/feature contract and the row says so by evidence, not by a user quote.

**Not verifiable from local sources:** no ChatGPT export exists on disk. `chat-transcript.zip` is
the Claude session, not ChatGPT; `claude-memory/` holds preferences, not a transcript. Claude
messages before the curated 36-entry archive, and any ChatGPT discussion of this project, cannot be
checked here. Treat those as a verification gap, not as evidence.

## Core and UX

| ID | Request | Status | Evidence | Next concrete action |
|---|---|---|---|---|
| UX-01 | Smooth flagship gallery; features over tests; tasteful, feature-complete, bug-free, crisp | Partial | User: "goal should be to make the app tastefull, feature complete, bug free, crisp, and working perfectl" and "everything should be tastefull and polished... features connected... core ultra strong robust and flagship". Performance contracts in `AGENTS.md`, `docs/features/all.md` §5; recomposition tests pass; no benchmark, `FrameMetrics` or startup number for the current tree | Run the `benchmark` build on the Pixel; record startup, scroll jank p95 and decode time; add a Macrobenchmark for All |
| UX-02 | All / Folders / Explore plus AI Search | Partial | Roots wired in `app/src/main/kotlin/app/luma/app/navigation/LumaNavDisplay.kt`; `CatalogSearchRepository` and `MlTask.Search` real; `:feature:search` 49/0; Explore `Places` still falls through to `SearchQueryRoute(space.title)` (literal text query); no relevance evaluation | Replace the Places literal query with a place scope or an honest unavailable state; qualify 20 known queries |
| UX-03 | Both themes (pearl light, Umber night) | Built-unverified | `core/designsystem/.../theme/LumaTheme.kt` selects `PearlLight`/`PearlDark`; light/dark screenshot suites exist; no device walk in both themes | Walk All, Folders, Explore, Search, Viewer, People and Settings in both themes on the Pixel |
| UX-04 | Continuity: date, photo, selection, scroll | Partial | All saves its anchor and `LazyGridState` (`docs/features/all.md`); Folders route scope is one-shot; Viewer overlay preserves its origin; selecting All still retires Folders/Explore entries and loses their scroll (roadmap NAV-01); Search results open `ViewerOrigin.Single` | Keep root entries alive or persist their scroll; add ordered Search/Person viewer origins |
| UX-05 | Quiet background indexing with a low-importance progress notification | Partial | `MlNotifications.kt`, `IndexWork.kt`; Pixel 11 `dumpsys`: `Understanding your photos`, `829 of 13,779`, `ONGOING\|ONLY_ALERT_ONCE\|SILENT`, LOW, no FGS. But on Pixel 9 the user reported "why i'm not seeing the notification progressbar?"; the later log showed the notification at `android.progress=Integer(0)` while coverage was 0 | Reproduce on Pixel 9; post on the first away sample even before coverage arrives, then update; add a unit test for the away/visible transition |
| UX-06 | Notification opens a meaningful in-app progress page | Built-unverified | User: "the notification should open the page in gallary that has progressbar or some more sensefull tastefull place". `MlNotifications.launchIntent` adds `EXTRA_DESTINATION`; `MainActivity.kt` reads it; `LumaNavDisplay.kt` opens `SettingsRoute(highlightKey = "ai.status")`; not tapped on device | Tap the notification while hidden; verify it lands on live readiness and Back returns sensibly |
| UX-07 | Re-post progress after app close | Partial | User: "the notification goes away if i click and open the app and then close the app again". `IndexScheduler` uses unique `CHARGING`/`BATTERY` work with `KEEP` and `LINEAR, 30 s`; `IndexWorker` posts only while `away && working`; a worker that already returned success cannot re-post | Reproduce open/close; keep a one-shot worker scheduled while work remains; verify WorkManager restarts and re-posts after process death |
| UX-08 | Ask notification permission in context, never first launch | Built-unverified | `feature/settings/.../ai/NotificationPermission.kt` asks `POST_NOTIFICATIONS`; called from AI rows and Finish now; the device run granted it via `adb`, the dialog was not tapped | Tap through allow and deny; verify deny still runs work and offers the Settings action |
| UX-09 | No fake results; honest declared/downloaded/verified/loaded/indexed/useful states | Partial | Search/People/objects use real repositories; `docs/features/search.md` §9 defines the vocabulary; `AppSettingsFacts : SettingsFacts by FakeSettingsFacts()` keeps library/wardrobe/privacy/about fake; Explore Places is literal | Wire the remaining Settings domains or label them demo; remove the Places shortcut |
| UX-10 | One progress truth: photo details, Search and Settings agree | Partial | User: "per photo details it's showing three hundred and fourty photos understood but in the search page it's showing only four... they both should be same number right? i asked you that we should have centerlized reporting." The 340 was face embeddings; Search showed Visual vectors. Uncommitted `DetailsCopy` relabels the People panel "photos scanned for people". User also said coverage "looks static"; it now differentiates Visual/Text/People and collapses the keyboard, but Settings uses runtime ledger `done` while Search uses catalog `media_vectors` | Decide whether per-photo details must show the canonical Visual count or only a clearly different People scan; add a test that asserts the same number where the wording is the same |
| UX-11 | Basic gallery expectations (favorites, share, video playback, zoom) | Built-unverified | Viewer tests cover zoom/tiles/video controls; All tests cover selection and trash; no unlocked device walk of share/favorite/video | Run a device checklist for open, zoom, video, favorite, share and Back |
| UX-12 | Settings reachable from every root | Built | Root Settings actions in All/Folders/Explore; `SettingsEntryContinuityTest`; 11 Nov device pass opened Settings with real AI state | Keep the 48 dp labeled action; add a regression when a new root is added |
| UX-13 | Final APK usable on multiple devices, not just the connected phone | Missing | User U27: "make a final apk for me, that shoud work on multiple devices not just mine". The last documented packaged artifact is 26 Oct; 11 Nov work installed debug builds, not a new identified release APK; four ABIs alone do not prove AI/device support; debug signing only | Build and identify a current APK; record ABIs, min/target SDK, signing and which AI packs run per ABI/device |
| UX-14 | Option to let indexing run in the foreground, more aggressive progress | Built | User: "this should be a bit more agrresive, also there should be an option to let it work in foreground". Finish now starts `FinishNowService` after the API-37 FGS fix; device produced embeddings; Settings exposes it | Verify the visible Finish now path and its stop/continue copy on the Pixel 9 |
| UX-15 | Centralize insets/chrome so no screen clips its top bar or first row | Built | User: "all the screens at once get this fixed at it's core, with centralized thing". `LumaScaffold`/`LumaRootScaffold`; device pass confirmed the Changed-settings title no longer clips | Migrate remaining Explore/Search/People/onboarding screens and remove magic padding |

## Library primitives

| ID | Request | Status | Evidence | Next concrete action |
|---|---|---|---|---|
| LIB-01 | Recycle bin / Recently Deleted | Built-unverified | User: "premetive features like a recycle bin... and other basic features expected from a gallary app". `TrashRepository`, `RecentlyDeletedScreen`, 30-day groups, restore/delete forever/empty; `ChildScreensTest`; All View options opens it | Device pass: trash, restore, delete forever, empty, and Back to the exact grid position |
| LIB-02 | Multi-select delete on All | Built-unverified | New uncommitted `feature/all/.../AllTrash.kt`; `AllScreenTest.trashAsksThenMovesOneItemAndUndoBringsItBack`, `everySelectedItemIsMovedToTrash`, `selectAllResolvesTheWholeTimelineThroughTheTrash`; confirmation before trash | Commit the All trash slice after a device run; verify system consent and Undo |
| LIB-03 | Multi-select delete on other pages | Partial | Folders detail has selection/trash; Search result grid and Explore have no multi-select; People/Wardrobe have their own review actions | Add selection/trash to Search results or state explicitly that deletion is All/Folders only |
| LIB-04 | Restore and undo | Built-unverified | `UndoToken` flows through All/Folders; `AllTrashControllerTest` covers grant, deny, failure, unknown ticket and exact token; Recently Deleted restore tests | Device run for restore and Undo after process recreation |
| LIB-05 | Explore spaces are real, not title searches | Partial | Things and Documents are real catalog spaces; People/Wardrobe/Collections open real routes; Places is still a literal text query; LiveCollection has no durable viewer neighbors | Make Places a typed scope or remove the card; qualify each space with one real query |

## AI and models

| ID | Request | Status | Evidence | Next concrete action |
|---|---|---|---|---|
| AI-01 | Real image understanding with EmbeddingGemma 2 | Partial | `ModelPacks.kt` pins `embeddinggemma-2-text-vision-440m` (387,710,976 B); device produced `dims=768` vectors on CPU; catalog has 1,831 vectors of 13,779 photos | Finish the index; run real text/image queries; record latency and memory |
| AI-02 | Object understanding | Built (device DB, no UI walk) | RF-DETR Nano split graph; device log shows `[1,3,384,384] -> [1,576,91]/[1,576,4]/[1,576,256]`; `media_objects` 1,099 rows over 685 photos (docs say 726 — ledger done, not catalog rows) | Open Things and one photo's object evidence on the device; fix the 685/726 reporting |
| AI-03 | OCR / documents text | Built (device DB, no UI walk) | PP-OCRv6 Small pack; `ocr.latin` 110 done; `media_text` 49 rows; `DocumentClassifier` consumes text; no real text query result was shown | Query a known receipt/screenshot and confirm snippet, evidence and Documents membership |
| AI-04 | Documents labelled semantically, not by OCR presence | Built-unverified | User: "the images in document... are not actually documents, i'm guessing we're labeling them if they have text? insted use gemma embeddings to label them". `DocumentClassifier.kt` uses positive paper, negative screenshot and negative object probes over Gemma vectors; `DocumentScoringTest`; schema v4 adds `media_documents`; the pulled device DB is v3 and has no table | Install the v4 build, verify migration, then check a paper page and a screenshot are classified differently |
| AI-05 | People: face detection, embeddings, dedup of duplicate person boxes | Partial | User: "people seems to be repetative, so same person has two seprate people box... the orignal idea was using yolo to extract faces and embedding to cluster those faces". YuNet + ArcFace; `Geometry.nms` (IoU 0.3); `ingest` replaces replaceable faces; `DuplicatePersonMerger`; Pixel 11 DB 212 faces/10 persons/73 assigned/0 named; later Pixel 9 log 552 face pages/337 embeddings. Model scan: publisher ArcFace expects RGB, code feeds BGR; session analysis of the 212-face set found 34% same-person vs 5.7% different-person at 0.57 (not a formal labelled evaluation) | Run the BGR→RGB parity experiment first; then verify duplicate boxes, merge/split and one named person on device |
| AI-06 | People crash fix | Partial | Two crashes. The 11:02 report on Pixel 11 Pro was the person-page SQLite prepare-time crash; `2e02172` fixed it (`PersonPageSqlTest.firstAndNextPersonPagesPrepareWithoutAmbiguousColumns`). The 17:00 "now galary is crasshing btw" on Pixel 9 was a chained duplicate-person merge targeting a deleted person; uncommitted sequential-pass fix + `DuplicatePersonMergerTest.planNeverChainsOrReusesAPerson`, plus serialized ingestion and bridge isolation. No device tap after the second fix | Install the current build on Pixel 9, open People and a person page, let duplicate merge run; confirm no crash |
| AI-07 | People naming, tag, merge, split | Partial | `PeopleFlowsTest` covers merge/split/not-a-face/Undo; `PeopleTagRoute` exists; project state says "Name a face" is unreachable; device has 0 named people | Wire Tag/Name from Viewer and People; verify a name survives restart and re-index |
| AI-08 | Modern model adoption, including OCR, face/object and cutout research | Partial | User: "we need better and modern models for ocr, yolo, cutout, launch a search agent... reddit, twitter, huggingface top ranked charts". RF-DETR/PP-OCRv6 are current; `model-scan` adds cutout candidates (SAM 2.1 Tiny, ormbg, BiRefNet-512) but none is shipped. `ModelCatalog.ObjectDetector` still names a dead 5.5 MB YOLO with `url = null`; `MagicTouch` still `/latest/` and `UNPINNED`; LiteRT 2.3.0 / ORT 1.31.0 vs docs 2.3.2 / 1.31.1 | Delete the dead YOLO entry; pin MagicTouch; align versions; enable one cutout candidate behind a pack and UI |
| AI-09 | GPU / NPU / TPU acceleration, including a reverse-engineering probe | Missing | User: "use gpu and ai core if avilable" and "use rea and reverse engineering... find hidden settings". `litert-gpu` is absent from `gradle/libs.versions.toml`; resolver defaults CPU; device log `text=cpu vision=cpu`. The 18:10 probe found `android.hardware.neuralnetworks.IDevice/google-edgetpu`, `libOpenCL-pixel.so`, `libedgetpu_litert.so` and a running DarwiNN HAL, but nothing is integrated | Add `litert-gpu`; evaluate the EdgeTPU/NNAPI and OpenCL paths behind the existing resolver; run a 20-image parity gate; keep CPU fallback honest |
| AI-10 | Model management UI, reachable and actually actionable | Built | User: "the model download, remove, update, reinstall page should be more reachable and better at it's job". Every catalog pack is a row with real download/cancel/remove/verify/reinstall/update and shadow promotion; commit `6d1a227`; four packs downloaded and `.ok`-verified on the Pixel | Add a network-failure and low-storage run; keep states distinct |
| AI-11 | Indexing must never silently stall | Partial | User: "why is the indexing stuck at 1,832?", "only one image got index", "this should be a bit more agrresive". `bulkWindowSettled` requires `bulkRemaining == 0` after a 20 s grace; linear 30 s retry; `IndexWindowSettleTest.pendingWorkNeverSettlesEvenWhenPhaseLooksComplete`; uncommitted Governor relaxes background lane bans; no long soak | Run a multi-hour charge cycle on Pixel 9; verify counts advance, waits are explained, and no window exits with work left |
| AI-12 | Search must be useful, not just indexed | Partial | Vector + FTS + object paths exist; `:feature:search` 49/0; no labelled relevance set and no real text-query result on device | Build 30 query/expected-photo pairs; record recall@10 and fix the worst failure |
| AI-13 | Full-library index | Missing | 1,831 vectors, 726 `detect.obj` done, 110 OCR pages, 454 face pages against 13,779 photos; the index is partial | Let the charger windows drain; then record final counts and a fresh DB pull |

## Viewer and editor

| ID | Request | Status | Evidence | Next concrete action |
|---|---|---|---|---|
| VW-01 | Fix the blurred top/bottom flash on viewer open | Built-unverified | User: "when we open an image the top and bottom portion of image has a glitch like blur and then it snaps into being normal in a mili second". Uncommitted fix removes the outermost-strip stretch that fabricated the bands; `ViewerPhoto.drawThumb` now draws only the true centre square via `ThumbPlacement.squareIn`, and `ThumbPlacementTest` pins it. No device recording after the fix | Record the open at 120 Hz on Pixel 9; confirm the bands stay canvas and never snap |
| VW-02 | "Understand this photo now" works end to end | Built-unverified | `MlGateway.understandImage`; `PhotoUnderstandingControllerTest`; Viewer routes consent/model gaps to Settings; commit `9c92389`; no real inference result was observed from the action | Tap it on a photo with the pack loaded; confirm Done only after a committed identity |
| VW-03 | Video editor features with tasteful UI and useful AI assists | Partial | User: "launch sub agents for missing video editor features... build amazing UI with smart and genuinly helpful UX, with AI features that helps". Uncommitted `feature/editor/video/*` implements trim in/out, mute, measured export copy, draft restore, and a real frame-difference "Suggest a moment" analyzer; `VideoEditStateTest`, `VideoExportMathTest`, `VideoMomentMathTest`, `VideoEditorViewModelTest`. No route in `LumaNavDisplay`; Viewer hides Edit for video; no build/device run | Wire `VideoEditorRoute` and a video Edit action; build and run one trim/export on Pixel 9; verify keyframe-aligned cut and no original overwrite |
| VW-04 | Cutout / generation | Partial | EdgeTAM/BiRefNet/MagicTouch slots exist in `ModelPacks.kt`; the generation pipeline and Wardrobe preview UI exist; no user-invocable cutout UI in Viewer or Editor; Wardrobe only displays stored cutouts; `DetectKind.Garments` returns `NotSupported`; provider config is fake | Wire a prompt-mask cutout in Viewer/Editor; qualify one real provider request or label generation unavailable |
| VW-05 | Wardrobe | Partial | Routes, setup, review, items, outfits, collage, reference and capsule persist; `CatalogWardrobeRepository`; empty inventory is honest; garment detection/attribution/vectors and reference crop are missing; provider config is fake | Ship real extraction or keep Wardrobe explicitly "empty until extraction"; replace the centre-band reference crop |
| VW-06 | Private share / Remove location | Missing | `ViewerContent.kt` share is a TODO and sends the original file, so "Remove location" is not applied | Implement private-share export or remove the claim from the sheet |

## Constraints

| ID | Request | Status | Evidence | Next concrete action |
|---|---|---|---|---|
| C-01 | One Gradle invocation at a time | Built (process) | `AGENTS.md`, `docs/development/workflow.md`, session commands all use one invocation with `--no-daemon --max-workers=2`; no parallel builds in the record | Keep the rule; add it to every future session record |
| C-02 | Debug-only automation hooks | Built | `app/src/debug/.../DebugIndexReceiver.kt` and the debug manifest; release sources do not contain the receiver | Keep hooks in the debug source set; add a release-manifest check |
| C-03 | No destructive action without consent | Built-unverified | Trash confirmation plus system consent; `AllScreenTest.cancellingOrLeavingSelectionNeverTrashes`; `AllTrashControllerTest` grant/deny/failure; Recently Deleted permanent delete uses a dialog | Device pass for system consent grant, deny, and process death while the dialog is open |
| C-04 | Preserve the calm pearl/Umber editorial design language | Built | Semantic tokens and both themes in `core/designsystem`; feature screens consume tokens; screenshot suites cover light/dark | Keep token-only usage; reject hard-coded colours in new work |
| C-05 | Performance rules: no main-thread I/O, stable keys, update in place | Partial | Contracts in `AGENTS.md` and feature docs; `AllScreenTest`, `SearchRecompositionTest`, `PeopleRecompositionTest`; `TimelineWindow.item()` still loads blocks from composition (documented); no whole-app audit | Add a strict-mode/benchmark pass and fix the remaining composition-time loads |

## Known contradictions

1. **The user-visible progress contradiction was 340 vs 4, not just 1,828 vs 1,831.** Per-photo
   details counted face embeddings (340); Search counted committed Visual vectors (4). The
   uncommitted `DetailsCopy` change relabels the People panel "photos scanned for people", so the
   two numbers no longer claim the same fact, but the user asked for "same number" and still sees
   two metrics. A residual 1,828 (ledger `embed.image` done) vs 1,831 (`media_vectors`) also exists.
2. **Docs mix ledger counts with catalog photos.** "1,099 object rows over 726 photos" is wrong:
   `media_objects` covers 685 distinct photos; 726 is `detect.obj` done. OCR "110 pages" is 110
   `ocr.latin` done, but only 49 `media_text` rows. Face "454" is detect pages, not 454 photos with
   faces (57).
3. **Viewer People copy is only fixed uncommitted.** `DetailsCopy` changed "photos understood" to
   "photos scanned for people"; until that lands, docs and code disagree.
4. **HEAD is stale in the docs.** Project state/session say `9c92389`; actual HEAD is `2e02172`.
   The Documents classifier and first People crash fix are in `2e02172` and absent from the session
   record; the second People crash, viewer fix and video editor are uncommitted.
5. **Model decision vs code.** Docs say LiteRT 2.3.2 / ORT 1.31.1; `libs.versions.toml` has 2.3.0 /
   1.31.0. Docs say MagicTouch is pinned; code still uses `/latest/` and `UNPINNED`. Docs say the
   dead 5.5 MB YOLO entry is replaced; `ModelCatalog.ObjectDetector` still exists with `url = null`.
6. **Documents has no device evidence.** `DocumentClassifier` and schema v4 are in the tree, but
   the pulled DB is v3 and has no `media_documents` table. The "documents are real" claim is
   tests-only until a v4 build runs.
7. **"10 people" is grouping, not identity.** 212 faces, 73 assigned, 0 named, 135 clusters. The
   model scan also found publisher ArcFace expects RGB while `ImagePrep.alignedFace` feeds BGR; a
   session analysis of the 212-face set found 34% same-person vs 5.7% different-person at 0.57.
   The parity experiment is pending; do not call this recognition.
8. **`FinishNowService` still says the deep link is TODO** while `MlNotifications` implements it.
   Stale comment, not a missing feature.
9. **"All four packs verified" is true; "GPU/NPU" is not.** Do not let the pack sentence imply
   accelerated inference.
10. **Focused tests are not a full suite.** `:core:ml-scheduler:test` retains four known
    simulation failures; the baseline broad run was 670 tests / 1 failure / 1 skip before fixes.
11. **Device identity is mixed.** The early 11 Nov evidence is Pixel 11 Pro (`ai19`); the user then
    connected a new Pixel and at 16:38 said "i've installed pixel 9 again". Later logs (17:23) use
    Pixel 9 (552 face pages, 337 face embeddings). The ledger and session docs do not identify
    which device produced which later claim.
12. **People had two crash classes.** `2e02172` fixed the SQLite prepare-time crash; the 17:00
    "now galary is crasshing btw" was a chained duplicate-person merge targeting a deleted person,
    fixed only in the uncommitted sequential pass. Do not treat the first fix as the whole crash fix.
13. **Notification claims exceed the user's observation.** The ledger had "device-verified"; on
    Pixel 9 the user saw no progress bar, and later "the notification goes away if i click and open
    the app and then close the app again". Pixel 11 `dumpsys` proves the notification existed, not
    that it re-posts or shows progress on the later device.
14. **Video editor was reported missing after it existed uncommitted.** `feature/editor/video/*`
    and tests exist, but no route is wired and Viewer hides Edit for video. "Missing" would now be
    false; "shipped" would also be false.

## Verification gaps

- **No ChatGPT transcript exists on disk.** `chat-transcript.zip` is the Claude session; no ChatGPT
  export was found. Any ChatGPT discussion of this project is unverified.
- **Claude coverage is the curated 36 user messages**, not a fresh read of every assistant turn or
  subagent transcript in the zip. `claude-memory/` contains preferences, not a transcript.
- **OpenCode coverage starts at 2026-11-10 20:18** for this directory. Earlier sessions on another
  machine or in another directory are not in this database.
- **Later Pixel 9 evidence is session logs**, not a pulled catalog DB; there is no post-fix device
  recording for the viewer fix or the video editor.
- **The 18:10 acceleration probe has no durable report or measurement yet**; its EdgeTPU/NNAPI/OpenCL
  findings are session observations only.

## Claims we must stop making

- "AI understanding is done." The index is ~1.8k of 13.8k; only a partial run is proven.
- "Search works." No real text query result and no relevance set exist on the device.
- "Text/OCR works." 49 catalog rows, no query shown; GPU parity unmeasured.
- "Documents work." Code and unit tests only; schema v4 and UI are not device-qualified.
- "People recognises people." Grouping exists; 0 named, 73 assigned, 34%/5.7% separation at 0.57,
  BGR/RGB parity still pending.
- "People crashes are fixed." Two crash classes existed; the second fix is uncommitted and has no
  device tap.
- "GPU/NPU accelerated." CPU only; `litert-gpu` is absent, though the Pixel 9 probe found EdgeTPU,
  NNAPI and OpenCL.
- "Full library indexed." False at 1,831/13,779.
- "Notification permission is handled." The dialog was granted by `adb`, not tapped.
- "Progress re-posts after app close." The user saw it disappear after reopen+close; only
  HOME/ScreenOff was observed, not process death.
- "The notification progress bar works." Pixel 9 showed `android.progress=0` and the user did not
  see it.
- "Smooth/flagship performance." No benchmark or frame measurement on the current tree.
- "All tests and lint pass." Focused suites only; four scheduler simulation failures remain.
- "Recycle bin is verified." Tests only; no device restore/delete-forever run.
- "The video editor is shipped." Code and tests exist uncommitted, but there is no route and no
  video Edit action in Viewer.
- "The viewer open flash is fixed." The uncommitted true-crop fix has a unit test but no device
  recording.
- "Cutout/generation works." No user-invocable cutout; generation is unqualified and provider config is fake.
- "Wardrobe works." UI and persistence exist; extraction, vectors and provider config do not.
- "MagicTouch/YOLO are pinned." False in `ModelPacks.kt`.
- "Settings is honest everywhere." Library/wardrobe/privacy/about still use `FakeSettingsFacts`.
- "All prior chats were checked." Only 26 OpenCode sessions and the curated 36-entry Claude archive
  were readable; no ChatGPT export exists.

## 12 November 2026 — update to this ledger

The rows above are the 11 November snapshot. Since then (all uncommitted unless stated):

| Row | Now | Evidence |
|---|---|---|
| UX-05 | **Built-unverified** | `IndexingForegroundService` (app process, `dataSync`) started from `MainActivity.onPause`; `:ml` measured `prcp` (perceptible) instead of `cch-empty` while Gallery was hidden, and `EmbedImage invoke` continued. Notification still needs a 30-minute away run. |
| UX-07 | **Partial** | Re-arm on every hide plus the foreground service; process-death re-post still unproven. |
| UX-09 | **Partial** | `AppSettingsFacts` no longer delegates to `FakeSettingsFacts`; AI readiness uses canonical Visual coverage, library/storage/About are real, and unavailable domains say so. Explore Places opens an honest sheet, not a text query. |
| UX-10 | **Built** | The People panel says "scanned for people"; "photos understood" is Visual-only in Search, Settings and the notification. |
| AI-05/AI-06 | **Partial** | ArcFace now feeds RGB (InsightFace's `swapRB=True` contract) with a version bump; the duplicate-merge chained-crash is fixed; identity quality after re-embed is still unmeasured and the 0.57 threshold is not recalibrated. |
| AI-09 | **Partial** | LiteRT-LM 0.19.1 (contains the 2.44 GB composite-arena fix), `<uses-native-library>` for `libOpenCL.so`/`libvndksupport.so`, compile `cacheDir`, encoder/adapter declarations parsed separately, watchdog + CPU default. No parity run yet; the bake-off now warms up twice before timing. |
| LIB-01..04 | **Built-unverified** | Trash/multi-select/Undo/count badge landed with tests; no device walk. |
| VW-01/VW-03 | **Built-unverified** | Viewer placeholder draws only the real centre crop; video Edit → "Trim video" is wired. |
| UX-13 | **Missing** | No multi-device release APK; the debug APK is universal (four ABIs) but debug-signed. |
| QUAL | **Partial** | `:core:data`, `:core:ml`, `:feature:search`, `:app` suites pass; `:feature:people/all/viewer` need a run; four `ConductorSimulationTest` harness failures remain; no lint/benchmarks. |

Also: the app was reinstalled with a fresh UID on 12 November, so the catalog was rebuilt and the
model packs re-downloaded. A debug bake-off had permanently marked 200 images Failed via
`IllegalStateException("not prepared")`; that is now a checkpoint (batch released, not failed) and
the poisoned ledger was cleared for a clean index.

## 12 November 2026 — interaction pass (five reported bugs + selection/expand)

Source: `HEAD aa2196c`, clean tree, plus this pass's commits. Full findings and severities:
[ux-audit-2026-11-12.md](ux-audit-2026-11-12.md).

| Row | Now | Evidence |
|---|---|---|
| VW-01 (viewer opens the pressed photo) | **Built** | The pager is anchored by media id: a window change re-anchors, only a user settle adopts, the collector's first value never does. `ViewerPagerAnchorTest`, `ViewerPagerControllerTest`. |
| VW-02 (share/edit the visible photo) | **Built** | Share/Edit resolve the current item at click time from the same anchor. Covered by the same tests (share-target case). |
| VW-03 (open flash) | **Built** | Thumbnails keep the source aspect (short side = cell, total area bounded at 4× the square cell, both sides shrinking for extreme panoramas — `ThumbnailFrame.MAX_AREA_RATIO`); the viewer draws the whole frame at the preview's rect. `ThumbnailFrameTest`, `ThumbPlacementTest`. Device look still pending. |
| LIB-01 (long-press selection) | **Built** | Drag-select and edge auto-scroll are slop-gated. `LumaGridDragSelectionTest`, `AllScreenTest.aLongPressSelectsExactlyThePressedPhoto`. |
| ED-VID (preview aspect) | **Built** | Letterboxed at the clip's aspect (`VideoPreviewMath`), poster and first frame share the rect. `VideoPreviewMathTest`. Rotated/portrait/non-square-pixel clips need a device. |
| UX-14 (selection → viewer) | **Built** | Selected tile expand affordance, persistent Select/Deselect pill, `sticky` selection mode, host-wired `ViewerSelection`, `onItemGone` pruning. `SelectionStateTest`, `AllScreenTest.aSelectedTileOpensTheViewerInSelectionContext`. |
| VW-04 (grid follows the settled photo / shared-element open) | **Missing** | `returnTarget` and `onCurrentChanged` are still not wired in `:app`; see audit finding 7. |
| QUAL | **Partial** | `:core:imageloading`, `:feature:viewer`, `:feature:all`, `:feature:editor` suites pass after this pass (the editor's tests did not compile before finding 8 was fixed). `:app` suite and lint not rerun here. No physical-device walk.
