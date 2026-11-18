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
on-device AI. Implementation is active; integration lives on `main`.

## Where things stand — 19 November 2026

`main` (through `d1a3fe0`, catalog schema 10, wire 10) carries the consolidated wave (`a397450`)
and the 18–19 November passes, each with its measured evidence in the
[verification ledger](docs/development/verification-ledger.md): the clean People regroup without
legacy seeds (`ccd2b7d`, device-qualified), the coverage-popup truth fix (`c6a40c2`), the W9
certify fix (`948de76`, device-proven: `certify certified=2391 vectorsBefore=2825
vectorsAfter=2825`, second run certified 0), and the delete-reseed healing (`74897ff`,
device-proven: a face purge reconciles the ledger, `requeued=5121`). Build and install the regular
`app.luma.gallery.debug` package from `main`. One pinned vector space remains the runtime contract;
budgets, dtype and space identity are owned by
[02-config.md](docs/research/embedding-acceleration/02-config.md).

## Current checkpoint — 19 November 2026

The bigger agent's People + cutout + GPU-scheduling pass is **complete and committed** (`d88087f`
on main; final docs checkpoint `02660e4`). Its authoritative continuation document is
[people-cutout-handoff-2026-11-19.md](docs/development/people-cutout-handoff-2026-11-19.md) —
read it first: it carries the implementation inventory (schema-11 face provenance, the owner's
face-majority scheduling policy, the cutout fixes including the EdgeTAM `input_boxes` binding), the
verification state, the installed APK identity (`919b901e…`, installed 04:12, schema 11), the
measured next-actions list, and the unresolved risks. Work continues from that checkpoint on
`main`.

Then read, in order: [start here](docs/start-here.md), [project state](docs/project-state.md),
the [open-work queue](docs/development/open-work.md) (the single list of what is not done), the
[intent audit](docs/development/user-intent-audit.md) with the owner's
[18–19 November words](docs/development/owner-intent-digest-2026-11-19.md), the
[taste skill](.agents/skills/taste/SKILL.md) (required before non-trivial work), then
[AGENTS](AGENTS.md) and the [workflow](docs/development/workflow.md). Run `git rev-parse HEAD`
for the exact tip; treat any document that names an older HEAD as stale. The 11–16 November
history lives in the [session records](docs/development/session-2026-11-16.md) and the ledger —
it is not restated here.

## Carry the founder's standard into every decision

These are the user's words; spelling is preserved:

> Think highly creatively, don't let sloppy, bare minimum, first thought creative effort win in your decisions.

> everything should be beautifully placed such that it's intuitive and not in the face.

> We need super useful AI features to be sprinkled accross the app in right places with beautiful UI and geniunely helpful UX that feels like it just works.

> every minnor to major thing should be thought of and polished for smoothness, UI, UX, space, performance, and quality

Walk the person's actual task before coding: what are they trying to do, where will they look, what happens when it fails, and what context survives Back? Review placement, reach, accessibility, both themes, cancellation, restoration and large libraries. A beautiful screen with fake results or silent taps is unfinished.

## What was fixed, do not regress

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
14. Face identity floats cross the process boundary as float32 **little-endian**; read them with
    an explicit `ByteOrder.LITTLE_ENDIAN`. The default big-endian read silently made every identity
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
29. A refused model-load climb **parks once and logs why — never spins** (`acf48d5`); the embedding
    drain is the reason the window exists, and a lower-priority model never starves it.
30. A cutout refusal names its **measured** cause — `THERMAL_STATUS_SEVERE` or the battery floor —
    never a bulk-lane forecast (`c604167`).
31. A face purge is a **ledger event**: the runtime's done rows requeue (or delete, for `face.embed`)
    with the evidence (`74897ff`), or nothing the owner taps can ever restart detection.
32. A claim is inflight **only while its lease lives**: `MlHost.start()` returns orphaned Running
    rows to Queued, and the certify guard counts live leases only (`948de76`).
33. A count that claims state reads **live catalog evidence**, never the scheduling ledger
    (`c6a40c2`, [message-truth-sweep](docs/development/message-truth-sweep.md)).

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
adb -s <serial> shell am broadcast -a app.luma.debug.CERTIFY_VECTORS -p app.luma.gallery.debug
adb -s <serial> shell am broadcast -a app.luma.debug.REGROUP_PEOPLE -n app.luma.gallery.debug/app.luma.app.DebugIndexReceiver
adb -s <serial> shell am broadcast -a app.luma.debug.SET_EMBEDDING_BACKEND -p app.luma.gallery.debug --es backend gpu
adb -s <serial> shell am broadcast -a app.luma.debug.EMBED_BAKEOFF -p app.luma.gallery.debug --ela ids 1001,1002
adb -s <serial> logcat -s LumaIndex LumaBackend
```

`INDEX_BACKGROUND` enqueues a plain one-time `IndexWorker` (the real background path); `INDEX_WORKER`
uses the expedited helper. `SET_AI` writes the three consents and enqueues a library plan; add
`--ez purge_faces true` to clear face data before a clean re-embed. `DOWNLOAD_PACK`/`RESET_PACK`
drive the real model-pack path (pack ids: `search`, `objects`, `people`, `text`, `editing`).
`CERTIFY_VECTORS` certifies present vectors (idempotent — a second run certifies 0);
`REGROUP_PEOPLE` invokes the clean regroup (explicit receiver component — no manifest filter was
added). `SET_EMBEDDING_BACKEND` is the debug-only writer for `embedding_backend` (applies on the
next engine open; force-stop `:ml` to apply it live) and `EMBED_BAKEOFF` runs the CPU-vs-GPU parity
experiment on the given asset ids. Neither is a production path.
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
