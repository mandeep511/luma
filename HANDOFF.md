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
- Source: `HEAD 9c92389` plus a large **uncommitted** session change set (layout scaffold, coverage
  truth, navigation transitions, indexing fixes, debug-only trigger). Freeze/compile/review/commit
  before new work. The saved integration baseline is committed through `1a1d500`; feature groups
  `48349ce`, `7817241`, `beab4ed`, `9c92389`.
- **Working on device now:** Settings AI/readiness (real), Explore→Collections (correct tab), Viewer
  "Understand this photo now" (wired), Changed-settings layout (no clipping), Coverage sheet
  (differentiated + keyboard collapses), Back transition (slide, no centre shrink).
- **Search indexing works:** 42+ images embedded and committed in one run, continuing. The pinned
  EmbeddingGemma pack is verified on disk and loads on CPU.
- **Not done:** full 13.7k index; text-search result qualification; GPU/AI Core acceleration (probe
  in progress); background-index notification and in-app progress bar; model management
  (download/remove/update/reinstall); full test/lint pass; benchmarks.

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

## Work next, in parallel where independent

1. **Finish accelerator probe/fallback** (GPU/AI Core if genuinely supported, CPU otherwise) and
   verify speed on the Pixel. Never claim accelerator success without a device run.
2. **Progress UX**: background-index notification with determinate progress (currently only
   "Finish now" posts one) and an in-app progress bar on All/Settings. Progress must be leaf-only,
   ≤4 Hz, with real counts and wait reasons.
3. **Model management**: download/remove/update/reinstall with real states and reachable entry
   points. Objects stays "Unavailable" until `yolo26n_float16.tflite` is exported, pinned, hosted
   and requalified; do not fake it.
4. **Qualify the AI-03 journey**: let the full index finish, search for a real photo description,
   open the result, verify source evidence and return; measure time/memory.
5. **Tests/lint** on a frozen tree: `assembleDebug testDebugUnitTest :app:lintDebug`; rerun the
   affected focused suites after the backend change; record exact counts and limits.
6. **Commit** the session groups and update [project state](docs/project-state.md), [roadmap](docs/roadmap.md) and the [ledger](docs/development/verification-ledger.md).

## Device automation

Use the **debug-only** receiver (`app/src/debug/…/DebugIndexReceiver.kt`) instead of coordinate taps:

```powershell
adb -s <serial> shell am broadcast -a app.luma.debug.FINISH_NOW -p app.luma.gallery.debug
adb -s <serial> shell am broadcast -a app.luma.debug.INDEX_STATE -p app.luma.gallery.debug
adb -s <serial> logcat -s LumaIndex
```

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
