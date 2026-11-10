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
- Source: `HEAD d8c3b28` plus the late-11-November working set (background understanding,
  visibility/screen signals, accelerator probe with CPU default, notification/permission, debug
  triggers). The saved integration baseline is committed through `1a1d500`; feature groups
  `48349ce`, `7817241`, `beab4ed`, `9c92389`; docs `7b20d22`, `2c660f0`, `d8c3b28`.
- **Working on device now:** Settings AI/readiness (real), Explore→Collections (correct tab), Viewer
  "Understand this photo now" (wired), Changed-settings layout (no clipping), Coverage sheet
  (differentiated + keyboard collapses), Back transition (slide, no centre shrink).
- **Background understanding works:** the runtime now receives `AppVisible`/`ScreenOn`, so a
  WorkManager/ScreenOff window leaves `Still`; background C3 gets the 15 s bulk cap. Device evidence:
  `EmbedImage done 819..837` while hidden, and the notification showed `829 of 13,779 · Continues
  while you're away.` with `android.progress=829/13779`.
- **Indexing:** the pinned EmbeddingGemma pack loads on CPU and commits vectors; Visual done is
  rising. CPU is the default because the declared GPU text path made no real progress.
- **Not done:** full 13.7k index; object/text/people end-to-end (models chosen, slices in
  [ai-buildout](docs/development/ai-buildout-2026-11-11.md)); text-search result qualification;
  model management; in-app progress bar; permission dialog exercised by a real tap; full test/lint;
  benchmarks.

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

## Work next, in parallel where independent

1. **Build the AI slices** in [ai-buildout](docs/development/ai-buildout-2026-11-11.md): OCR first
   (Documents + snippets), then RF-DETR objects (Things + evidence), then People (pack, face
   transport/clustering), with the pinned models in
   [model-decision](docs/development/model-decision-2026-11-11.md).
2. **Model management**: download/remove/update/reinstall for search/people/text/editing packs with
   real states, progress and a reachable entry. Nothing is "Unavailable" merely because it is not
   installed.
3. **In-app progress bar** on All/Settings: leaf-only, ≤4 Hz, real done/total/wait reasons. The
   background notification is done.
4. **Qualify the journey**: let the index run, search for real object/text/people queries, open
   results, verify evidence and return; measure time/memory/thermal.
5. **Tests/lint** on a frozen tree: `assembleDebug testDebugUnitTest :app:lintDebug`; note the four
   known `ConductorSimulationTest` failures and rerun the focused suites after each slice.
6. **Commit** the slices and update project state, roadmap, ledger and this handoff.

## Device automation

Use the **debug-only** receiver (`app/src/debug/…/DebugIndexReceiver.kt`) instead of coordinate taps:

```powershell
adb -s <serial> shell am broadcast -a app.luma.debug.FINISH_NOW -p app.luma.gallery.debug
adb -s <serial> shell am broadcast -a app.luma.debug.INDEX_STATE -p app.luma.gallery.debug
adb -s <serial> shell am broadcast -a app.luma.debug.INDEX_BACKGROUND -p app.luma.gallery.debug
adb -s <serial> shell am broadcast -a app.luma.debug.INDEX_WORKER -p app.luma.gallery.debug
adb -s <serial> logcat -s LumaIndex
```

`INDEX_BACKGROUND` enqueues a plain one-time `IndexWorker` (the real background path); `INDEX_WORKER`
uses the expedited helper. Background analysis only proceeds after the app is actually hidden; press
HOME and wait for `mode=Background|ScreenOff`.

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
