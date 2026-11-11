# Handoff for the next agent

Continue **Gallery**, a native Kotlin/Jetpack Compose Android gallery (internal name Luma). Make a
scattered photo library feel effortless through craftsmanship, continuity, speed and useful
on-device AI. Implementation is **active again**; the 10 November documentation pause is over.

## Get up to speed

Read [start here](docs/start-here.md), [project state](docs/project-state.md), [roadmap](docs/roadmap.md), [AGENTS](AGENTS.md), [workflow](docs/development/workflow.md), and the [10–11 November session record](docs/development/session-2026-11-11.md) — the last one carries the device findings, root causes, mistakes and next steps. Read the [original brief](docs/brief.md), [quality standard](docs/quality-standard.md), [spec](docs/spec.md) and the affected feature/screen/motion contracts before decisions. Use the [Windows guide](docs/development/windows.md) for this machine.

## Carry the founder's standard into every decision

These are the user's words; spelling is preserved:

> Think highly creatively, don't let sloppy, bare minimum, first thought creative effort win in your decisions.

> everything should be beautifully placed such that it's intuitive and not in the face.

> We need super useful AI features to be sprinkled accross the app in right places with beautiful UI and geniunely helpful UX that feels like it just works.

> every minnor to major thing should be thought of and polished for smoothness, UI, UX, space, performance, and quality

Walk the person's actual task before coding: what are they trying to do, where will they look, what happens when it fails, and what context should survive Back? Review placement, reach, accessibility, both themes, cancellation, restoration and large libraries. A beautiful screen with fake results or silent taps is unfinished.

## Current state (11 November 2026, device-qualified)

- Checkout: `C:/Projects/android-stuff/gallery-app/app`. Device: **Pixel 11 Pro, Android API 37,
  arm64-v8a**, 13,779-photo library, package `app.luma.gallery.debug`.
- Source: `HEAD 6d1a227` (docs commit follows) on top of `7985298`; the AI wave is committed in
  `e1ad1f2` (runtime/models), `d1bf179` (catalog/search/UI) and `6d1a227` (model management). The
  saved integration baseline is committed through `1a1d500`; feature groups `48349ce`, `7817241`,
  `beab4ed`, `9c92389`; notification `50dfdab`; docs `7b20d22`, `2c660f0`, `d8c3b28`, `7985298`.
- **Working on device now:** Settings AI/readiness and real model management, Explore→Collections,
  Things and Documents, Viewer "Understand this photo now", OCR text, object chips, People grouping,
  background progress notification, Changed-settings layout, Coverage sheet, Back transition.
- **Background understanding works:** the runtime receives `AppVisible`/`ScreenOn`, background C3
  gets the 15 s bulk cap, and the `understanding` notification updates while Gallery is hidden.
- **AI results are real (partial index):** all four packs verified; `media_vectors` 1,831,
  `media_objects` 1,099 rows over 726 photos, `media_text` 49, `faces` 212, `persons` 10. RF-DETR
  opened its split tensors; PP-OCRv6 produced searchable text; face identities cluster after the
  little-endian transport fix (max cosine 0.785).
- **Not done:** full 13.7k index; object/text/people relevance and identity quality (no labelled
  set); in-app progress bar; GPU/NPU (`litert-gpu` still missing); a real permission-dialog tap; an
  unlocked UI walk of Things/Documents/People; full suite/lint; benchmarks. Four known
  `ConductorSimulationTest` failures remain.

## What was fixed (do not regress)

1. `Finish now` FGS type: pass `FOREGROUND_SERVICE_TYPE_MANIFEST` (explicit `mediaProcessing` was
   rejected on API 37 as "type none").
2. Start the foreground window **before** the library enqueue scan.
3. Build the analysis DAG only from models present on disk; absent Face/Object packs must not spin
   and starve Visual.
4. Admit model-load quanta (`Governor.admitsLoad`) whenever a bulk window is open.
5. Ignore lane bans and the 1-second duty budget for C3 inside a Finish-now window.
6. Never close the foreground window on a transient power/thermal wait; keep it and report.
7. CPU fallback for EmbeddingGemma (GPU stalled on this device).
8. No StrictMode screen flash; keep disk/WorkManager work off the main thread.
9. Central `LumaScaffold`/`LumaRootScaffold`: bars and content are siblings, not magic padding.
10. Coverage counts real results only; skipped work is separate and requeued when its model arrives.
11. Forward `AppVisible` and `ScreenOn` to the runtime. Without them `mode=Still` caps C3 at 30 ms and
    background analysis silently does nothing.
12. Background/ScreenOff C3 bulk uses a 15 s quantum cap; interactive C1/C2 keep the 250 ms cap. A
    cold first sample must not veto the rest of the index.
13. Background indexing posts a normal ongoing notification (not an FGS) only while the app is not
    visible, and never if the user declined notification permission.
14. Face identity floats cross the process boundary as float32 **little-endian**; read them with an
    explicit `ByteOrder.LITTLE_ENDIAN`. The default big-endian read silently made every identity
    near-orthogonal.
15. Cluster a whole delivered face batch against bounded seeds; per-photo clustering creates one
    cluster per face. Preserve runtime-supplied cluster keys and honor must/cannot-link constraints.
16. `refreshModels()` must reconcile missing dependent rows even when the node set did not change
    (purge, restore, model-version change), and the DAG must rebuild when a pack arrives or leaves.
17. Never record a skip as a result. Coverage, search and People read committed rows only.

## Work next, in parallel where independent

1. **Drain and qualify the index**: let visual/object/text/face work finish, then search real object,
   text and people queries; open results; verify evidence and return; record counts and limits.
2. **People quality**: build a small labelled face set, validate the 0.57 threshold, then exercise
   naming, review, merge/split, "This is me" and revocation. Never auto-name.
3. **In-app progress bar** on All/Settings: leaf-only, ≤4 Hz, real done/total/wait reasons. The
   background notification and per-pack progress are done.
4. **Accelerator**: add `litert-gpu`, then measure RF-DETR/PP-OCRv6/EmbeddingGemma GPU vs CPU on
   PowerVR with a bounded parity gate. CPU stays the default until that passes.
5. **Tests/lint** on a frozen tree: `assembleDebug testDebugUnitTest :app:lintDebug`; note the four
   known `ConductorSimulationTest` failures and rerun the focused suites after each slice.
6. **UI walk on an unlocked device**: Things, Documents, Viewer text/objects, People states, and the
   real notification-permission dialog.
7. **Commit** and update project state, roadmap, ledger and this handoff.

## Device automation

Use the **debug-only** receiver (`app/src/debug/…/DebugIndexReceiver.kt`) instead of coordinate taps:

```powershell
adb -s <serial> shell am broadcast -a app.luma.debug.FINISH_NOW -p app.luma.gallery.debug
adb -s <serial> shell am broadcast -a app.luma.debug.INDEX_STATE -p app.luma.gallery.debug
adb -s <serial> shell am broadcast -a app.luma.debug.INDEX_BACKGROUND -p app.luma.gallery.debug
adb -s <serial> shell am broadcast -a app.luma.debug.INDEX_WORKER -p app.luma.gallery.debug
adb -s <serial> shell am broadcast -a app.luma.debug.INDEX_PLAN -p app.luma.gallery.debug
adb -s <serial> shell am broadcast -a app.luma.debug.SET_AI -p app.luma.gallery.debug --ez understanding true --ez read_text true --ez faces true
adb -s <serial> shell am broadcast -a app.luma.debug.DOWNLOAD_PACK -p app.luma.gallery.debug --es pack text
adb -s <serial> shell am broadcast -a app.luma.debug.RESET_PACK -p app.luma.gallery.debug --es pack people
adb -s <serial> logcat -s LumaIndex
```

`INDEX_BACKGROUND` enqueues a plain one-time `IndexWorker` (the real background path); `INDEX_WORKER`
uses the expedited helper. `SET_AI` writes the three consents and enqueues a library plan; add
`--ez purge_faces true` to clear face data before a clean re-embed. `DOWNLOAD_PACK`/`RESET_PACK`
drive the real model-pack path (pack ids: `search`, `objects`, `people`, `text`, `editing`).
Background analysis only proceeds after the app is actually hidden; press HOME and wait for
`mode=Background|ScreenOff`.

It is not present in release builds. Navigation 3 restores the last overlay on cold start, so
coordinate taps are unreliable; reset to a known screen or use the debug hook.

## Rules that matter here

- One Gradle invocation at a time on this low-memory host; serialize APK work too.
- Preserve other agents'/the user's uncommitted work; do not reset, clean or bulk-stage.
- A screen, a passing unit test or a downloaded file is not a working feature. Declared, downloaded,
  verified, loaded, indexed and useful are separate states.
- Report compilation, tests, lint, device UX, inference and performance separately. CPU prove-out
  is not GPU performance evidence.
- The user wants aggressive, visible progress and an explicit foreground mode — build it, but keep
  battery/thermal honesty and never fake completion.
