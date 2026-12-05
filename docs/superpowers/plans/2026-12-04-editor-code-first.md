# Photo and video editing interaction upgrades

**Goal:** Make the existing editors quicker to understand and safer to leave, save and resume.
**Authority:** Owner requested code-first implementation on 4 December; visual study is deferred.
**Architecture:** Keep native Compose and existing editing/rendering owners. Study Photos 8.1 resources
and decompiled interaction boundaries as reference; implement independently with Gallery tokens.
**Brief:** Someone edits a clip or photo before sharing. First feeling: “I can change this safely.”
The media is the hook; controls expose the next useful action. Dial: 5 / 4 / 7.

- [x] Photo controls: improve hierarchy, compare, export interruption and discard states.
- [x] Video controls: compact precise trim, media-first layout, scoped reset, clear save feedback.
- [x] Lifecycle: preserve output URI, stop stale draft/plan writes, recover export exceptions,
  preserve a successful saved result while edits continue, and test meaningful failure paths.
- [ ] Run affected editor tests and compile/lint, review exact changes, update feature evidence.

Constraints: preserve unrelated dirty work, no physical-device commands, no proprietary code/assets,
no speculative unsupported tools, no performance claims without measurement. Crop/filter/speed for
video require rendering/encoding and are not faked by stream-copy UI.

Review focus: cancelling export then retrying; editing while an old plan is preparing; discarding
while a draft write is queued; unchanged exit; saved copy remains accessible after success.

## Current checkpoint

Owner's direction: use the supplied Google Photos sources/resources as the reference, upgrade
Gallery's photo and video editor code, then **visually use Google Photos on the emulator** and fix
the gaps the comparison exposes. The visual pass is now done on a 4 GB AVD. Implementation is saved
in the shared dirty main checkout; no commit or release-signed APK is claimed. HEAD at documentation
checkpoint: `ec3043a4a90da0933ccb09be048008080c393dba`.

### Code-first Google Photos-informed pass (4 Dec, after the handoff)

Implemented in the working tree:

- Video strip: playhead/duration readout above the rail, selected-length readout, 20 dp rounded
  filmstrip, 16 dp handles with 48 dp touch targets, 3 dp playhead with a top marker, keep-range
  border, and a tappable suggested-moment band/marker. Geometry and mechanism evidence:
  `ScrubberViewController`, `ScrubberDotView`, `TabContainerView`, `dimens.xml`; cited in
  `docs/research/editor-interactions.md`.
- Video tool rail: state dots for Trim/Orient/Sound with accessibility state descriptions; selected
  tool centred with reduced-motion support (shared `LumaToolRail`, so the photo editor benefits too).
- Video preview: tap the picture to play/pause with a semantics action; a visible "Muted" chip.
- Frame tool: exact-playhead frame decode (`OPTION_CLOSEST` with sync fallback) and a persistent
  "Photo created" receipt with View photo / Done; failures stay retryable in the tool.
- Export sheet: free-space measurement, both-numbers storage warning, "keep Gallery open" notice,
  screen kept awake while exporting, and automatic re-plan when an edit invalidates the plan.
- Exit copy aligned to the measured video-editor decision: "Exit video editor?" / "You have unsaved
  changes…" / "Stay in editor" / "Discard and exit". A failed open offers Try again.
- Inline live-text reads no longer read player/session state during composition; text updates remain
  isolated at 4 Hz.

### Visual reference pass (5 Dec)

The earlier 2 GB AVD could not run Photos 7.8 (System UI ANR, black surface). The AVD was
cold-booted with **4 GB RAM**, four cores and SwiftShader; a 3 s MP4 was pushed to
`/sdcard/Movies`, and Google Photos was opened directly on
`content://media/external/video/media/18`. The viewer and editor rendered and were captured:

- `.re/gallery-checks/gphotos-7.8-video-viewer.png`
- `.re/gallery-checks/gphotos-7.8-video-editor.png`
- `.re/gallery-checks/gallery-video-editor-dark-stage.png`

Observed Google Photos order: **picture → time chip on the picture → trim strip → circular tool
carousel → Video/Crop/Adjust tabs → Cancel/Save copy**. Gallery now adopts the parts that fit its
contract: a near-black `mediaStage` (both themes), the playhead/duration chip on the picture, the
selection result alone above the strip, and Save copy in the strip header (lower half, disabled
until edited). The light top bar and shared pill tool rail remain Gallery's grammar; Crop/Adjust/
Stabilize/Enhance/Speed remain absent because stream copy cannot render them.

The visual pass exposed a real gesture bug: Compose reports drag-start after touch slop, so a quick
drag from the handle was classified as a scrub. The timeline now records the **touch-down x**
(`VideoTimeline.downX`) and decides the handle there. Verified on the emulator: drag from the in
handle → `Start 0:00.2`, `0:02.7 selected`, Trim badge, enabled Save copy; the export then produced a
real 24,772-byte `/sdcard/Movies/luma-editor-test-trim.mp4`, and the Frame tool produced a
`Photo created` receipt.

Verification: `:feature:editor:testDebugUnitTest` — **28 suites, 232 tests, 0 failures, 1 skipped**;
`:core:designsystem:testDebugUnitTest` — **34 suites, 163 tests, 0 failures**.
`:app:assembleBenchmark` succeeds and `:app:lintVitalBenchmark` reports no errors or warnings.
Still open: the top bar costs space Google's editor gives to the picture; the tool rail is a tab
rail rather than a carousel; the render/encode seam (crop, filters, speed, music, text, multi-clip).

Independent source review found and corrected duplicate-exit races, self-canceling/repeated
snackbars, late export cancellation, inversion of typed trim endpoints, unbounded Look thumbnail
height, and recovery state resurrecting a successfully saved video. Final editor tests/lint are
running. Review acceptance covers source mechanisms, not measured UX quality.

## File ownership and implementation map

All paths below are under `feature/editor/src/`.

| Responsibility | Production files | Relevant tests |
|---|---|---|
| Photo controls/comparison/export sheet | `main/kotlin/app/luma/feature/editor/ui/EditorRoot.kt`, `ui/EditorSheets.kt`, `adjust/AdjustPanel.kt`, `look/LookPanel.kt` | `EditorScreenTest`, `PhotoExportSheetTest` |
| Video layout/range entry/transport/save receipt | `main/kotlin/app/luma/feature/editor/video/ui/VideoEditorRoot.kt`, `VideoControls.kt`, `VideoExportSheet.kt`, `VideoTimeline.kt`, `VideoTrimDialog.kt`, `VideoPreview.kt`, `VideoFramePanel.kt` | `VideoTimelineMathTest`, `VideoPreviewMathTest` |
| Range and history invariants | `main/kotlin/app/luma/feature/editor/video/VideoEdit.kt` | `VideoEditStateTest` |
| Photo/video session and export lifecycle | `main/kotlin/app/luma/feature/editor/EditorViewModel.kt`, `VideoEditorViewModel.kt` | `EditorLifecycleTest`, `VideoEditorViewModelTest` |
| Coalesced recovery persistence and checked file publication | `main/kotlin/app/luma/feature/editor/EditorDraftWriter.kt`, `EditorDraftFiles.kt`, `data/EditorFakes.kt`, `video/VideoDraft.kt` | `EditorDraftWriterTest`, `EditorDraftFilesTest` |

These files overlap earlier dirty work. Inspect current contents and hunks before extending them;
whole-file diffs against HEAD include work preceding this pass. New helper files are not yet tracked.

## Next work, in order

### 1. Close the candidate verification gate

- [ ] Read the running gate's final exit, test XML and lint report. Do not start another Gradle
  invocation while one for this checkout is active.
- [ ] Fix actual compiler/test/lint failures within the candidate; preserve unrelated dirty work.
- [ ] Record test totals/failures/skips and lint errors/warnings in the verification ledger and
  handoff. Keep any skipped qualification explicit.
- [ ] Add deterministic lifecycle coverage where a source-only review found a race: completion
  while a cancellation dialog is open; receipt dismissed while draft cleanup waits; retry after
  draft removal failure; rapid repeated Back/Done; Undo to the last exported edit.
- [ ] Review the final scoped diff and update the feature documentation. Commit only a separable
  verified group; do not stage the entire existing editor diff by default.

Acceptance: editor suite and lint pass; no success reported before publication; saved output can
be opened; no failed or canceled operation loses the working edit or resurrects a discarded draft.

### 2. Finish the code capability study before adding more controls

- [ ] Trace relevant Photos photo-editor and Varenyky entry/state/export/renderer/gesture seams
  from the supplied JADX/resources. Select narrow files from resource IDs, not a wholesale scan.
- [ ] Extend the evidence table with exact symbol/resource references, observed versus inferred
  mechanisms, and Gallery's existing owner. REA is a tooling reference; use its connected tools
  only if actually available, without modifying the reverse-engineering workspace.
- [ ] Walk quick share preparation, careful correction, and interrupted editing end to end.
  Include permissions/storage loss, unsupported media, no audio, failed/empty suggestions,
  canceled export, saved-copy return, process recreation, and editing again after saving.
- [ ] Produce a capability matrix separating existing behavior, interaction defects, missing
  backend capability, and device-specific Google features. Do not call unavailable AI tools parity.

Acceptance: every proposed UI control has an implemented backend or a named engine task; each
flow has a reversible exit and an honest failure/unsupported route.

### 3. Plan and deliver the real video rendering seam

This is the main remaining capability gap. Stream copy cannot create pixel transformations,
speed changes, mixed sound, text overlays or exact arbitrary-frame cuts. Do not add inactive tabs
or make preview-only transformations look exportable.

- [ ] Establish one immutable video recipe and capability contract shared by preview/export.
  Keep the stream-copy path for eligible edits; choose rendering from the recipe's requirements.
- [ ] Evaluate a render/encode implementation against the project's pinned Android/media stack.
  Prove one transformed clip and decoded output before expanding tools. Avoid adding dependencies
  merely to draw controls; record memory, decoder/encoder ownership and cancellation.
- [ ] Deliver exact trim plus crop/ratio/rotate/mirror first; then shared photo-like adjustments
  and looks. Preview and export must agree on geometry, color, rotation and timing.
- [ ] Add speed ranges, audio mixing/music and text only after timestamps, audio synchronization
  and output rendering are qualified. Multi-clip assembly is a later timeline project.
- [ ] Qualify unsupported codecs, variable frame rate, HDR/color preservation or explicit SDR
  conversion, long clips, source revocation, insufficient storage, cancel and process death.

Acceptance: reopen and decode the saved file; verify pixels, duration, timestamps, orientation and
audio against the recipe. Report unsupported cases clearly. No fake progress or silent fallback.

### 4. Emulator visual/interaction acceptance

- [ ] Use an emulator serial explicitly; never fall back to the daily phone. Confirm installed
  Photos version before comparing: emulator 7.8 and supplied APK 8.1 differ.
- [ ] Build/install Gallery without clearing useful app state. Seed deterministic local portrait,
  landscape, short/long, silent, rotated and variable-frame-rate fixtures.
- [ ] Walk entrance from Viewer, quick trim/save/view/return, photo compare, failed save/retry,
  cancel, unchanged exit, and force-stop/reopen recovery. Check both themes, landscape, large
  text, TalkBack alternatives and reduced motion.
- [ ] Inspect alignment, canvas dominance, reachable targets, typed-time keyboard, safe insets,
  long filenames, clipped labels, scroll placement and interruption behavior.
- [ ] Fix observed layout/interactions and repeat affected journeys. Screenshots prove layout;
  frame traces are needed for motion claims. Physical performance qualification remains deferred.

Acceptance: three real scenarios complete without explanation or loss of context; no blocked
exit, obscured primary action, truncated essential control or misleading capability.

## Verification commands and environment

Working directory: `C:/Projects/android-stuff/gallery-app/app`.

```powershell
. ./tools/android-env.ps1
./gradlew.bat :feature:editor:testDebugUnitTest :feature:editor:lintDebug --no-daemon --max-workers=1 --console=plain
git diff --check -- feature/editor docs/features/editor.md docs/research/editor-interactions.md
```

This host's sandbox process launcher failed with Windows error 1920; the approved host launcher
with `login:false` worked. The Node/CUA runtimes failed at startup. Local reads/builds therefore
used PowerShell directly. Respect the next session's actual environment rather than assuming
those failures persist. Scoped ktfmt 0.64 was run using cached dependencies, never whole-tree
Spotless. Run Gradle once at a time and preserve other builders' processes and edits.

## Qualification limits

No Google code/assets copied. No device performance numbers. No complete video feature parity.
No final visual claim. No APK distribution. Existing working capabilities are preserved; the
remaining render/encode work and emulator acceptance are explicit deliverables above.
